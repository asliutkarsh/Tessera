package dev.tessera.core.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class TextsTest {
    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val british = Texts(Locale.UK, kolkata, hours24 = true)
    private val german = Texts(Locale.GERMANY, kolkata, hours24 = true)

    @Test fun `numbers follow their pattern`() {
        assertEquals("22", british.number(21.5, "0"))
        assertEquals("21.50", british.number(21.5, "0.00"))
        assertEquals("07", british.number(7.0, "00"))
        assertEquals("1,234,567", british.number(1234567.2, "#,##0"))
        assertEquals("8,054 steps", british.number(8054.0, "#,##0 steps"))
        assertEquals("£3.10", british.number(3.1, "£0.00"))
    }

    @Test fun `without a pattern there are at most two decimals`() {
        assertEquals("3", british.number(3.0, null))
        assertEquals("0.33", british.number(1 / 3.0, null))
        assertEquals("1234567", british.number(1234567.0, null))
    }

    @Test fun `half is rounded up, and nothing is ever minus zero`() {
        assertEquals("3", british.number(2.5, "0"))
        assertEquals("1", british.number(0.5, "0"))
        assertEquals("0", british.number(-0.2, "0"))
        assertEquals("0.0", british.number(-0.04, "0.0"))
        assertEquals("-1", british.number(-0.9, "0"))
    }

    @Test fun `numbers and names follow the language of the phone`() {
        assertEquals("1.234,5", german.number(1234.5, "#,##0.0"))
        val day = Value.Text("2027-03-04")
        assertEquals("Thu 4 Mar", british.date(day, "EEE d MMM"))
        assertEquals("Donnerstag, 4. März", german.date(day, "EEEE, d. MMMM"))
    }

    @Test fun `times are shown in the time zone of the phone`() {
        assertEquals("05:30", british.date(Value.Text("2027-01-14T00:00:00Z"), "HH:mm"))
        assertEquals("15 Jan 01:00", british.date(Value.Text("2027-01-14T20:30:00+01:00"), "d MMM HH:mm"))
        assertEquals("a time without a zone is meant to be here", "09:15", british.date(Value.Text(" 2027-01-14T09:15 "), "HH:mm"))
        assertEquals("a day starts at midnight", "00:00", british.date(Value.Text("2027-01-14"), "HH:mm"))
        val summer = Texts(Locale.UK, ZoneId.of("Europe/London"), hours24 = true)
        assertEquals("13:00", summer.date(Value.Text("2027-07-01T12:00:00Z"), "HH:mm"))
        assertEquals("12:00", summer.date(Value.Text("2027-01-01T12:00:00Z"), "HH:mm"))
    }

    @Test fun `seconds and milliseconds since 1970 are told apart`() {
        val at = ZonedDateTime.of(2027, 1, 14, 9, 0, 0, 0, kolkata).toEpochSecond()
        assertEquals("2027-01-14 09:00", british.date(Value.Num(at.toDouble()), "yyyy-MM-dd HH:mm"))
        assertEquals("2027-01-14 09:00", british.date(Value.Num(at * 1000.0), "yyyy-MM-dd HH:mm"))
    }

    @Test fun `the pattern time follows the clock of the phone and leaves out AM and PM`() {
        val evening = Value.Text("2027-01-14T19:05")
        assertEquals("19:05", british.date(evening, "time"))
        assertEquals("7:05", Texts(Locale.UK, kolkata, hours24 = false).date(evening, "time"))
        assertEquals("12:05", Texts(Locale.UK, kolkata, hours24 = false).date(Value.Text("2027-01-14T00:05"), "time"))
    }

    @Test fun `what is no date shows as a dash`() {
        for (value in listOf(Value.Missing, Value.Text("soon"), Value.Text(""), Value.Text("2027-13-40"), Value.Num(1e300), Value.Num(-1e300), Value.Text("+999999999-12-31T23:59:59-18:00"))) {
            assertNull("$value", british.time(value))
            assertEquals("–", british.date(value, "HH:mm"))
        }
    }

    @Test fun `a broken date pattern is a mistake that says how to write one`() {
        for (pattern in listOf("price", "HHHHH", "'open", "dp")) try {
            british.date(Value.Text("2027-01-14"), pattern)
            throw AssertionError("$pattern should have failed")
        } catch (e: FormulaException) {
            assertTrue(e.message, "\"$pattern\" is not a date pattern" in e.message!! && "EEE d MMM" in e.message!!)
        }
    }

    @Test fun `patterns for dates and numbers are told apart`() {
        for (pattern in listOf("EEE d MMM", "HH:mm", "time", "d.M.")) assertTrue(pattern, Texts.isDate(pattern))
        for (pattern in listOf("0", "0.0", "00", "#,##0", "0 km", "0.0k", "€0")) assertFalse(pattern, Texts.isDate(pattern))
    }
}
