package jp.wasemoo.app

import android.net.Uri
import android.view.View
import android.webkit.WebView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

/**
 * 動画の再生速度・全画面・MP4 保存。
 * すべてのフレームに video.js を注入し、WebMessageListener 経由で操作する。
 */
class VideoController(
    private val activity: AppCompatActivity,
    private val webView: WebView,
    private val overlay: View,
    private val speedButton: MaterialButton,
    private val fullscreenButton: MaterialButton,
    private val saveButton: MaterialButton,
    private val prefs: AppPrefs,
    private val downloads: Downloads,
    /** 全画面（システムバー・下部タブを隠して横向き）の切り替え */
    private val setImmersive: (Boolean) -> Unit,
) {
    private val proxies = mutableListOf<JavaScriptReplyProxy>()
    private val mediaUrls = LinkedHashSet<String>()
    private var hasVideo = false
    private var rate = prefs.videoRate
    private val hlsSaver = HlsSaver(activity)
    var pseudoFullscreen = false
        private set

    val supported = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

    /** WebView にページを読み込む前に呼ぶ */
    fun install() {
        updateSpeedLabel()
        speedButton.setOnClickListener { chooseSpeed() }
        fullscreenButton.setOnClickListener { setPseudoFullscreen(!pseudoFullscreen) }
        saveButton.setOnClickListener { save() }
        if (!supported) return

        val script = activity.assets.open("video.js").bufferedReader().use { it.readText() }
        WebViewCompat.addWebMessageListener(webView, "wmVideo", setOf("*")) { _, message, _, _, reply ->
            onMessage(message, reply)
        }
        WebViewCompat.addDocumentStartJavaScript(webView, script, setOf("*"))
    }

    private fun onMessage(message: WebMessageCompat, reply: JavaScriptReplyProxy) {
        val json = runCatching { JSONObject(message.data ?: return) }.getOrNull() ?: return
        when (json.optString("type")) {
            "hello" -> {
                proxies += reply
                if (rate != 1f || pseudoFullscreen) {
                    val init = JSONObject().put("rate", rate.toDouble())
                    if (pseudoFullscreen) init.put("fs", true)
                    send(reply, init)
                }
            }
            "video" -> {
                val src = json.optString("src")
                if (src.startsWith("https://") || src.startsWith("http://")) synchronized(mediaUrls) { mediaUrls += src }
                showControls()
            }
        }
    }

    /** WebViewClient.shouldInterceptRequest から（バックグラウンドスレッド）。動画ファイルの URL を記録 */
    fun onRequest(uri: Uri) {
        val path = uri.path?.lowercase() ?: return
        if (MEDIA_EXT.none { path.endsWith(it) }) return
        synchronized(mediaUrls) { mediaUrls += uri.toString() }
        activity.runOnUiThread { showControls() }
    }

    /** メインフレームで新しいページの読み込みが始まったとき */
    fun onPageStarted() {
        if (pseudoFullscreen) setPseudoFullscreen(false)
        proxies.clear()
        synchronized(mediaUrls) { mediaUrls.clear() }
        hasVideo = false
        overlay.isVisible = false
    }

    /** 締切タブなどから WebView 画面に戻ったとき */
    fun setPageShown(shown: Boolean) {
        overlay.isVisible = shown && hasVideo
    }

    private fun showControls() {
        if (hasVideo) return
        hasVideo = true
        overlay.isVisible = true
    }

    private fun chooseSpeed() {
        val labels = RATES.map { if (it == rate) "✓ ${fmt(it)}" else fmt(it) }.toTypedArray()
        MaterialAlertDialogBuilder(activity)
            .setTitle("再生速度")
            .setItems(labels) { _, i -> setRate(RATES[i]) }
            .show()
    }

    private fun setRate(r: Float) {
        rate = r
        prefs.videoRate = r
        updateSpeedLabel()
        broadcast(JSONObject().put("rate", r.toDouble()))
    }

    private fun updateSpeedLabel() {
        speedButton.text = fmt(rate)
    }

    fun setPseudoFullscreen(on: Boolean) {
        if (pseudoFullscreen == on) return
        pseudoFullscreen = on
        fullscreenButton.text = if (on) "戻る" else "全画面"
        saveButton.isVisible = !on
        setImmersive(on)
        broadcast(JSONObject().put("fs", on))
    }

    private fun save() {
        val urls = synchronized(mediaUrls) { mediaUrls.toList() }
        val files = urls.filter { u -> FILE_EXT.any { Uri.parse(u).path.orEmpty().lowercase().endsWith(it) } }
        val hls = urls.firstOrNull { Uri.parse(it).path.orEmpty().lowercase().endsWith(".m3u8") }
        when {
            files.size == 1 -> download(files[0])
            files.size > 1 -> {
                val labels = files.map { Uri.parse(it).lastPathSegment ?: it }.toTypedArray()
                MaterialAlertDialogBuilder(activity)
                    .setTitle("保存する動画を選択")
                    .setItems(labels) { _, i -> download(files[i]) }
                    .show()
            }
            hls != null -> hlsSaver.save(hls, pageTitle(), webView.url, webView.settings.userAgentString)
            else -> toast("保存できる動画が見つかりません。一度再生してからもう一度お試しください")
        }
    }

    private fun download(url: String) {
        val ext = Uri.parse(url).path.orEmpty().substringAfterLast('.', "mp4").lowercase()
        val title = pageTitle()
        downloads.start(
            url = url,
            userAgent = webView.settings.userAgentString,
            contentDisposition = null,
            mimeType = if (ext == "webm") "video/webm" else "video/mp4",
            fileNameOverride = "$title.$ext",
            referer = webView.url,
            openWhenDone = false,
        )
    }

    /** Moodle のタイトルは「活動名 | コース名 | サイト名」形式なのでサイト名を除く */
    private fun pageTitle(): String {
        val parts = webView.title.orEmpty().split(" | ").filter { it.isNotBlank() }
        return (if (parts.size > 1) parts.dropLast(1) else parts).take(2).joinToString("_").ifBlank { "video" }
    }

    private fun broadcast(msg: JSONObject) {
        val it = proxies.iterator()
        while (it.hasNext()) {
            if (!send(it.next(), msg)) it.remove()
        }
    }

    private fun send(proxy: JavaScriptReplyProxy, msg: JSONObject): Boolean =
        try {
            proxy.postMessage(msg.toString())
            true
        } catch (e: Exception) {
            false
        }

    private fun toast(s: String) = Toast.makeText(activity, s, Toast.LENGTH_LONG).show()

    private fun fmt(r: Float) = (if (r % 1f == 0f) "%.1f" else "%s").format(r) + "x"

    private companion object {
        val RATES = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
        val FILE_EXT = listOf(".mp4", ".m4v", ".mov", ".webm")
        val MEDIA_EXT = FILE_EXT + ".m3u8"
    }
}
