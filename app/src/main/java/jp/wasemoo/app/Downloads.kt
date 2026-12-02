package jp.wasemoo.app

import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.net.URLDecoder

/** 資料（PDF 等）を Cookie 付きでダウンロードし、完了したら自動で開く */
class Downloads(private val activity: Activity) {
    private val dm get() = activity.getSystemService(DownloadManager::class.java)
    private val pending = mutableSetOf<Long>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
            if (pending.remove(id)) open(id)
        }
    }

    fun register() {
        ContextCompat.registerReceiver(
            activity, receiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    fun unregister() {
        try { activity.unregisterReceiver(receiver) } catch (_: IllegalArgumentException) {}
    }

    fun start(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        fileNameOverride: String? = null,
        referer: String? = null,
        openWhenDone: Boolean = true,
    ) {
        if (!url.startsWith("http")) {
            toast("このファイルはダウンロードできません")
            return
        }
        val name = fileNameOverride?.let { sanitize(it) } ?: fileName(url, contentDisposition)
        val mime = mimeType?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        try {
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
                userAgent?.let { addRequestHeader("User-Agent", it) }
                referer?.let { addRequestHeader("Referer", it) }
                setMimeType(mime)
                setTitle(name)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "WaseMoo/$name")
            }
            val id = dm.enqueue(req)
            if (openWhenDone) pending += id
            toast("ダウンロード中: $name")
        } catch (e: Exception) {
            toast("ダウンロードに失敗しました: ${e.message}")
        }
    }

    private fun open(id: Long) {
        val ok = dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) ==
                DownloadManager.STATUS_SUCCESSFUL
        } ?: false
        if (!ok) {
            toast("ダウンロードに失敗しました")
            return
        }
        val uri = dm.getUriForDownloadedFile(id) ?: return
        val type = dm.getMimeTypeForDownloadedFile(id) ?: "*/*"
        try {
            activity.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: ActivityNotFoundException) {
            toast("ダウンロードフォルダに保存しました（開けるアプリがありません）")
        }
    }

    private fun toast(msg: String) = Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()

    companion object {
        /** Content-Disposition（RFC 5987 の日本語ファイル名含む）か URL からファイル名を決める */
        fun fileName(url: String, cd: String?): String {
            var name: String? = null
            if (cd != null) {
                Regex("filename\\*\\s*=\\s*([^']*)'[^']*'([^;]+)", RegexOption.IGNORE_CASE).find(cd)?.let {
                    val charset = it.groupValues[1].ifBlank { "UTF-8" }
                    name = runCatching { URLDecoder.decode(it.groupValues[2].trim().trim('"'), charset) }.getOrNull()
                }
                if (name == null) {
                    Regex("filename\\s*=\\s*\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(cd)?.let {
                        name = it.groupValues[1].trim()
                    }
                }
            }
            if (name.isNullOrBlank()) {
                val path = Uri.parse(url).path.orEmpty()
                name = runCatching { URLDecoder.decode(path.substringAfterLast('/'), "UTF-8") }.getOrNull()
            }
            return sanitize(name.orEmpty())
        }

        fun sanitize(name: String): String =
            name.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").trim().take(120).ifBlank { "download" }
    }
}
