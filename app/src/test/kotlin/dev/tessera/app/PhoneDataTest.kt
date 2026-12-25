package dev.tessera.app

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.CalendarContract
import dev.tessera.app.data.Access
import dev.tessera.app.data.CalendarReader
import dev.tessera.app.data.DeviceReader
import dev.tessera.app.data.StepReader
import dev.tessera.app.data.UnavailableException
import dev.tessera.core.CalendarSource
import dev.tessera.core.DeviceSource
import dev.tessera.core.StepsSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowSensor
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
class PhoneDataTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    /** Runs the real SQL of a query, over a table with the columns of the real provider. */
    class FakeCalendar : ContentProvider() {
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor {
            val (from, to) = uri.pathSegments.takeLast(2).map(String::toLong)
            return database.query("instances", projection, "($selection) AND \"end\" >= $from AND \"begin\" <= $to", selectionArgs, null, null, sortOrder)
        }

        override fun onCreate() = true
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0

        companion object {
            lateinit var database: SQLiteDatabase
        }
    }

    private fun installCalendar() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        FakeCalendar.database = SQLiteDatabase.create(null).apply {
            execSQL(
                """CREATE TABLE instances (title TEXT, "begin" INTEGER, "end" INTEGER, allDay INTEGER, eventLocation TEXT,
                calendar_displayName TEXT, visible INTEGER, selfAttendeeStatus INTEGER, eventStatus INTEGER)""",
            )
        }
        Robolectric.buildContentProvider(FakeCalendar::class.java).create(ProviderInfo().apply { authority = CalendarContract.AUTHORITY })
    }

    private fun event(title: String?, start: String, end: String, allDay: Boolean = false, visible: Int = 1, reply: Int? = 0, status: Int? = 1, place: String? = null) =
        FakeCalendar.database.execSQL(
            "INSERT INTO instances VALUES (?, ?, ?, ?, ?, 'Home', ?, ?, ?)",
            arrayOf<Any?>(title, millis(start), millis(end), if (allDay) 1 else 0, place, visible, reply, status),
        )

    private fun millis(time: String) = ZonedDateTime.parse(time).toInstant().toEpochMilli()

    private fun read(days: Int, now: String) = CalendarReader(app).read(days, ZonedDateTime.parse(now))
    private fun JsonObject.titles() = getValue("events").jsonArray.map { it.jsonObject.getValue("title").jsonPrimitive.content }

    @Test fun `only events that are visible, accepted and still to come are listed, in order`() {
        installCalendar()
        event("Dinner", "2026-03-10T19:00:00Z", "2026-03-10T21:00:00Z", place = " Cafe ")
        event("Going on", "2026-03-10T09:30:00Z", "2026-03-10T10:30:00Z")
        event("Over", "2026-03-10T08:00:00Z", "2026-03-10T09:00:00Z")
        event("Tomorrow", "2026-03-11T23:00:00Z", "2026-03-12T01:00:00Z", reply = null, status = null)
        event("Too far", "2026-03-12T00:00:00Z", "2026-03-12T01:00:00Z")
        event("Hidden", "2026-03-10T12:00:00Z", "2026-03-10T13:00:00Z", visible = 0)
        event("Declined", "2026-03-10T12:00:00Z", "2026-03-10T13:00:00Z", reply = 2)
        event("Cancelled", "2026-03-10T12:00:00Z", "2026-03-10T13:00:00Z", status = 2)
        val data = read(2, "2026-03-10T10:00:00Z")
        assertEquals(listOf("Going on", "Dinner", "Tomorrow"), data.titles())
        assertEquals(
            """{"title":"Dinner","start":"2026-03-10T19:00:00Z","end":"2026-03-10T21:00:00Z","allDay":false,"location":"Cafe","calendar":"Home"}""",
            data.getValue("next").toString(),
        )
        assertFalse("What is not known is left out", "location" in data.getValue("events").jsonArray.first().jsonObject)
    }

    @Test fun `all-day events land on their own day, east and west of Greenwich`() {
        installCalendar()
        event("Monday", "2026-03-09T00:00:00Z", "2026-03-10T00:00:00Z", allDay = true)
        event("Tuesday", "2026-03-10T00:00:00Z", "2026-03-11T00:00:00Z", allDay = true)
        event("Wednesday", "2026-03-11T00:00:00Z", "2026-03-12T00:00:00Z", allDay = true)
        listOf(
            "2026-03-10T03:00:00+05:30[Asia/Kolkata]", "2026-03-10T23:30:00+05:30[Asia/Kolkata]",
            "2026-03-10T00:30:00-07:00[America/Los_Angeles]", "2026-03-10T20:00:00-07:00[America/Los_Angeles]",
        ).forEach { now ->
            val data = read(1, now)
            assertEquals(now, listOf("Tuesday"), data.titles())
            val start = data.getValue("events").jsonArray.single().jsonObject.getValue("start").jsonPrimitive.content
            assertEquals("2026-03-10T00:00:00" + now.substring(19, 25), start)
        }
    }

    @Test fun `next is a meeting that has yet to start, and is absent when there is nothing`() {
        installCalendar()
        assertEquals("""{"events":[]}""", read(1, "2026-03-10T10:00:00Z").toString())
        event("Holiday", "2026-03-10T00:00:00Z", "2026-03-11T00:00:00Z", allDay = true)
        assertEquals(listOf("Holiday"), read(1, "2026-03-10T10:00:00Z").titles())
        assertFalse("A holiday has no time to be there", "next" in read(1, "2026-03-10T10:00:00Z"))
        fun next() = read(1, "2026-03-10T10:00:00Z").getValue("next").jsonObject.getValue("title").jsonPrimitive.content
        event("Going on", "2026-03-10T09:30:00Z", "2026-03-10T10:30:00Z")
        assertEquals("Going on", next())
        repeat(25) { event("Call $it", "2026-03-10T1${1 + it / 5}:${10 + it % 5}:00Z", "2026-03-10T18:00:00Z") }
        assertEquals("Call 0", next())
        assertEquals(20, read(1, "2026-03-10T10:00:00Z").titles().size)
    }

    @Test fun `without permission or a sensor the message says what to do`() {
        val calendar = assertThrows(UnavailableException::class.java) { read(1, "2026-03-10T10:00:00Z") }
        assertEquals("Allow calendar access in the app", calendar.message)
        val denied = assertThrows(UnavailableException::class.java) { runBlocking { StepReader(app).read() } }
        assertEquals("Allow physical activity access in the app", denied.message)
        shadowOf(app).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        val absent = assertThrows(UnavailableException::class.java) { runBlocking { StepReader(app).read() } }
        assertEquals("This phone has no step counter", absent.message)
    }

    @Test fun `the step counter is asked once and then left alone`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        val sensors = shadowOf(app.getSystemService(SensorManager::class.java))
        val counter = ShadowSensor.newInstance(Sensor.TYPE_STEP_COUNTER)
        sensors.addSensor(counter)
        val reading = async(start = CoroutineStart.UNDISPATCHED) { StepReader(app).read() }
        yield()
        assertTrue(sensors.hasListener(sensors.listeners.single()))
        sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder().setSensor(counter).setValues(floatArrayOf(4321f)).build())
        assertEquals(4321L, reading.await()!!.sinceBoot)
        assertTrue("It stops listening", sensors.listeners.isEmpty())
        assertNull("A sensor that says nothing is not waited for forever", StepReader(app).read())
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test fun `online means that the internet was reached, not just a router`() {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, capabilities)
        assertFalse(DeviceReader(app) { false }.isOnline())
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        assertTrue(DeviceReader(app) { false }.isOnline())
        shadowOf(connectivity).setActiveNetworkInfo(null)
        assertFalse(DeviceReader(app) { false }.isOnline())
    }

    private val everything = listOf(CalendarSource(), StepsSource(), DeviceSource)

    @Test fun `permissions are asked for only when a widget needs them`() {
        assertEquals(emptyList<String>(), Access.missing(app, listOf(DeviceSource)))
        assertEquals(listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.ACTIVITY_RECOGNITION), Access.missing(app, everything))
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        assertEquals(listOf(Manifest.permission.ACTIVITY_RECOGNITION), Access.missing(app, everything))
    }

    @Test @Config(sdk = [28]) fun `older versions of Android only have a calendar permission`() {
        assertEquals(listOf(Manifest.permission.READ_CALENDAR), Access.missing(app, everything))
    }

    @Test fun `a phone that does not say how full its battery is shows no wrong number`() {
        fun level() = DeviceReader(app) { false }.read().getValue("battery").jsonObject["level"]?.jsonPrimitive?.content
        val battery = app.getSystemService(android.os.BatteryManager::class.java)
        shadowOf(battery).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, Int.MIN_VALUE)
        assertNull(level())
        @Suppress("DEPRECATION")
        app.sendStickyBroadcast(android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED).putExtra(android.os.BatteryManager.EXTRA_LEVEL, 30).putExtra(android.os.BatteryManager.EXTRA_SCALE, 50))
        assertEquals("60", level())
        shadowOf(battery).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        assertEquals("80", level())
    }
}
