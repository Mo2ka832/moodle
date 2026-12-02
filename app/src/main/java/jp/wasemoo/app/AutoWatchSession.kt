package jp.wasemoo.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.random.Random

data class AutoTarget(val cmid: Int, val name: String, val course: String, val module: String, val url: String)

/**
 * 1 回分の自動視聴。メインスレッドで動かす。
 * 画面右上の小窓（タッチは素通り）に WebView を置き、未完了の動画を 1 本ずつミュート再生する。
 */
class AutoWatchSession(
    private val ctx: Context,
    private val store: AutoWatchStore,
    private val onStatus: (String) -> Unit,
) {
    private enum class Result { DONE, ALREADY, NO_VIDEO, FAILED }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val creds = CredentialStore(ctx)
    private val guard = LoginGuard()
    private val events = Channel<JSONObject>(Channel.UNLIMITED)
    private val proxies = mutableListOf<JavaScriptReplyProxy>()
    private val autoLoginJs by lazy { ctx.assets.open("autologin.js").bufferedReader().use { it.readText() } }
    private var container: FrameLayout? = null
    private lateinit var webView: WebView
    private var sesskey: String? = null

    suspend fun run() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        ) {
            store.log("中止: この端末の WebView が古いため自動視聴に対応していません（Android System WebView を更新してください）")
            return
        }
        createWindow()
        try {
            onStatus("ログイン確認中…")
            if (!login()) {
                store.log("中止: ログインできませんでした")
                Notifier.message(ctx, "自動視聴を中止しました", "ログインできませんでした。アプリを開いてログインしてください")
                return
            }
            onStatus("未視聴の動画を探しています…")
            val targets = scan()
            store.log("未視聴の候補: ${targets.size} 件")
            var first = true
            for (t in targets) {
                if (!first) {
                    val wait = Random.nextLong(10_000, 60_001)
                    onStatus("次の動画まで ${wait / 1000} 秒待機")
                    delay(wait)
                }
                first = false
                onStatus("視聴中: ${t.name}")
                store.log("開始: [${t.course}] ${t.name} (${t.module} id=${t.cmid})")
                when (watch(t)) {
                    Result.DONE -> {
                        store.markDone(t.cmid)
                        store.log("完了: ${t.name}")
                        Notifier.message(ctx, "視聴完了", "${t.name}\n${t.course}")
                    }
                    Result.ALREADY -> {
                        store.markDone(t.cmid)
                        store.log("視聴済みだったためスキップ: ${t.name}")
                        first = true
                    }
                    Result.NO_VIDEO -> {
                        store.markSkip(t.cmid)
                        store.log("動画が見つからないためスキップ: ${t.name}")
                        first = true
                    }
                    Result.FAILED -> {
                        val n = store.addFailure(t.cmid)
                        if (n >= 3) store.markSkip(t.cmid)
                        store.log("失敗（${n}回目）: ${t.name}")
                        Notifier.message(ctx, "自動再生できませんでした", "${t.name}\n${t.course}")
                    }
                }
            }
            if (targets.isEmpty()) onStatus("未視聴の動画はありません")
        } finally {
            destroyWindow()
        }
    }

    // ---------- 小窓 + WebView ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWindow() {
        val w = dp(360)
        val h = dp(640)
        webView = WebView(ctx)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            userAgentString = userAgentString.replace("; wv", "")
        }
        WebViewCompat.addWebMessageListener(webView, "wmAuto", setOf("*")) { _, message, _, _, reply ->
            val json = runCatching { JSONObject(message.data ?: "") }.getOrNull() ?: return@addWebMessageListener
            if (json.optString("type") == "hello") proxies += reply
            events.trySend(json)
        }
        WebViewCompat.addDocumentStartJavaScript(
            webView, ctx.assets.open("autowatch.js").bufferedReader().use { it.readText() }, setOf("*"),
        )
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                CookieManager.getInstance().flush()
                maybeAutoLogin(Uri.parse(url))
                events.trySend(JSONObject().put("type", "page").put("url", url))
            }
        }

        // 実際のレイアウトは 360x640dp、表示は 35% に縮小（右上の小窓）
        val scale = 0.35f
        val box = FrameLayout(ctx)
        box.addView(webView, FrameLayout.LayoutParams(w, h))
        webView.pivotX = 0f
        webView.pivotY = 0f
        webView.scaleX = scale
        webView.scaleY = scale
        val lp = WindowManager.LayoutParams(
            (w * scale).toInt(), (h * scale).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(8)
            y = dp(64)
            alpha = 0.8f // 0.8 以下ならタッチが下のアプリに届く
        }
        wm.addView(box, lp)
        container = box
    }

    private fun destroyWindow() {
        container?.let { runCatching { wm.removeView(it) } }
        container = null
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
    }

    private fun dp(v: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    private fun maybeAutoLogin(uri: Uri) {
        if (guard.blocked || uri.scheme != "https" || !Hosts.isCredentialHost(uri.host)) return
        if (Hosts.isMoodle(uri.host) && !uri.path.orEmpty().startsWith("/login")) return
        val c = creds.load() ?: return
        val cred = JSONObject().put("u", c.first).put("p", c.second)
        webView.evaluateJavascript("window.WaseMoo=undefined;window.__WM_CRED=$cred;\n$autoLoginJs", null)
    }

    private suspend fun eval(js: String): String = suspendCancellableCoroutine { cont ->
        webView.evaluateJavascript(js) { if (cont.isActive) cont.resume(it ?: "") }
    }

    private fun broadcast(msg: JSONObject) {
        val it = proxies.iterator()
        while (it.hasNext()) {
            try { it.next().postMessage(msg.toString()) } catch (e: Exception) { it.remove() }
        }
    }

    private fun drain() {
        while (events.tryReceive().isSuccess) { /* 捨てる */ }
    }

    // ---------- ログイン ----------

    private suspend fun login(): Boolean {
        drain()
        webView.loadUrl(Moodle.HOME)
        return withTimeoutOrNull(150_000) {
            while (true) {
                val ev = events.receive()
                if (ev.optString("type") != "page") continue
                val uri = Uri.parse(ev.optString("url"))
                if (!Hosts.isMoodle(uri.host) || uri.path.orEmpty().startsWith("/login")) continue
                val key = eval("(function(){try{return M.cfg.sesskey||''}catch(e){return ''}})()").trim('"')
                if (key.isNotEmpty() && key != "null") {
                    sesskey = key
                    return@withTimeoutOrNull true
                }
            }
            @Suppress("UNREACHABLE_CODE")
            false
        } ?: false
    }

    // ---------- 未視聴動画の検索 ----------

    private suspend fun scan(): List<AutoTarget> = withContext(Dispatchers.IO) {
        val key = sesskey ?: return@withContext emptyList()
        val ua = withContext(Dispatchers.Main) { webView.settings.userAgentString }
        val coursesData = MoodleApi.callData(
            key, ua, "core_course_get_enrolled_courses_by_timeline_classification",
            JSONObject().put("classification", "inprogress").put("limit", 0).put("offset", 0),
        ) as? JSONObject
        val courses = coursesData?.optJSONArray("courses") ?: JSONArray()
        val out = ArrayList<AutoTarget>()
        for (i in 0 until courses.length()) {
            val c = courses.getJSONObject(i)
            val courseId = c.optInt("id")
            val courseName = c.optString("fullname")
            val state = try {
                val raw = MoodleApi.callData(key, ua, "core_courseformat_get_state", JSONObject().put("courseid", courseId))
                when (raw) {
                    is String -> JSONObject(raw)
                    is JSONObject -> raw
                    else -> null
                }
            } catch (e: Exception) {
                store.log("コース取得失敗: $courseName (${e.message})")
                null
            } ?: continue
            val cms = state.optJSONArray("cm") ?: continue
            for (j in 0 until cms.length()) {
                val cm = cms.getJSONObject(j)
                val module = cm.optString("module")
                if (module != "millvi" && module != "lti") continue
                val cmid = cm.optInt("id")
                val url = cm.optString("url")
                if (url.isBlank() || !cm.optBoolean("uservisible", true)) continue
                // 0=未完了 1=完了 2=合格 3=不合格。完了条件がない場合は項目なし
                val completion = cm.optInt("completionstate", -1)
                if (completion == 1 || completion == 2) continue
                if (store.isDone(cmid) || store.isSkipped(cmid)) continue
                out += AutoTarget(cmid, decodeName(cm.optString("name")), courseName, module, url)
            }
        }
        out
    }

    private fun decodeName(s: String) =
        androidx.core.text.HtmlCompat.fromHtml(s, androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()

    // ---------- 1 本の視聴 ----------

    private suspend fun watch(t: AutoTarget): Result {
        proxies.clear()
        drain()
        webView.loadUrl(t.url)
        val start = now()
        var lastCmd = 0L
        var playing = false
        var filled = false
        var lastCur = -1.0
        var lastAdvance = now()
        var duration = 0.0
        var stalls = 0
        var loggedHost = false

        while (true) {
            val ev = withTimeoutOrNull(3_000) { events.receive() }
            val t0 = now()
            if (ev != null) {
                when (ev.optString("type")) {
                    "progress" -> {
                        val cur = ev.optDouble("cur", 0.0)
                        val dur = ev.optDouble("dur", 0.0)
                        if (dur > duration) duration = dur
                        if (!loggedHost) {
                            loggedHost = true
                            store.log("動画を検出: ${ev.optString("host")} 長さ ${duration.toInt()}秒")
                        }
                        if (cur > lastCur + 0.5) {
                            lastCur = cur
                            lastAdvance = t0
                            if (!playing) {
                                playing = true
                                store.log("再生開始")
                            }
                        }
                        if (playing && (ev.optBoolean("ended") || (duration > 0 && cur >= duration - 1.0))) {
                            return finish()
                        }
                    }
                    "ended" -> if (playing) return finish()
                    "lx" -> if (!playing && ev.optInt("pct", -1) >= 100) return Result.ALREADY
                }
            }
            if (!playing && t0 - lastCmd > 4_000) {
                broadcast(JSONObject().put("cmd", "play"))
                lastCmd = t0
            }
            if (playing && !filled) {
                broadcast(JSONObject().put("cmd", "fill"))
                filled = true
            }
            if (!playing && t0 - start > 90_000) return if (lastCur < 0) Result.NO_VIDEO else Result.FAILED
            if (playing && t0 - lastAdvance > 60_000) {
                stalls++
                store.log("再生が止まったため再開を試行（${stalls}回目）")
                if (stalls > 5) return Result.FAILED
                broadcast(JSONObject().put("cmd", "play"))
                lastAdvance = t0
            }
            if (duration > 0 && t0 - start > (duration * 1500).toLong() + 600_000) return Result.FAILED
        }
    }

    /** 終了後、プレーヤーが最後の進捗を送るまで少し待つ */
    private suspend fun finish(): Result {
        delay(20_000)
        return Result.DONE
    }

    private fun now() = android.os.SystemClock.elapsedRealtime()
}
