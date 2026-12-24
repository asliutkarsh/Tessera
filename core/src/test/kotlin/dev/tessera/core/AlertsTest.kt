package dev.tessera.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class AlertsTest {
    private val now = 1_700_000_000_000L
    private val minute = 60_000L
    private val format = FormatContext(Locale.US, ZoneId.of("UTC"), now)

    private fun template(vararg alerts: Alert) =
        WidgetTemplate(name = "Gold", sources = mapOf("gold" to RestSource("https://example.com")), alerts = alerts.toList(), layout = TextCard("x"))

    private fun check(alert: Alert, json: String?, failed: Set<String> = emptySet()): AlertCheck {
        val data = json?.let { mapOf("gold" to SourceSnapshot(Json.parseToJsonElement(it), now)) }.orEmpty()
        return Alerts.check("w1", template(alert), data, format, failed).single()
    }

    @Test fun `an alert is true, false, or unknown while data is missing`() {
        val alert = Alert("\$gold.price < 90000", "Gold is {{ \$gold.price | currency:USD }}")
        assertEquals(true, check(alert, """{"price":"89000"}""").active)
        assertEquals("Gold is $89,000", check(alert, """{"price":"89000"}""").message)
        assertEquals("Gold", check(alert, null).title)
        assertEquals("Now 1", check(alert.copy(title = "Now {{ \$gold.price }}"), """{"price":1}""").title)
        assertEquals(false, check(alert, """{"price":90000}""").active)
        assertEquals(null, check(alert, "{}").active)
        assertEquals(null, check(alert, null).active)
        assertEquals(true, check(Alert("\$gold@failed", "Down"), null, failed = setOf("gold")).active)
    }

    @Test fun `an alert on a list is true when any item is`() {
        val alert = Alert("\$gold.parts[*].status != 'up'", "Down")
        assertEquals(true, check(alert, """{"parts":[{"status":"up"},{"status":"down"},{}]}""").active)
        assertEquals(false, check(alert, """{"parts":[{"status":"up"},{}]}""").active)
        assertEquals(null, check(alert, """{"parts":[]}""").active)
    }

    @Test fun `the state of an alert survives new words, and belongs to one template`() {
        val alert = Alert("\$gold.price < 1", "a")
        fun keys(scope: String, vararg alerts: Alert) = Alerts.check(scope, template(*alerts), emptyMap(), format).map { it.key }
        assertEquals(keys("w1", alert), keys("w1", alert.copy(message = "b", everyMinutes = 90)))
        assertNotEquals(keys("w1", alert), keys("w2", alert))
        assertEquals(2, keys("w1", alert, alert.copy(message = "b")).toSet().size)
    }

    @Test fun `notifies once when it becomes true, and not too often`() {
        val on = AlertCheck("k", true, "", "", everyMinutes = 60)
        val off = on.copy(active = false)
        val unknown = on.copy(active = null)
        var state: AlertState? = null
        fun step(check: AlertCheck, minutes: Int): Boolean =
            Alerts.decide(check, state, now + minutes * minute).also { state = it.state }.notify

        assertEquals(false, step(unknown, 0))
        assertEquals(true, step(on, 0))
        assertEquals("Still true", false, step(on, 200))
        assertEquals("Data went missing and came back", listOf(false, false), listOf(step(unknown, 210), step(on, 220)))
        assertEquals("Long enough after the first", listOf(false, true), listOf(step(off, 230), step(on, 240)))
        assertEquals("Hovers around the limit", listOf(false, false), listOf(step(off, 250), step(on, 260)))
        assertEquals("Still true once the wait is over", listOf(false, true, false), listOf(step(on, 299), step(on, 300), step(on, 400)))
        assertEquals(listOf(false, true), listOf(step(off, 410), step(on, 420)))
    }

    @Test fun `a clock that moved back does not silence an alert`() {
        val check = AlertCheck("k", true, "", "", everyMinutes = 60)
        assertEquals(true, Alerts.decide(check, AlertState(active = false, notifiedAt = now + 1_000 * minute), now).notify)
    }
}
