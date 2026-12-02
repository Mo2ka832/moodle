package jp.wasemoo.app

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.CookieManager
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import kotlin.concurrent.thread

/** ストリーミング（HLS / m3u8）の動画を MP4 に変換して Download/WaseMoo に保存する */
@OptIn(UnstableApi::class)
class HlsSaver(private val context: Context) {
    private var busy = false

    fun save(m3u8: String, title: String, referer: String?, userAgent: String) {
        if (busy) {
            toast("ほかの動画を保存中です。完了までお待ちください")
            return
        }
        busy = true
        val app = context.applicationContext
        val name = Downloads.sanitize(title) + ".mp4"
        val out = File(app.cacheDir, "hls_${System.currentTimeMillis()}.mp4")

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)
        // 動画サーバーごとのログイン Cookie と Referer を付ける
        val withCookies = ResolvingDataSource.Factory(http) { spec ->
            val headers = HashMap<String, String>()
            CookieManager.getInstance().getCookie(spec.uri.toString())?.let { headers["Cookie"] = it }
            referer?.let { headers["Referer"] = it }
            spec.withAdditionalHeaders(headers)
        }
        val assetLoader = DefaultAssetLoaderFactory(
            app,
            DefaultDecoderFactory(app),
            Clock.DEFAULT,
            HlsMediaSource.Factory(withCookies),
            DataSourceBitmapLoader(app),
        )

        val handler = Handler(Looper.getMainLooper())
        lateinit var transformer: Transformer
        val progress = ProgressHolder()
        val poll = object : Runnable {
            override fun run() {
                if (!busy) return
                if (transformer.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    Notifier.progress(app, "保存中: $name", progress.progress)
                }
                handler.postDelayed(this, 1_000)
            }
        }

        transformer = Transformer.Builder(app)
            .setAssetLoaderFactory(assetLoader)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    busy = false
                    Notifier.cancel(app, Notifier.ID_SAVE)
                    thread {
                        val ok = runCatching { copyToDownloads(app, out, name) }.isSuccess
                        out.delete()
                        handler.post {
                            if (ok) Notifier.message(app, "MP4を保存しました", "Download/WaseMoo/$name")
                            else toast("保存先への書き込みに失敗しました")
                        }
                    }
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    busy = false
                    Notifier.cancel(app, Notifier.ID_SAVE)
                    out.delete()
                    toast("保存に失敗しました: ${exportException.errorCodeName}")
                }
            })
            .build()

        val item = MediaItem.Builder().setUri(m3u8).setMimeType(MimeTypes.APPLICATION_M3U8).build()
        toast("保存を開始しました（通知に進捗が出ます）")
        Notifier.progress(app, "保存中: $name", 0)
        transformer.start(item, out.absolutePath)
        handler.postDelayed(poll, 1_000)
    }

    private fun copyToDownloads(ctx: Context, file: File, name: String) {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/WaseMoo")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("insert failed")
        resolver.openOutputStream(uri)!!.use { os -> file.inputStream().use { it.copyTo(os) } }
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    }

    private fun toast(s: String) = Toast.makeText(context, s, Toast.LENGTH_LONG).show()
}
