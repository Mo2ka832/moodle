package jp.wasemoo.app

import android.content.Context
import androidx.core.content.edit

class AppPrefs(context: Context) {
    private val sp = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    var autoLogin: Boolean
        get() = sp.getBoolean("autoLogin", true)
        set(v) = sp.edit { putBoolean("autoLogin", v) }

    var textZoom: Int
        get() = sp.getInt("textZoom", 100)
        set(v) = sp.edit { putInt("textZoom", v) }

    var simplify: Boolean
        get() = sp.getBoolean("simplify", true)
        set(v) = sp.edit { putBoolean("simplify", v) }

    var autoWatch: Boolean
        get() = sp.getBoolean("autoWatch", false)
        set(v) = sp.edit { putBoolean("autoWatch", v) }

    var videoRate: Float
        get() = sp.getFloat("videoRate", 1f)
        set(v) = sp.edit { putFloat("videoRate", v) }

    /** ログイン情報を変更するたびに増やし、自動ログインの停止状態を解除するのに使う */
    val credVersion: Int get() = sp.getInt("credVersion", 0)
    fun bumpCredVersion() = sp.edit { putInt("credVersion", credVersion + 1) }

    fun requestReload() = sp.edit { putBoolean("reload", true) }
    fun consumeReload(): Boolean {
        val r = sp.getBoolean("reload", false)
        if (r) sp.edit { putBoolean("reload", false) }
        return r
    }
}
