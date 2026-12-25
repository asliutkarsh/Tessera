package dev.tessera.app.work

import android.content.Context
import android.os.Build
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
import dev.tessera.app.data.motionOf
import dev.tessera.app.graph
import dev.tessera.app.widget.HomeWidgets
import dev.tessera.core.MIN_REFRESH_MINUTES
import dev.tessera.core.RefreshPlanner
import dev.tessera.core.StepsSource
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** With a widget id, reads the data of that widget now. Without one, reads whatever is due and draws every widget again. */
class RefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val store = applicationContext.graph.store
        val home = applicationContext.graph.home
        val widgetId = inputData.getString(WIDGET_ID)
        if (widgetId != null) {
            store.get(widgetId)?.let { motionOf(it.json) }?.let { store.refresh(it.sources.values, force = true) }
            home.updateAll(widgetId)
            return Result.success()
        }
        scheduleMidnight(applicationContext)
        // Since Android 9 the step sensor is silent for an app in the background. Expedited work does not count as that.
        if (!inputData.getBoolean(IS_EXPEDITED, false) && canExpedite && store.placedSources().any { it is StepsSource }) {
            refreshDue(applicationContext)
            return Result.success()
        }
        home.forgetRemoved()
        val ok = store.refreshPlaced()
        applicationContext.graph.photos.keepOnly(store.answers())
        home.updateAll()
        // A few quick retries cover a phone that was briefly offline. After that the next period will do.
        return if (ok || runAttemptCount >= MAX_RETRIES) Result.success() else Result.retry()
    }

    companion object {
        private const val WIDGET_ID = "widgetId"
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

        /** Work that waits for years. While there is any, WorkManager leaves its receiver switched on. */
        fun keepWaiting(context: Context) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>().setInitialDelay(3650, TimeUnit.DAYS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("waiting", ExistingWorkPolicy.KEEP, request)
        }

        fun refreshNow(context: Context, widgetId: String) {
            if (dev.tessera.app.widget.trial == "nowork") return
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setInputData(workDataOf(WIDGET_ID to widgetId))
                .expeditedIfPossible()
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$PERIODIC-$widgetId", ExistingWorkPolicy.REPLACE, request)
        }

        /** Draws every widget again, and reads what is due. */
        fun refreshDue(context: Context) {
            if (dev.tessera.app.widget.trial == "nowork") return
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setInputData(workDataOf(IS_EXPEDITED to true))
                .expeditedIfPossible()
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(DUE, ExistingWorkPolicy.KEEP, request)
        }

        /** Call after anything that changes which widgets are placed or what they contain. */
        suspend fun reschedule(context: Context) {
            if (dev.tessera.app.widget.trial == "nowork") return
            scheduleMidnight(context)
            val manager = WorkManager.getInstance(context)
            val needed = RefreshPlanner.periodMinutes(context.graph.store.placedSources())
            // A flipbook stands still between two drawings, apart from the clocks on top of it.
            val minutes = if (!HomeWidgets.canPlay && context.graph.store.showsTime()) MIN_REFRESH_MINUTES.toLong() else needed
            if (minutes == null) {
                manager.cancelUniqueWork(PERIODIC)
                return
            }
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(minutes, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            manager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** Runs once a day, because any drawing can show the date. Every run sets the time of the next one, as not all days are equally long. */
        private suspend fun scheduleMidnight(context: Context) {
            val manager = WorkManager.getInstance(context)
            if (context.graph.store.places().isEmpty()) {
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
