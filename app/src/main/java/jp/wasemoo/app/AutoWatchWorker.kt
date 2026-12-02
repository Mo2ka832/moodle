package jp.wasemoo.app

import android.content.Context
import android.provider.Settings
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

class AutoWatchWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val store = AutoWatchStore(ctx)
        if (!AppPrefs(ctx).autoWatch) return Result.success()
        if (!Settings.canDrawOverlays(ctx)) {
            store.log("中止: 「他のアプリの上に重ねて表示」が許可されていません")
            Notifier.message(ctx, "自動視聴を開始できません", "設定から「他のアプリの上に重ねて表示」を許可してください")
            return Result.success()
        }
        if (!running.compareAndSet(false, true)) return Result.success()
        try {
            setForeground(Notifier.foregroundInfo(ctx, "準備中…"))
            withContext(Dispatchers.Main) {
                AutoWatchSession(ctx, store) { status ->
                    setForegroundAsync(Notifier.foregroundInfo(ctx, status))
                }.run()
            }
        } catch (e: CancellationException) {
            store.log("中断（Wi-Fi切断・充電終了など）")
            throw e
        } catch (e: Exception) {
            store.log("エラー: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            running.set(false)
        }
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        Notifier.foregroundInfo(applicationContext, "自動視聴中")

    companion object {
        private val running = AtomicBoolean(false)
    }
}
