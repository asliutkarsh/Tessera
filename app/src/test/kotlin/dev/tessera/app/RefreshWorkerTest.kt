package dev.tessera.app

import android.app.Application
import android.content.Intent
import androidx.work.ListenableWorker.Result
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import dev.tessera.app.work.ClockReceiver
import dev.tessera.app.work.RefreshWorker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
class RefreshWorkerTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val repository = app.graph.repository

    @Before fun startWorkManager() = WorkManagerTestInitHelper.initializeTestWorkManager(app)

    private fun widget(source: String) =
        """{ "name": "W", "sources": { "a": $source }, "layout": { "type": "metric", "label": "L", "value": "{{ ${'$'}a.value }}" } }"""

    private val water = widget("""{ "type": "counter", "id": "water" }""")
    private val steps = widget("""{ "type": "steps" }""")

    private fun work(name: String): WorkInfo? = WorkManager.getInstance(app).getWorkInfosForUniqueWork(name).get().singleOrNull()
    private fun pending(name: String) = work(name)?.takeIf { !it.state.isFinished }
    private suspend fun run() = TestListenableWorkerBuilder<RefreshWorker>(app).build().doWork()

    @Test fun `a daily counter is drawn again just after midnight, and nothing else runs for it`() = runBlocking {
        repository.place(1, repository.save(null, water))
        RefreshWorker.reschedule(app)
        val midnight = ZonedDateTime.now().toLocalDate().plusDays(1).atStartOfDay(ZonedDateTime.now().zone).toInstant().toEpochMilli()
        assertEquals(midnight, pending("midnight")!!.nextScheduleTimeMillis)
        assertNull(pending("refresh"))

        repository.place(1, repository.save(null, widget("""{ "type": "counter", "id": "water", "resets": "never" }""")))
        RefreshWorker.reschedule(app)
        assertNull("This one never changes by itself", pending("midnight"))
    }

    @Test fun `every run sets the next midnight again`() = runBlocking {
        repository.place(1, repository.save(null, water))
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
        repository.place(1, repository.save(null, water))
        ClockReceiver().onReceive(app, Intent(Intent.ACTION_TIMEZONE_CHANGED))
        waitUntil { work("due")?.state == WorkInfo.State.SUCCEEDED }
        assertTrue(pending("midnight") != null)
    }

    @Test fun `the step sensor is read from expedited work, because it is silent in the background`() = runBlocking {
        repository.place(1, repository.save(null, steps))
        assertEquals(Result.success(), run())
        assertTrue(work("due") != null)
    }

    @Test @Config(sdk = [30]) fun `before Android 12 a step widget refreshes like any other`() = runBlocking {
        repository.place(1, repository.save(null, steps))
        run()
        assertNull(work("due"))
    }
}
