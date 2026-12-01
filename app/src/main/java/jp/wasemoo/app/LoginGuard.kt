package jp.wasemoo.app

import android.os.SystemClock

/** パスワード違い等で自動ログインが無限ループしないようにする */
class LoginGuard {
    var blocked = false
        private set
    private val history = mutableMapOf<String, MutableList<Long>>()

    fun reset() {
        blocked = false
        history.clear()
    }

    /** 停止した場合はユーザーに表示するメッセージを返す */
    fun record(step: String): String? {
        if (blocked) return null
        if (step == "error") {
            blocked = true
            return "ログインに失敗しました。設定でIDとパスワードを確認してください（自動ログインは一時停止中です）"
        }
        val now = SystemClock.elapsedRealtime()
        val list = history.getOrPut(step) { mutableListOf() }
        list.add(now)
        list.removeAll { now - it > 120_000 }
        val limit = if (step == "pass") 2 else 4
        if (list.size > limit) {
            blocked = true
            return "自動ログインが繰り返されたため停止しました。手動でログインしてください"
        }
        return null
    }
}
