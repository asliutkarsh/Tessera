package dev.tessera.app

import android.Manifest
import android.app.Activity
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import dev.tessera.app.data.HealthAccess
import dev.tessera.app.ui.HealthActivity
import dev.tessera.app.ui.LockScreenSteps
import dev.tessera.app.ui.MainActivity
import dev.tessera.app.ui.MakerModel
import dev.tessera.app.ui.Subject
import dev.tessera.app.ui.TesseraTheme
import dev.tessera.app.widget.ConfigureActivity
import dev.tessera.app.widget.TesseraWidgetReceiver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import java.io.File

/** What the app says about health and about the lock screen. The pictures end up in `app/build/screens`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-notnight-xhdpi")
class HealthScreensTest {
    @get:Rule(order = 0) val phone = PhoneRule()
    @get:Rule(order = 1) val rule = createEmptyComposeRule()
    private val app: Application = RuntimeEnvironment.getApplication()
    private val output = File("build/screens").apply { mkdirs() }

    private fun <A : Activity> on(scenario: ActivityScenario<A>): A {
        lateinit var activity: A
        scenario.onActivity { activity = it }
        return activity
    }

    /** A dialog has a window of its own. */
    private fun capture(name: String, window: Window? = ShadowDialog.getLatestDialog()?.window) {
        repeat(6) { Thread.sleep(80); rule.waitForIdle() }
        rule.runOnUiThread {
            val view = window!!.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(window, bitmap, {}, Handler(Looper.getMainLooper()))
            File(output, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun waitForText(text: String, substring: Boolean = false) =
        rule.waitUntil(30_000) { rule.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty() }

    private fun widget(data: String) =
        """{ "name": "Night", "size": [360, 170], "background": "#1B2140", "data": $data, "draw": [{ "type": "text", "text": "{night.value|0.0} h", "x": 180, "y": 100, "size": 48, "fill": "#ffffff" }] }"""
    private val night = widget("""{ "night": { "type": "sleep" }, "heart": { "type": "heart" }, "next": { "type": "calendar" } }""")

    private lateinit var scenario: ActivityScenario<MainActivity>

    private fun studio(json: String): MainActivity {
        val id = runBlocking { app.graph.store.add(json) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val activity = on(scenario)
        rule.runOnUiThread { ViewModelProvider(activity)[MakerModel::class.java].open(Subject(id)) }
        waitForText("Add to home screen")
        return activity
    }

    @Test @Config(sdk = [33]) fun `before Android 14 the app Health Connect comes first`() {
        val activity = studio(widget("""{ "night": { "type": "sleep" } }"""))
        rule.onNodeWithText("The numbers are examples until you allow Tessera to read yours.").assertIsDisplayed()
        capture("health-studio", activity.window)
        rule.onNodeWithText("Allow").performClick()
        waitForText("Get Health Connect first")
        capture("health-get")
        rule.onNodeWithText("Open its page").performClick()
        assertEquals("id=${HealthAccess.APP}", shadowOf(app).nextStartedActivity.data?.query)

        FakeHealth.install(app)
        rule.onNodeWithText("Allow").performClick()
        rule.waitForIdle()
        val question = shadowOf(activity).nextStartedActivityForResult.intent
        assertEquals(HealthAccess.APP, question.`package`)
        // Refused twice before, so it answers at once, and the way leads to its settings.
        shadowOf(app.packageManager).run {
            val settings = ComponentName(HealthAccess.APP, "Settings")
            addActivityIfNotPresent(settings)
            addIntentFilterForActivity(settings, IntentFilter("androidx.health.ACTION_HEALTH_CONNECT_SETTINGS").apply { addCategory(Intent.CATEGORY_DEFAULT) })
        }
        shadowOf(app).checkActivities(true)
        rule.runOnUiThread { shadowOf(activity).receiveResult(question, Activity.RESULT_CANCELED, null) }
        rule.waitForIdle()
        assertEquals("androidx.health.ACTION_HEALTH_CONNECT_SETTINGS", shadowOf(app).nextStartedActivity.action)
    }

    @Test fun `Android asks first and Health Connect after it, and part of it is fine too`() {
        shadowOf(app).setSystemService("healthconnect", Shadow.newInstanceOf(android.health.connect.HealthConnectManager::class.java))
        val activity = studio(night)
        fun answer(expected: List<String>, given: List<String>) {
            rule.waitForIdle()
            val question = shadowOf(activity).lastRequestedPermission
            assertEquals(expected, question.requestedPermissions.asList())
            shadowOf(app).grantPermissions(*given.toTypedArray())
            // Android does this before it tells the app. Until then it takes no other question.
            ReflectionHelpers.setField(Activity::class.java, activity, "mHasCurrentPermissionsRequest", false)
            rule.runOnUiThread {
                activity.onRequestPermissionsResult(question.requestCode, question.requestedPermissions, IntArray(expected.size) { if (expected[it] in given) 0 else -1 })
            }
        }
        rule.onNodeWithText("Add to home screen").performClick()
        waitForText("Allow what this widget needs?")
        capture("health-explain")
        rule.onNodeWithText("Continue").performClick()
        val health = listOf(HealthAccess.SLEEP, HealthAccess.PULSE, HealthAccess.RESTING)
        answer(listOf(Manifest.permission.READ_CALENDAR), given = listOf(Manifest.permission.READ_CALENDAR))
        answer(health, given = health - HealthAccess.RESTING)
        waitForText("Some of it stays empty until you allow Tessera to read that too.")

        rule.onNodeWithText("Allow").performClick()
        answer(listOf(HealthAccess.RESTING), given = emptyList())
        rule.waitForIdle()
        assertEquals("Android no longer asks", "android.health.connect.action.MANAGE_HEALTH_PERMISSIONS", shadowOf(app).nextStartedActivity.action)
        shadowOf(app).grantPermissions(HealthAccess.RESTING)
        scenario.moveToState(Lifecycle.State.STARTED).moveToState(Lifecycle.State.RESUMED)
        waitForText("This phone lets Tessera read health data only while the app is open", substring = true)
        capture("health-while-open", activity.window)
    }

    @Test fun `the explaining screen`() {
        val activity = on(ActivityScenario.launch(HealthActivity::class.java))
        waitForText("Where it stays")
        capture("health-why", activity.window)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-night-xhdpi", fontScale = 1.7f) fun `the explaining screen on a small phone with large letters`() {
        val activity = on(ActivityScenario.launch(HealthActivity::class.java))
        waitForText("Where it stays")
        capture("health-why-large", activity.window)
        rule.onNodeWithText("How to take it back").performScrollTo()
        capture("health-why-large-end", activity.window)
    }

    @Test fun `whoever puts something private on the lock screen hears of it first`() {
        val mine = widget("""{ "night": { "type": "sleep" }, "next": { "type": "calendar" }, "power": { "type": "device" } }""")
        runBlocking { app.graph.store.add(mine) }
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        fun choose(place: Int): ConfigureActivity {
            val manager = AppWidgetManager.getInstance(app)
            shadowOf(manager).addBoundWidget(7, AppWidgetProviderInfo().apply { provider = ComponentName(app, TesseraWidgetReceiver::class.java) })
            manager.updateAppWidgetOptions(7, Bundle().apply { putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, place) })
            val activity = on(ActivityScenario.launch<ConfigureActivity>(Intent(app, ConfigureActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 7)))
            waitForText("Night")
            rule.onNode(hasText("Night") and hasClickAction()).performClick()
            return activity
        }
        val activity = choose(AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD)
        waitForText("Show this on the lock screen?")
        rule.onNodeWithText("Anybody who picks up your phone can see your sleep and your calendar there, also while it is locked.").assertIsDisplayed()
        capture("lock-screen-notice")
        rule.onNodeWithText("Choose another").performClick()
        assertFalse(activity.isFinishing)
        rule.onNode(hasText("Night") and hasClickAction()).performClick()
        rule.onNodeWithText("Show it").performClick()
        rule.waitUntil(30_000) { shadowOf(Looper.getMainLooper()).idle(); activity.isFinishing }
        assertEquals("Night", runBlocking { app.graph.store.placed(7)?.name })
    }

    @Test fun `the way to the lock screen is explained in a few steps`() {
        val activity = on(ActivityScenario.launch(HealthActivity::class.java))
        rule.runOnUiThread { activity.setContent { TesseraTheme { LockScreenSteps() } } }
        rule.onNodeWithText("Show it on the lock screen too").performClick()
        waitForText("On the lock screen")
        capture("lock-screen-steps")
        rule.onNodeWithText("Open settings").performClick()
        assertEquals("android.settings.LOCK_SCREEN_SETTINGS", shadowOf(app).nextStartedActivity.action)
    }
}
