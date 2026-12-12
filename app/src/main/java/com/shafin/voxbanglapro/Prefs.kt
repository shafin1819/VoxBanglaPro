package com.shafin.voxbanglapro

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("vox", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = (sp.getString("url", DEFAULT_URL) ?: DEFAULT_URL).trimEnd('/')
        set(v) = sp.edit().putString("url", v.trim().ifEmpty { DEFAULT_URL }.trimEnd('/')).apply()

    var voicesJson: String
        get() = sp.getString("voices", "[]") ?: "[]"
        set(v) = sp.edit().putString("voices", v).apply()

    companion object {
        const val DEFAULT_URL = "https://voxbanglapro-api.onrender.com"
    }
}
