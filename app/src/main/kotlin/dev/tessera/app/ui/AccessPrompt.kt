package dev.tessera.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.tessera.app.data.Access
import dev.tessera.app.data.HealthAccess
import dev.tessera.app.data.isAboutHealth
import dev.tessera.app.data.isAllowed
import dev.tessera.core.HealthSource
import dev.tessera.core.Source
import kotlinx.coroutines.launch

/**
 * Asks Android and Health Connect for the permissions a widget needs. Whatever the answer is, the app carries on.
 * [onAllowed] runs when something that was asked for has been given.
 */
class AccessAsker(private val context: Context, private val onAllowed: () -> Unit) : ViewModel() {
    /**
     * [explain] is set when nothing on the screen has said yet what the permissions are for, and [insist] when
     * the user pressed a button that exists only to ask.
     */
    class Request(val permissions: List<String>, val explain: Boolean, val insist: Boolean, val then: () -> Unit) {
        /** Health Connect has a dialog of its own, which comes after the one of Android. */
        val health = permissions.filter(::isAboutHealth)
        val phone = permissions - health.toSet()

        /** Android's own dialog outlives a rotation, so it must not be opened again after one. */
        var isOpen by mutableStateOf(false)
        var needsHealthApp by mutableStateOf(false)
        var wasRefusedOnce = false
        var openedAt = 0L
    }

    var request by mutableStateOf<Request?>(null)
        private set

    /** Changes whenever a permission may have been given or taken away. */
    var version by mutableIntStateOf(0)
        private set

    private var asked = emptySet<String>()

    fun missing(sources: Collection<Source>): List<String> = Access.missing(context, sources)

    /** Runs [then] after the answer, or right away when there is nothing left to ask for this widget. */
    fun ask(sources: Collection<Source>, explain: Boolean, insist: Boolean = false, then: () -> Unit = {}) {
        val missing = missing(sources).filter { insist || it !in asked }
        if (missing.isEmpty()) return then()
        asked = asked + missing
        request = Request(missing, explain, insist, then)
    }

    fun answered() {
        val answered = request
        request = null
        recheck()
        answered?.then?.invoke()
    }

    /** Also for when the app comes back to the screen, because the answer can be given in Android's own settings. */
    fun recheck() {
        version++
        val allowed = asked.filter { context.isAllowed(it) }
        asked = asked - allowed
        if (allowed.isNotEmpty()) onAllowed()
    }

    fun reset() {
        asked = emptySet()
        request = null
    }
}

@Composable
fun AccessPrompt(asker: AccessAsker) {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(asker) {
        asker.recheck()
        val look = scope.launch { if (HealthAccess.look(context)) asker.recheck() }
        onPauseOrDispose { look.cancel() }
    }

    fun mayAsk(permission: String) = activity?.shouldShowRequestPermissionRationale(permission) == true

    // After two refusals the answer is no without anybody being asked, and a button would seem to do nothing.
    fun wasSilent(request: AccessAsker.Request, refused: Collection<String>) = refused.isNotEmpty() && !request.wasRefusedOnce && refused.any { !mayAsk(it) }

    val healthLauncher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { given ->
        HealthAccess.add(given)
        val request = asker.request
        if (request?.insist == true) {
            val refused = request.health - given
            // Before Android 14 there is only the time to go by: nobody reads and answers that fast.
            val silent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) wasSilent(request, refused)
            else refused.isNotEmpty() && SystemClock.elapsedRealtime() - request.openedAt < READING_MILLIS
            if (silent) HealthAccess.openSettings(context)
        }
        asker.answered()
    }
    fun askHealth(request: AccessAsker.Request) {
        if (HealthAccess.needsApp(context)) {
            request.needsHealthApp = true
            return
        }
        request.wasRefusedOnce = request.health.any(::mayAsk)
        request.openedAt = SystemClock.elapsedRealtime()
        healthLauncher.launch(request.health.toSet())
    }
    val launcher = rememberLauncherForActivityResult(RequestMultiplePermissions()) { answers ->
        val request = asker.request
        if (request != null && request.health.isNotEmpty()) return@rememberLauncherForActivityResult askHealth(request)
        if (request?.insist == true && wasSilent(request, answers.filterValues { !it }.keys)) {
            activity?.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)),
            )
        }
        asker.answered()
    }

    val request = asker.request ?: return
    if (request.needsHealthApp) return HealthApp(asker::answered)
    val open = {
        request.isOpen = true
        if (request.phone.isEmpty()) askHealth(request)
        else {
            request.wasRefusedOnce = request.phone.any(::mayAsk)
            launcher.launch(request.phone.toTypedArray())
        }
    }
    if (request.isOpen) return
    if (!request.explain || request.phone.isEmpty() && HealthAccess.needsApp(context)) return LaunchedEffect(request) { open() }
    AlertDialog(
        onDismissRequest = asker::answered,
        title = { Text("Allow what this widget needs?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                request.permissions.map(::reason).distinct().forEach { Text(it) }
                if (request.health.isNotEmpty()) {
                    if (!HealthAccess.canReadAlways(context)) Text(ONLY_WHILE_OPEN)
                    Text("All of it stays on your phone.")
                }
                Text("The widget also works without, but that part of it stays empty.")
            }
        },
        confirmButton = { TextButton(onClick = open) { Text("Continue") } },
        dismissButton = { TextButton(onClick = asker::answered) { Text("Not now") } },
    )
}

/** Before Android 14. */
@Composable
private fun HealthApp(onDone: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Get Health Connect first") },
        text = { Text("Sleep, pulse and sport come from Health Connect, a free app by Google. Install or update it, and then come back here.") },
        confirmButton = {
            TextButton(
                onClick = {
                    context.openPage("https://play.google.com/store/apps/details?id=${HealthAccess.APP}")
                    onDone()
                },
            ) { Text("Open its page") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Not now") } },
    )
}

/** What a widget with these [sources] does not show yet and why, with a button to change that. */
@Composable
fun AccessHint(sources: Collection<Source>, missing: List<String>, onAllow: () -> Unit) {
    val context = LocalContext.current
    if (missing.isNotEmpty()) {
        Hint(
            when {
                missing.any(Access::isEssential) -> "The numbers are examples until you allow Tessera to read yours."
                missing.any { isAboutHealth(it) && it != HealthAccess.ALWAYS } -> "Some of it stays empty until you allow Tessera to read that too."
                HealthAccess.ALWAYS in missing -> "This widget only changes when you open Tessera. Allow reading in the background to keep it up to date."
                else -> "Tessera can tell you when the timer is over, if you allow notifications."
            },
        )
        OutlinedButton(onClick = onAllow) { Text("Allow") }
    } else if (sources.any { it is HealthSource } && HealthAccess.isPossible(context) && !HealthAccess.canReadAlways(context)) Hint(ONLY_WHILE_OPEN)
}

private const val ONLY_WHILE_OPEN = "This phone lets Tessera read health data only while the app is open. Open it now and then to keep the widget up to date."
private const val READING_MILLIS = 700L

private fun reason(permission: String) = when (permission) {
    Manifest.permission.READ_CALENDAR -> "Calendar, to show your next events"
    Manifest.permission.ACTIVITY_RECOGNITION -> "Physical activity, to count your steps"
    Manifest.permission.POST_NOTIFICATIONS -> "Notifications, to tell you when a timer is over"
    HealthAccess.SLEEP -> "Sleep, to show how you slept"
    HealthAccess.PULSE, HealthAccess.RESTING -> "Heart rate, to show your pulse"
    HealthAccess.SPORT, HealthAccess.DISTANCE, HealthAccess.CALORIES -> "Exercise, distance and calories, to show your sport"
    HealthAccess.ALWAYS -> "Reading in the background, to keep the widget up to date"
    else -> permission.substringAfterLast('.').lowercase().replace('_', ' ')
}
