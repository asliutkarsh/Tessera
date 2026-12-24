package dev.tessera.app.work

import android.content.Context
import android.os.Build
import androidx.glance.appwidget.updateAll
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.tessera.app.graph
import dev.tessera.app.widget.TesseraWidget
import dev.tessera.core.RefreshPlanner
import dev.tessera.core.StepsSource
import dev.tessera.core.changesAtMidnight
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** With a template id, fetches that template now. Without one, does whatever is due. */
class RefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val repository = applicationContext.graph.repository
        val templateId = inputData.getString(TEMPLATE_ID)
        if (templateId == null) {
            scheduleMidnight(applicationContext)
            if (!inputData.getBoolean(IS_EXPEDITED, false) && canExpedite && needsStepSensor()) {
                refreshDue(applicationContext)
                return Result.success()
            }
        }
        val ok = if (templateId != null) repository.refresh(templateId) else repository.refreshPlaced()
        repository.redraw()
        TesseraWidget().updateAll(applicationContext)
        // A few quick retries cover a phone that was briefly offline. After that the next period will do.
        return if (ok || templateId != null || runAttemptCount >= MAX_RETRIES) Result.success() else Result.retry()
    }

    /** Since Android 9 the step sensor is silent for an app in the background. Expedited work does not count as that. */
    private suspend fun needsStepSensor() =
        applicationContext.graph.repository.placedTemplates().any { template -> template.sources.values.any { it is StepsSource } }

    companion object {
        private const val TEMPLATE_ID = "templateId"
        private const val IS_EXPEDITED = "isExpedited"
        private const val PERIODIC = "refresh"
        private const val MIDNIGHT = "midnight"
        private const val DUE = "due"
        private const val MAX_RETRIES = 2

        /** Before Android 12, expedited work has to show a notification. */
        private val canExpedite get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        private fun OneTimeWorkRequest.Builder.expeditedIfPossible() = apply {
            if (canExpedite) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }

        fun refreshNow(context: Context, templateId: String) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setInputData(workDataOf(TEMPLATE_ID to templateId))
                .expeditedIfPossible()
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$PERIODIC-$templateId", ExistingWorkPolicy.REPLACE, request)
        }

        /** Draws every widget again, and fetches what is due. */
        fun refreshDue(context: Context) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setInputData(workDataOf(IS_EXPEDITED to true))
                .expeditedIfPossible()
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(DUE, ExistingWorkPolicy.KEEP, request)
        }

        /** Call after anything that changes which widgets are placed or what they contain. */
        suspend fun reschedule(context: Context) {
            scheduleMidnight(context)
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

        /** Runs once a day. Every run sets the time of the next one, because not all days are equally long. */
        private suspend fun scheduleMidnight(context: Context) {
            val manager = WorkManager.getInstance(context)
            if (context.graph.repository.placedTemplates().none { it.changesAtMidnight }) {
                manager.cancelUniqueWork(MIDNIGHT)
                return
            }
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(1, TimeUnit.DAYS)
                .setNextScheduleTimeOverride(nextMidnight(ZonedDateTime.now()).toInstant().toEpochMilli())
                .build()
            manager.enqueueUniquePeriodicWork(MIDNIGHT, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** The start of the next day, which is not 00:00 where the clocks change at midnight. */
        internal fun nextMidnight(now: ZonedDateTime): ZonedDateTime = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
    }
}
