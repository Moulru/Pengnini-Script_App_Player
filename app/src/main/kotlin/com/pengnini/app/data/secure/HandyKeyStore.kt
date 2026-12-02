package com.pengnini.app.data.secure

import android.content.Context

class HandyKeyStore(context: Context) {
    private val prefs = openSecurePrefs(context, "pengnini_secure")

    fun read(): String? = prefs.getString(KEY, null)?.takeIf { it.isNotBlank() }
    fun write(value: String) {
        prefs.edit().putString(KEY, value).apply()
    }
    fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    private companion object {
        const val KEY = "handy_connection_key"
    }
}
