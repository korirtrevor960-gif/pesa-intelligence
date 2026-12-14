package ke.pesa.intelligence.sync

import ke.pesa.intelligence.core.webhook.UrlPolicy
import ke.pesa.intelligence.data.Settings
import ke.pesa.intelligence.data.db.AppDatabase
import ke.pesa.intelligence.data.db.ContributionEntity
import ke.pesa.intelligence.data.db.BudgetEntity
import ke.pesa.intelligence.data.db.GoalEntity
import ke.pesa.intelligence.data.db.SyncRecordEntity
import ke.pesa.intelligence.data.db.TransactionEntity
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class SyncException(message: String) : Exception(message)

data class SyncSummary(val pushed: Int, val pulled: Int, val conflicts: Int, val rejected: Int, val duplicates: Int) {
    fun describe(): String = "Sent $pushed, received $pulled" +
        (if (conflicts > 0) ", $conflicts conflict(s) resolved in favour of the server" else "") +
        (if (rejected > 0) ", $rejected rejected" else "") +
        (if (duplicates > 0) ", $duplicates already on the server" else "")
}

/**
 * Talks to the self-hosted backend. Local data is always the source of truth for what was
 * recorded from SMS; the server can only change category, note and deletion of manual entries.
 * Passwords are used once to sign in and are never stored; only encrypted tokens are kept.
 */
class SyncService(private val db: AppDatabase, private val settings: Settings, private val deviceName: String) {
    private val json = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private fun base(): String {
        val url = settings.backendUrl.trim().trimEnd('/')
        if (url.isEmpty()) throw SyncException("Enter your backend address first.")
        (UrlPolicy.validate(url, settings.backendAllowInsecureLocal) as? UrlPolicy.Result.Rejected)?.let { throw SyncException(it.reason) }
        return url
    }

    private fun call(method: String, path: String, body: JSONObject? = null, auth: Boolean = true, raw: ByteArray? = null, retry: Boolean = true): Pair<Int, ByteArray> {
        val builder = Request.Builder().url(base() + "/api/v1" + path)
        val reqBody = when {
            raw != null -> raw.toRequestBody("application/octet-stream".toMediaType())
            body != null -> body.toString().toRequestBody(json)
            method == "POST" -> "{}".toRequestBody(json)
            else -> null
        }
        builder.method(method, reqBody)
        if (auth) builder.header("Authorization", "Bearer " + (settings.accessToken ?: throw SyncException("Not signed in.")))
        try {
            client.newCall(builder.build()).execute().use { r ->
                val bytes = r.body?.bytes() ?: ByteArray(0)
                if (r.code == 401 && auth && retry && refresh()) return call(method, path, body, auth, raw, retry = false)
                if (r.isRedirect) throw SyncException("The server redirected the request. Use the final https address.")
                return r.code to bytes
            }
        } catch (e: IOException) {
            throw SyncException("Could not reach the server. Check the address and your connection.")
        }
    }

    private fun refresh(): Boolean {
        val token = settings.refreshToken ?: return false
        return try {
            val (code, bytes) = call("POST", "/auth/refresh", JSONObject().put("refresh_token", token), auth = false)
            if (code != 200) { settings.accessToken = null; settings.refreshToken = null; false }
            else { storeTokens(JSONObject(String(bytes))); true }
        } catch (e: SyncException) { false }
    }

    private fun storeTokens(o: JSONObject) {
        settings.accessToken = o.getString("access_token")
        settings.refreshToken = o.getString("refresh_token")
    }

    fun signIn(email: String, password: String, register: Boolean) {
        settings.backendEmail = email
        if (register) {
            val (code, bytes) = call("POST", "/auth/register", JSONObject().put("email", email.trim()).put("password", password), auth = false)
            if (code != 201 && code != 409) throw SyncException(errorText(code, bytes, "Could not create the account."))
        }
        val body = JSONObject().put("email", email.trim()).put("password", password)
            .put("device_id", settings.deviceId).put("device_name", deviceName).put("platform", "android")
        val (code, bytes) = call("POST", "/auth/login", body, auth = false)
        if (code != 200) throw SyncException(errorText(code, bytes, "Sign-in failed."))
        storeTokens(JSONObject(String(bytes)))
    }

    fun signOut() {
        settings.refreshToken?.let { runCatching { call("POST", "/auth/logout", JSONObject().put("refresh_token", it), auth = false) } }
        settings.accessToken = null; settings.refreshToken = null; settings.syncEnabled = false
    }

    val signedIn: Boolean get() = settings.refreshToken != null

    private fun errorText(code: Int, bytes: ByteArray, fallback: String): String = when (code) {
        401 -> "Wrong email or password."
        403 -> "Registration is closed on this server."
        422 -> "The server rejected those details (password needs 10+ characters)."
        429 -> "Too many attempts. Wait a minute and try again."
        else -> "$fallback (HTTP $code)"
    }

    suspend fun sync(): SyncSummary {
        val record = db.sync().get() ?: SyncRecordEntity(1, null, null, null, null, 0)
        return try {
            val summary = doSync(record)
            summary
        } catch (e: SyncException) {
            db.sync().upsert((db.sync().get() ?: record).copy(lastError = e.message))
            throw e
        }
    }

    private suspend fun doSync(record: SyncRecordEntity): SyncSummary {
        val since = record.lastPushAt ?: 0L
        val startedAt = System.currentTimeMillis()
        var pushed = 0; var conflicts = 0; var rejected = 0; var duplicates = 0

        // ---- push (in batches of 200 transactions) ----
        val changed = db.transactions().changedSince(since, Int.MAX_VALUE)
        val budgets = db.budgets().all()
        val goals = db.goals().all()
        val contribs = db.goals().allContributions().groupBy { it.goalId }
        val batches = changed.chunked(200).ifEmpty { listOf(emptyList()) }
        batches.forEachIndexed { i, batch ->
            val body = JSONObject().put("transactions", JSONArray(batch.map { txJson(it) }))
            if (i == 0) {
                body.put("budgets", JSONArray(budgets.map { budgetJson(it) }))
                body.put("goals", JSONArray(goals.map { goalJson(it, contribs[it.id].orEmpty()) }))
            }
            val (code, bytes) = call("POST", "/sync/push", body)
            if (code != 200) throw SyncException("The server refused the upload (HTTP $code).")
            val res = JSONObject(String(bytes))
            res.getJSONArray("accepted").objects().forEach {
                val id = it.getString("id"); val v = it.getInt("version")
                when (it.getString("entity")) {
                    "transaction" -> db.transactions().setServerVersion(id, v)
                    "budget" -> db.budgets().setServerVersion(id, v)
                    "goal" -> db.goals().setServerVersion(id, v)
                }
                pushed++
            }
            res.getJSONArray("conflicts").objects().forEach {
                conflicts++
                if (it.getString("entity") == "transaction") adoptServerTransaction(it.getJSONObject("server_state"))
            }
            rejected += res.getJSONArray("rejected").length()
            duplicates += res.getJSONArray("duplicates").length()
        }

        // ---- pull ----
        var cursor = record.pullCursor?.toLongOrNull() ?: 0L
        var pulled = 0
        while (true) {
            val (code, bytes) = call("GET", "/sync/pull?cursor=$cursor&limit=200")
            if (code != 200) throw SyncException("The server refused the download (HTTP $code).")
            val page = JSONObject(String(bytes))
            val items = page.getJSONObject("items")
            items.getJSONArray("transactions").objects().forEach { if (applyTransaction(it)) pulled++ }
            items.getJSONArray("budgets").objects().forEach { if (applyBudget(it)) pulled++ }
            items.getJSONArray("goals").objects().forEach { if (applyGoal(it)) pulled++ }
            cursor = page.getLong("cursor")
            if (!page.getBoolean("has_more")) break
        }
        db.sync().upsert(SyncRecordEntity(1, startedAt, System.currentTimeMillis(), cursor.toString(), null, conflicts))
        return SyncSummary(pushed, pulled, conflicts, rejected, duplicates)
    }

    // ---------------- serialisation ----------------
    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.str(k: String): String? = if (isNull(k)) null else getString(k)
    private fun JSONObject.lng(k: String): Long? = if (isNull(k)) null else getLong(k)

    private fun txJson(t: TransactionEntity) = JSONObject()
        .put("id", t.id).put("source", t.source).put("reference", t.reference ?: JSONObject.NULL).put("type", t.type)
        .put("direction", t.direction).put("amount_cents", t.amountCents).put("fee_cents", t.feeCents ?: JSONObject.NULL)
        .put("occurred_at", t.occurredAt).put("time_estimated", t.timeEstimated)
        .put("counterparty_name", t.counterpartyName ?: JSONObject.NULL).put("counterparty_phone", t.counterpartyPhone ?: JSONObject.NULL)
        .put("merchant_name", t.merchantName ?: JSONObject.NULL).put("account_ref", t.accountRef ?: JSONObject.NULL)
        .put("reported_balance_cents", t.reportedBalanceCents ?: JSONObject.NULL)
        .put("fuliza_outstanding_cents", t.fulizaOutstandingCents ?: JSONObject.NULL)
        .put("original_reference", t.originalReference ?: JSONObject.NULL)
        .put("category_id", t.categoryId ?: JSONObject.NULL).put("note", t.note ?: JSONObject.NULL)
        .put("fingerprint", t.fingerprint).put("deleted", t.deleted).put("updated_at", t.updatedAt).put("base_version", t.serverVersion)

    private fun budgetJson(b: BudgetEntity) = JSONObject()
        .put("id", b.id).put("category_id", b.categoryId ?: JSONObject.NULL).put("period", b.period)
        .put("limit_cents", b.limitCents).put("archived", b.archived).put("updated_at", b.updatedAt).put("base_version", b.serverVersion)

    private fun goalJson(g: GoalEntity, c: List<ContributionEntity>) = JSONObject()
        .put("id", g.id).put("name", g.name).put("target_cents", g.targetCents).put("start_epoch_day", g.startEpochDay)
        .put("target_epoch_day", g.targetEpochDay ?: JSONObject.NULL).put("archived", g.archived)
        .put("contributions", JSONArray(c.map { JSONObject().put("amount_cents", it.amountCents).put("at", it.at).put("note", it.note ?: JSONObject.NULL) }))
        .put("updated_at", g.updatedAt).put("base_version", g.serverVersion)

    // ---------------- applying server state ----------------
    private suspend fun adoptServerTransaction(o: JSONObject) {
        db.transactions().byId(o.getString("id")) ?: return
        db.transactions().applyServer(o.getString("id"), o.str("category_id"), o.str("note"), o.getBoolean("deleted"), o.getInt("version"), o.getLong("updated_at"))
    }

    /** Returns true if something local changed. */
    private suspend fun applyTransaction(o: JSONObject): Boolean {
        val id = o.getString("id")
        val version = o.getInt("version")
        val local = db.transactions().byId(id)
        if (local != null) {
            if (version <= local.serverVersion) return false
            adoptServerTransaction(o)
            return true
        }
        val ref = o.str("reference")
        val fp = o.getString("fingerprint")
        // Same M-Pesa message already stored locally under another id: never create a second copy.
        if ((ref != null && db.transactions().byReference(ref) != null) || db.transactions().byFingerprint(fp) != null) return false
        if (o.getBoolean("deleted")) return false
        val now = System.currentTimeMillis()
        db.transactions().insert(
            TransactionEntity(
                id = id, source = o.getString("source"), reference = ref, type = o.getString("type"), direction = o.getString("direction"),
                amountCents = o.getLong("amount_cents"), feeCents = o.lng("fee_cents"), occurredAt = o.getLong("occurred_at"),
                timeEstimated = o.getBoolean("time_estimated"), counterpartyName = o.str("counterparty_name"),
                counterpartyPhone = o.str("counterparty_phone"), merchantName = o.str("merchant_name"), accountRef = o.str("account_ref"),
                reportedBalanceCents = o.lng("reported_balance_cents"), fulizaOutstandingCents = o.lng("fuliza_outstanding_cents"),
                originalReference = o.str("original_reference"), categoryId = o.str("category_id"), note = o.str("note"),
                fingerprint = fp, smsRecordId = null, confidence = null, ruleId = null, createdAt = now, updatedAt = o.getLong("updated_at"),
                serverVersion = version,
            ),
        )
        return true
    }

    private suspend fun applyBudget(o: JSONObject): Boolean {
        val id = o.getString("id")
        val local = db.budgets().all().firstOrNull { it.id == id }
        val version = o.getInt("version")
        if (local != null && version <= local.serverVersion) return false
        val now = System.currentTimeMillis()
        db.budgets().upsert(
            BudgetEntity(id, o.str("category_id"), o.getString("period"), o.getLong("limit_cents"), o.getBoolean("archived"), local?.createdAt ?: now, o.getLong("updated_at"), version),
        )
        return true
    }

    private suspend fun applyGoal(o: JSONObject): Boolean {
        val id = o.getString("id")
        val local = db.goals().all().firstOrNull { it.id == id }
        val version = o.getInt("version")
        if (local != null && version <= local.serverVersion) return false
        val now = System.currentTimeMillis()
        db.goals().upsert(
            GoalEntity(id, o.getString("name"), o.getLong("target_cents"), o.getLong("start_epoch_day"), o.lng("target_epoch_day"), o.getBoolean("archived"), local?.createdAt ?: now, o.getLong("updated_at"), version),
        )
        db.goals().deleteContributionsFor(id)
        o.getJSONArray("contributions").objects().forEach {
            db.goals().addContribution(ContributionEntity(goalId = id, amountCents = it.getLong("amount_cents"), at = it.getLong("at"), note = it.str("note")))
        }
        return true
    }

    // ---------------- encrypted backups on the server ----------------
    fun uploadBackup(bytes: ByteArray, label: String) {
        val (code, _) = call("POST", "/backups?label=" + java.net.URLEncoder.encode(label, "UTF-8"), raw = bytes)
        if (code != 201) throw SyncException(if (code == 413) "The backup is larger than the server allows." else "Upload failed (HTTP $code).")
    }

    /** Newest encrypted backup on the server, or null when there is none. */
    fun downloadLatestBackup(): ByteArray? {
        val (code, bytes) = call("GET", "/backups")
        if (code != 200) throw SyncException("Could not list backups (HTTP $code).")
        val list = JSONObject(String(bytes)).getJSONArray("backups")
        if (list.length() == 0) return null
        val newest = list.objects().maxByOrNull { it.optLong("created_at", 0) } ?: return null
        val (c2, data) = call("GET", "/backups/${newest.getString("id")}/download")
        if (c2 != 200) throw SyncException("Download failed (HTTP $c2).")
        return data
    }
}
