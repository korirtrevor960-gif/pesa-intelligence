package ke.pesa.intelligence.backup

import androidx.room.withTransaction
import ke.pesa.intelligence.core.common.BackupCrypto
import ke.pesa.intelligence.data.db.*
import org.json.JSONArray
import org.json.JSONObject

class BackupException(message: String) : Exception(message)

/**
 * Full local backup as one encrypted file. The passphrase is never stored: lose it and the
 * backup cannot be opened. Webhook secrets and sign-in tokens are deliberately NOT included;
 * restored webhooks come back switched off until the secrets are entered again.
 */
class BackupService(private val db: AppDatabase) {
    private val N = JSONObject.NULL
    private fun JSONObject.s(k: String): String? = if (isNull(k)) null else getString(k)
    private fun JSONObject.l(k: String): Long? = if (isNull(k)) null else getLong(k)
    private fun JSONArray.each(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    suspend fun create(passphrase: CharArray): ByteArray {
        val root = JSONObject().put("format", 1).put("created_at", System.currentTimeMillis())
        root.put("sms_records", JSONArray(db.smsRecords().all().map {
            JSONObject().put("id", it.id).put("receivedAt", it.receivedAt).put("sender", it.sender).put("body", it.body).put("fingerprint", it.fingerprint)
                .put("status", it.status).put("parserVersion", it.parserVersion ?: N).put("error", it.error ?: N).put("transactionId", it.transactionId ?: N)
        }))
        root.put("transactions", JSONArray(db.transactions().allIncludingDeleted().map {
            JSONObject().put("seq", it.seq).put("id", it.id).put("source", it.source).put("reference", it.reference ?: N).put("type", it.type)
                .put("direction", it.direction).put("amountCents", it.amountCents).put("feeCents", it.feeCents ?: N).put("occurredAt", it.occurredAt)
                .put("timeEstimated", it.timeEstimated).put("counterpartyName", it.counterpartyName ?: N).put("counterpartyPhone", it.counterpartyPhone ?: N)
                .put("merchantName", it.merchantName ?: N).put("accountRef", it.accountRef ?: N).put("reportedBalanceCents", it.reportedBalanceCents ?: N)
                .put("fulizaOutstandingCents", it.fulizaOutstandingCents ?: N).put("originalReference", it.originalReference ?: N)
                .put("categoryId", it.categoryId ?: N).put("note", it.note ?: N).put("fingerprint", it.fingerprint).put("smsRecordId", it.smsRecordId ?: N)
                .put("confidence", it.confidence ?: N).put("ruleId", it.ruleId ?: N).put("deleted", it.deleted).put("createdAt", it.createdAt)
                .put("updatedAt", it.updatedAt).put("serverVersion", it.serverVersion)
        }))
        root.put("category_rules", JSONArray(db.categoryRules().all().map {
            JSONObject().put("id", it.id).put("field", it.field).put("pattern", it.pattern).put("categoryId", it.categoryId).put("userApproved", it.userApproved).put("createdAt", it.createdAt)
        }))
        root.put("budgets", JSONArray(db.budgets().all().map {
            JSONObject().put("id", it.id).put("categoryId", it.categoryId ?: N).put("period", it.period).put("limitCents", it.limitCents)
                .put("archived", it.archived).put("createdAt", it.createdAt).put("updatedAt", it.updatedAt).put("serverVersion", it.serverVersion)
        }))
        root.put("goals", JSONArray(db.goals().all().map {
            JSONObject().put("id", it.id).put("name", it.name).put("targetCents", it.targetCents).put("startEpochDay", it.startEpochDay)
                .put("targetEpochDay", it.targetEpochDay ?: N).put("archived", it.archived).put("createdAt", it.createdAt).put("updatedAt", it.updatedAt).put("serverVersion", it.serverVersion)
        }))
        root.put("contributions", JSONArray(db.goals().allContributions().map {
            JSONObject().put("id", it.id).put("goalId", it.goalId).put("amountCents", it.amountCents).put("at", it.at).put("note", it.note ?: N)
        }))
        root.put("recurring", JSONArray(db.recurring().all().map { JSONObject().put("key", it.key).put("confirmed", it.confirmed).put("label", it.label) }))
        db.accounts().get("mpesa")?.let { root.put("account", JSONObject().put("id", it.id).put("name", it.name).put("type", it.type).put("openingBalanceCents", it.openingBalanceCents)) }
        root.put("webhooks", JSONArray(db.webhooks().all().map {
            JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("authType", it.authType).put("authHeaderName", it.authHeaderName ?: N)
                .put("typesCsv", it.typesCsv).put("categoriesCsv", it.categoriesCsv).put("payloadFormat", it.payloadFormat).put("template", it.template ?: N)
                .put("includeRaw", it.includeRaw).put("fullPhones", it.fullPhones).put("allowInsecureLocal", it.allowInsecureLocal)
                .put("maxAttempts", it.maxAttempts).put("createdAt", it.createdAt)
        }))
        return BackupCrypto.encrypt(passphrase, root.toString().toByteArray(Charsets.UTF_8))
    }

    /** Replaces everything on this phone with the backup. Wrong passphrase or damaged file changes nothing. */
    suspend fun restore(passphrase: CharArray, data: ByteArray): Int {
        val root = try {
            JSONObject(String(BackupCrypto.decrypt(passphrase, data), Charsets.UTF_8))
        } catch (e: Exception) {
            throw BackupException("Wrong passphrase, or this is not a Pesa Intelligence backup.")
        }
        if (root.optInt("format") != 1) throw BackupException("This backup was made by a newer version of the app.")
        var count = 0
        db.withTransaction {
            db.outbox().deleteAll(); db.deliveryLog().deleteAll(); db.snapshots().deleteAll()
            db.transactions().deleteAll(); db.smsRecords().deleteAll(); db.categoryRules().deleteAll(); db.budgets().deleteAll()
            db.goals().deleteAllContributions(); db.goals().deleteAllGoals(); db.recurring().deleteAll(); db.webhooks().deleteAll()
            root.getJSONArray("sms_records").each().forEach {
                db.smsRecords().insert(SmsRecordEntity(it.getLong("id"), it.getLong("receivedAt"), it.getString("sender"), it.getString("body"), it.getString("fingerprint"), it.getString("status"), it.s("parserVersion"), it.s("error"), it.s("transactionId")))
            }
            root.getJSONArray("transactions").each().forEach {
                db.transactions().upsert(
                    TransactionEntity(
                        it.getLong("seq"), it.getString("id"), it.getString("source"), it.s("reference"), it.getString("type"), it.getString("direction"),
                        it.getLong("amountCents"), it.l("feeCents"), it.getLong("occurredAt"), it.getBoolean("timeEstimated"), it.s("counterpartyName"),
                        it.s("counterpartyPhone"), it.s("merchantName"), it.s("accountRef"), it.l("reportedBalanceCents"), it.l("fulizaOutstandingCents"),
                        it.s("originalReference"), it.s("categoryId"), it.s("note"), it.getString("fingerprint"), it.l("smsRecordId"), it.s("confidence"),
                        it.s("ruleId"), it.getBoolean("deleted"), it.getLong("createdAt"), it.getLong("updatedAt"), it.getInt("serverVersion"),
                    ),
                )
                count++
            }
            root.getJSONArray("category_rules").each().forEach { db.categoryRules().upsert(CategoryRuleEntity(it.getString("id"), it.getString("field"), it.getString("pattern"), it.getString("categoryId"), it.getBoolean("userApproved"), it.getLong("createdAt"))) }
            root.getJSONArray("budgets").each().forEach { db.budgets().upsert(BudgetEntity(it.getString("id"), it.s("categoryId"), it.getString("period"), it.getLong("limitCents"), it.getBoolean("archived"), it.getLong("createdAt"), it.getLong("updatedAt"), it.getInt("serverVersion"))) }
            root.getJSONArray("goals").each().forEach { db.goals().upsert(GoalEntity(it.getString("id"), it.getString("name"), it.getLong("targetCents"), it.getLong("startEpochDay"), it.l("targetEpochDay"), it.getBoolean("archived"), it.getLong("createdAt"), it.getLong("updatedAt"), it.getInt("serverVersion"))) }
            root.getJSONArray("contributions").each().forEach { db.goals().addContribution(ContributionEntity(it.getLong("id"), it.getString("goalId"), it.getLong("amountCents"), it.getLong("at"), it.s("note"))) }
            root.getJSONArray("recurring").each().forEach { db.recurring().upsert(RecurringConfirmationEntity(it.getString("key"), it.getBoolean("confirmed"), it.getString("label"))) }
            root.optJSONObject("account")?.let { db.accounts().upsert(AccountEntity(it.getString("id"), it.getString("name"), it.getString("type"), it.getLong("openingBalanceCents"))) }
            root.getJSONArray("webhooks").each().forEach {
                db.webhooks().upsert(
                    WebhookEntity(
                        it.getString("id"), it.getString("name"), it.getString("url"), enabled = false, authType = it.getString("authType"), authHeaderName = it.s("authHeaderName"),
                        typesCsv = it.getString("typesCsv"), categoriesCsv = it.getString("categoriesCsv"), payloadFormat = it.getString("payloadFormat"), template = it.s("template"),
                        includeRaw = it.getBoolean("includeRaw"), fullPhones = it.getBoolean("fullPhones"), allowInsecureLocal = it.getBoolean("allowInsecureLocal"),
                        maxAttempts = it.getInt("maxAttempts"), secretsEncrypted = null, createdAt = it.getLong("createdAt"),
                    ),
                )
            }
        }
        return count
    }
}
