package jp.wasemoo.app

import android.content.Context
import androidx.core.content.edit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 自動視聴の記録（視聴済み・スキップ・失敗回数・ログ） */
class AutoWatchStore(context: Context) {
    private val sp = context.getSharedPreferences("autowatch", Context.MODE_PRIVATE)

    fun isDone(cmid: Int) = sp.getStringSet("done", emptySet())!!.contains(cmid.toString())
    fun isSkipped(cmid: Int) = sp.getStringSet("skip", emptySet())!!.contains(cmid.toString())

    fun markDone(cmid: Int) = addTo("done", cmid)
    fun markSkip(cmid: Int) = addTo("skip", cmid)

    /** 失敗回数を増やし、新しい回数を返す */
    fun addFailure(cmid: Int): Int {
        val n = sp.getInt("fail_$cmid", 0) + 1
        sp.edit { putInt("fail_$cmid", n) }
        return n
    }

    private fun addTo(key: String, cmid: Int) {
        val set = HashSet(sp.getStringSet(key, emptySet())!!)
        set += cmid.toString()
        sp.edit { putStringSet(key, set) }
    }

    fun resetHistory() = sp.edit {
        val log = sp.getString("log", "")
        clear()
        putString("log", log)
    }

    @Synchronized
    fun log(line: String) {
        val ts = SimpleDateFormat("MM/dd HH:mm:ss", Locale.JAPAN).format(Date())
        val lines = (sp.getString("log", "").orEmpty().lines().filter { it.isNotBlank() } + "$ts  $line").takeLast(300)
        sp.edit { putString("log", lines.joinToString("\n")) }
    }

    fun logText(): String = sp.getString("log", "").orEmpty().ifBlank { "（ログはまだありません）" }

    fun clearLog() = sp.edit { remove("log") }
}
