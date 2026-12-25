package dev.tessera.app

import android.app.Application
import android.content.Intent
import android.content.res.Configuration
import androidx.work.ListenableWorker.Result
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import dev.tessera.app.work.ClockReceiver
import dev.tessera.app.work.RefreshWorker
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class RefreshWorkerTest {
    @get:Rule val phone = PhoneRule()
    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = app.graph.store

    private fun widget(data: String) = """{ "name": "W", "size": [170, 170], "data": { $data }, "draw": [{ "type": "circle", "r": 5, "fill": "#ffffff" }] }"""
    private val still = widget("")
    private val phoneData = widget(""""a": { "type": "device" }""")
    private val steps = widget(""""a": { "type": "steps" }""")

    private fun work(name: String): WorkInfo? = WorkManager.getInstance(app).getWorkInfosForUniqueWork(name).get().singleOrNull()
    private fun pending(name: String) = work(name)?.takeIf { !it.state.isFinished }
    private suspend fun run() = TestListenableWorkerBuilder<RefreshWorker>(app).build().doWork()

    /** The launcher has to know a place, or it counts as removed. */
    private suspend fun place(id: Int, json: String) {
        org.robolectric.Shadows.shadowOf(android.appwidget.AppWidgetManager.getInstance(app)).addBoundWidget(
            id, android.appwidget.AppWidgetProviderInfo().apply { provider = android.content.ComponentName(app, dev.tessera.app.widget.TesseraWidgetReceiver::class.java) },
        )
        store.place(id, store.add(json))
    }

    @Test fun `every widget is drawn again just after midnight, and only one with data in between`() = runBlocking {
        RefreshWorker.reschedule(app)
        assertNull("Nothing is on the home screen", pending("midnight"))
        place(1, still)
        RefreshWorker.reschedule(app)
        val midnight = ZonedDateTime.now().toLocalDate().plusDays(1).atStartOfDay(ZonedDateTime.now().zone).toInstant().toEpochMilli()
        assertEquals(midnight, pending("midnight")!!.nextScheduleTimeMillis)
        assertNull(pending("refresh"))
        place(2, phoneData)
        RefreshWorker.reschedule(app)
        assertTrue(pending("refresh") != null)
        store.removePlaces(listOf(1, 2))
        RefreshWorker.reschedule(app)
        assertNull(pending("refresh"))
        assertNull(pending("midnight"))
    }

    @Test @Config(sdk = [34]) fun `clocks and countdowns in pictures are drawn again every quarter of an hour`() = runBlocking {
        place(1, still.replace("\"draw\": [", "\"draw\": [{ \"type\": \"text\", \"text\": \"{round(until('2030-01-01') / 60)}\" }, "))
        RefreshWorker.reschedule(app)
        assertTrue(pending("refresh") != null)
    }

    @Test fun `widgets are drawn again when the night begins, and not when the phone is turned`() {
        fun change(by: Configuration.() -> Unit) = app.onConfigurationChanged(Configuration(app.resources.configuration).apply(by))
        change { orientation = Configuration.ORIENTATION_LANDSCAPE }
        assertNull(work("due"))
        change { uiMode = Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_YES }
        assertTrue(work("due") != null)
    }

    @Test fun `places that the launcher has forgotten are cleared`() = runBlocking {
        place(1, still)
        store.place(99, store.add(still))
        assertEquals(Result.success(), run())
        assertEquals(listOf(1), store.places())
    }

    @Test fun `every run sets the next midnight again`() = runBlocking {
        place(1, still)
        assertNull(work("midnight"))
        assertEquals(Result.success(), run())
        val first = pending("midnight")!!
        WorkManagerTestInitHelper.getTestDriver(app)!!.setPeriodDelayMet(first.id)
        waitUntil { work("midnight")!!.run { generation > first.generation && state == WorkInfo.State.ENQUEUED } }
        assertEquals("Not a day after it ran, but at midnight", first.nextScheduleTimeMillis, work("midnight")!!.nextScheduleTimeMillis)
    }

    private fun waitUntil(isTrue: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (!isTrue()) check(System.currentTimeMillis() < deadline) { "Took too long" }.also { Thread.sleep(20) }
    }

    @Test fun `midnight follows the clock where the day is not 24 hours long`() {
        fun next(now: String) = RefreshWorker.nextMidnight(ZonedDateTime.parse(now)).toOffsetDateTime().toString()
        assertEquals("2026-03-30T00:00+02:00", next("2026-03-29T00:00:00+01:00[Europe/Berlin]"))
        assertEquals("2026-10-26T00:00+01:00", next("2026-10-25T00:00:00+02:00[Europe/Berlin]"))
        // The clocks go from 24:00 to 01:00 on this night.
        assertEquals("2026-04-24T01:00+03:00", next("2026-04-23T12:00:00+02:00[Africa/Cairo]"))
    }

    @Test fun `a changed clock sets midnight again`() = runBlocking {
        place(1, still)
        ClockReceiver().onReceive(app, Intent(Intent.ACTION_TIMEZONE_CHANGED))
        waitUntil { work("due")?.state == WorkInfo.State.SUCCEEDED }
        assertTrue(pending("midnight") != null)
    }

    @Test fun `the step sensor is read from expedited work, because it is silent in the background`() = runBlocking {
        place(1, steps)
        assertEquals(Result.success(), run())
        assertTrue(work("due") != null)
    }

    @Test @Config(sdk = [30]) fun `before Android 12 a step widget refreshes like any other`() = runBlocking {
        place(1, steps)
        assertEquals(Result.success(), run())
        assertNull(work("due"))
    }
}
