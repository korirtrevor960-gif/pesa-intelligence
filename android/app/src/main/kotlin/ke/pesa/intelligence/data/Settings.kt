package ke.pesa.intelligence.data

import android.content.Context
import ke.pesa.intelligence.security.SecretBox
import java.util.UUID

/** Small non-financial preferences. Secrets are stored encrypted through [SecretBox]. */
class Settings(context: Context, private val box: SecretBox) {
    private val prefs = context.getSharedPreferences("pesa_settings", Context.MODE_PRIVATE)

    val deviceId: String
        get() = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }

    var appLockEnabled: Boolean
        get() = prefs.getBoolean("app_lock", false)
        set(v) { prefs.edit().putBoolean("app_lock", v).apply() }

    var lastCatchUpAt: Long
        get() = prefs.getLong("catchup_at", 0L)
        set(v) { prefs.edit().putLong("catchup_at", v).apply() }

    var lastCatchUpAdded: Int
        get() = prefs.getInt("catchup_added", 0)
        set(v) { prefs.edit().putInt("catchup_added", v).apply() }

    var backendUrl: String
        get() = prefs.getString("backend_url", "") ?: ""
        set(v) { prefs.edit().putString("backend_url", v.trim()).apply() }

    var backendEmail: String
        get() = prefs.getString("backend_email", "") ?: ""
        set(v) { prefs.edit().putString("backend_email", v.trim()).apply() }

    var backendAllowInsecureLocal: Boolean
        get() = prefs.getBoolean("backend_insecure_local", false)
        set(v) { prefs.edit().putBoolean("backend_insecure_local", v).apply() }

    var syncEnabled: Boolean
        get() = prefs.getBoolean("sync_enabled", false)
        set(v) { prefs.edit().putBoolean("sync_enabled", v).apply() }

    var accessToken: String?
        get() = prefs.getString("access_token", null)?.let { box.decrypt(it) }
        set(v) { prefs.edit().apply { if (v == null) remove("access_token") else putString("access_token", box.encrypt(v)) }.apply() }

    var refreshToken: String?
        get() = prefs.getString("refresh_token", null)?.let { box.decrypt(it) }
        set(v) { prefs.edit().apply { if (v == null) remove("refresh_token") else putString("refresh_token", box.encrypt(v)) }.apply() }

    fun clearAll() { prefs.edit().clear().apply() }
}
