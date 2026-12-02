package jp.wasemoo.app

import android.webkit.CookieManager
import androidx.core.text.HtmlCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class MoodleAuthException(message: String) : IOException(message)

data class DeadlineEvent(
    val id: Long,
    val title: String,
    val subtitle: String?,
    val course: String,
    val timesort: Long,
    val url: String,
    val overdue: Boolean,
)

/**
 * Moodle の Web 画面自身が使っている内部 AJAX（lib/ajax/service.php）を、
 * WebView のログイン Cookie と sesskey で呼び出す。
 * モバイルアプリ用 API が無効でも、ログイン済みのブラウザと同じ権限で動く。
 */
object MoodleApi {
    private val authErrors = setOf(
        "invalidsesskey", "servicerequireslogin", "requireloginerror", "sitepolicynotagreed",
    )

    fun fetchDeadlines(sesskey: String, userAgent: String): List<DeadlineEvent> {
        val nowSec = System.currentTimeMillis() / 1000
        val method = "core_calendar_get_action_events_by_timesort"
        val args = JSONObject()
            .put("timesortfrom", nowSec - 14L * 24 * 3600)
            .put("limitnum", 50)
            .put("limittononsuspendedevents", true)
        val text = call(sesskey, userAgent, method, args)
        val data = parseResponse(text)
        val events = data.optJSONArray("events") ?: JSONArray()
        val out = ArrayList<DeadlineEvent>(events.length())
        for (i in 0 until events.length()) {
            val e = events.getJSONObject(i)
            val course = e.optJSONObject("course")
            val courseName = decode(
                course?.optString("fullnamedisplay").orEmpty().ifBlank { course?.optString("fullname").orEmpty() }
            )
            val name = decode(e.optString("name"))
            val activity = decode(e.optString("activityname"))
            val title = activity.ifBlank { name }
            val ts = e.optLong("timesort")
            val url = e.optString("url").ifBlank { e.optJSONObject("action")?.optString("url").orEmpty() }
            out += DeadlineEvent(
                id = e.optLong("id"),
                title = title,
                subtitle = name.takeIf { it.isNotBlank() && it != title },
                course = courseName,
                timesort = ts,
                url = url,
                overdue = e.optBoolean("overdue", ts < nowSec),
            )
        }
        return out.sortedBy { it.timesort }
    }

    /** 任意の AJAX 関数を呼び、data 部分（JSONObject / JSONArray / String など）を返す */
    fun callData(sesskey: String, userAgent: String, method: String, args: JSONObject): Any? {
        val t = call(sesskey, userAgent, method, args).trim()
        if (t.startsWith("{")) throwError(JSONObject(t))
        if (!t.startsWith("[")) throw MoodleAuthException("ログインが必要です")
        val first = JSONArray(t).getJSONObject(0)
        if (first.optBoolean("error")) throwError(first.optJSONObject("exception") ?: first)
        return first.opt("data")
    }

    private fun call(sesskey: String, userAgent: String, method: String, args: JSONObject): String {
        val body = JSONArray().put(
            JSONObject().put("index", 0).put("methodname", method).put("args", args)
        ).toString()
        val url = URL(
            "${Moodle.BASE}/lib/ajax/service.php?sesskey=${URLEncoder.encode(sesskey, "UTF-8")}&info=$method"
        )
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("X-Requested-With", "XMLHttpRequest")
            CookieManager.getInstance().getCookie(Moodle.BASE)?.let { conn.setRequestProperty("Cookie", it) }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code in 300..399) throw MoodleAuthException("ログインが必要です")
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code >= 400 && !text.trimStart().startsWith("[") && !text.trimStart().startsWith("{")) {
                throw IOException("HTTP $code")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun parseResponse(text: String): JSONObject {
        val t = text.trim()
        if (t.startsWith("{")) throwError(JSONObject(t))
        if (!t.startsWith("[")) throw MoodleAuthException("ログインが必要です")
        val first = JSONArray(t).getJSONObject(0)
        if (first.optBoolean("error")) throwError(first.optJSONObject("exception") ?: first)
        return first.optJSONObject("data") ?: JSONObject()
    }

    private fun throwError(o: JSONObject): Nothing {
        val code = o.optString("errorcode")
        val msg = o.optString("message").ifBlank { code }
        if (code in authErrors) throw MoodleAuthException(msg)
        throw IOException(msg.ifBlank { "不明なエラー" })
    }

    private fun decode(s: String) =
        HtmlCompat.fromHtml(s, HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
}
