package jp.wasemoo.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Wi-Fi 接続中かつ充電中に自動視聴を走らせる（条件を外れると自動で中断される） */
object AutoWatchScheduler {
    private const val PERIODIC = "autowatch"
    private const val NOW = "autowatch-now"

    private val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)
        .setRequiresCharging(true)
        .build()

    fun apply(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (AppPrefs(ctx).autoWatch) {
            wm.enqueueUniquePeriodicWork(
                PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<AutoWatchWorker>(15, TimeUnit.MINUTES).setConstraints(constraints).build(),
            )
        } else {
            wm.cancelUniqueWork(PERIODIC)
            wm.cancelUniqueWork(NOW)
        }
    }

    fun runNow(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniqueWork(
            NOW, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<AutoWatchWorker>().setConstraints(constraints).build(),
        )
    }
}
