package app.telesched

import android.content.Context

object Prefs {
    lateinit var ctx: Context
    private fun sp() = ctx.getSharedPreferences("ts", Context.MODE_PRIVATE)

    var apiId: Int
        get() = sp().getInt("api_id", 0)
        set(v) { sp().edit().putInt("api_id", v).apply() }

    var apiHash: String
        get() = sp().getString("api_hash", "") ?: ""
        set(v) { sp().edit().putString("api_hash", v).apply() }

    val hasKeys: Boolean get() = apiId > 0 && apiHash.isNotBlank()

    var jobsJson: String
        get() = sp().getString("jobs", "[]") ?: "[]"
        set(v) { sp().edit().putString("jobs", v).apply() }
}
