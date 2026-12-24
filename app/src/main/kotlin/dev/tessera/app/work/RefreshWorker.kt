package dev.tessera.app.work

import android.content.Context
import android.os.Build
import androidx.glance.appwidget.updateAll
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.tessera.app.graph
import dev.tessera.app.widget.TesseraWidget
import dev.tessera.core.RefreshPlanner
import java.util.concurrent.TimeUnit

/** With a template id, fetches that template now. Without one, does whatever is due. */
class RefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val repository = applicationContext.graph.repository
        val templateId = inputData.getString(TEMPLATE_ID)
        val ok = if (templateId != null) repository.refresh(templateId) else repository.refreshPlaced()
        TesseraWidget().updateAll(applicationContext)
        // A few quick retries cover a phone that was briefly offline. After that the next period will do.
        return if (ok || templateId != null || runAttemptCount >= MAX_RETRIES) Result.success() else Result.retry()
    }

    companion object {
        private const val TEMPLATE_ID = "templateId"
        private const val PERIODIC = "refresh"
        private const val MAX_RETRIES = 2

        fun refreshNow(context: Context, templateId: String) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setInputData(workDataOf(TEMPLATE_ID to templateId))
                .apply {
                    // Before Android 12, expedited work has to show a notification.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    }
                }
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$PERIODIC-$templateId", ExistingWorkPolicy.REPLACE, request)
        }

        /** Call after anything that changes which widgets are placed or what they contain. */
        suspend fun reschedule(context: Context) {
            val manager = WorkManager.getInstance(context)
            val minutes = RefreshPlanner.periodMinutes(context.graph.repository.placedTemplates())
            if (minutes == null) {
                manager.cancelUniqueWork(PERIODIC)
                return
            }
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(minutes, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            manager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
