package com.advnotes.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.launch
import com.advnotes.app.AdvNotesApp
import java.util.concurrent.TimeUnit

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val job get() = inputData.getString("job")

    private fun note(text: String, done: Int = 0, total: Int = 0): androidx.work.ForegroundInfo {
        val nm = applicationContext.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel(CHANNEL, com.advnotes.app.i18n.tr("Backup"), android.app.NotificationManager.IMPORTANCE_LOW))
        val open = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)
        val n = androidx.core.app.NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(com.advnotes.app.R.drawable.ic_notify)
            .setContentTitle(if (job == "restore") com.advnotes.app.i18n.tr("Restoring from Google Drive") else com.advnotes.app.i18n.tr("Backing up to Google Drive"))
            .setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setProgress(total, done, total == 0)
            .setContentIntent(open?.let { android.app.PendingIntent.getActivity(applicationContext, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE) })
            .build()
        return if (android.os.Build.VERSION.SDK_INT >= 29) androidx.work.ForegroundInfo(NOTE_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else androidx.work.ForegroundInfo(NOTE_ID, n)
    }

    override suspend fun getForegroundInfo() = note(com.advnotes.app.i18n.tr("Starting…"))

    override suspend fun doWork(): Result {
        val app = applicationContext as AdvNotesApp
        job?.let { j ->
            // Asked for by hand: as a foreground job it keeps its connection when the app is left, and has no time limit.
            runCatching { setForeground(note(com.advnotes.app.i18n.tr("Starting…"))) }
            val r = kotlinx.coroutines.coroutineScope {
                val shown = launch { app.drive.progress.collect { p -> if (p != null) runCatching { setForeground(note(com.advnotes.app.i18n.tr("{0} of {1}", p.first, p.second), p.first, p.second)) } } }
                try { if (j == "restore") app.drive.restore() else app.drive.sync() } finally { shown.cancel() }
            }
            return if (r is SyncStatus.Error && runAttemptCount < 5) Result.retry() else Result.success()
        }
        app.repo.refresh(); app.repo.purgeTrash()
        // Android stops a job after ten minutes: a big first backup goes in turns.
        val r = app.drive.sync(budgetMs = 8 * 60_000L)
        if (r is SyncStatus.Done && app.drive.unfinished) syncSoon(applicationContext)
        return when (r) {
            is SyncStatus.Error -> if (runAttemptCount < 3) Result.retry() else Result.failure()
            else -> Result.success()
        }
    }

    companion object {
        private const val PERIODIC = "drive-sync-periodic"
        private const val ONCE = "drive-sync-once"
        private const val NOW = "drive-now"
        private const val CHANNEL = "backup"
        private const val NOTE_ID = 7301

        /** Back up now, or restore: carries on when the app is left, with a notification showing how far it is. */
        fun runNow(context: Context, restore: Boolean = false) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .setInputData(androidx.work.workDataOf("job" to if (restore) "restore" else "backup"))
                .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, req)
        }
        private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) { wm.cancelUniqueWork(PERIODIC); return }
            val req = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS).setConstraints(constraints).build()
            wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        /** Sync soon (debounced), e.g. after leaving a notebook. */
        fun syncSoon(context: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .setInitialDelay(5, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.REPLACE, req)
        }
    }
}
