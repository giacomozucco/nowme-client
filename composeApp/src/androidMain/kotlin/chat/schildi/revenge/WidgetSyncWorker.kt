package chat.schildi.revenge

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import chat.schildi.revenge.glue.AndroidSyncOrchestrationAppStateProvider
import kotlinx.coroutines.delay

/**
 * NowMe: the widget shows the synced chat list, but the app only syncs while it is open.
 * Every push (new message, or messages read on another device) lets it sync for a moment.
 */
class WidgetSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        AndroidSyncOrchestrationAppStateProvider.whileActive { delay(SYNC_TIME) }
        return Result.success()
    }

    companion object {
        private const val NAME = "widget-sync"
        private const val SYNC_TIME = 20_000L

        fun schedule(context: Context) {
            if (!InboxWidget.isInstalled(context)) return
            // Replacing restarts the time, so that a burst of messages is a single longer sync.
            val request = OneTimeWorkRequestBuilder<WidgetSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
