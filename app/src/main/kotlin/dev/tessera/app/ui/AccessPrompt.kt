package dev.tessera.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.tessera.app.data.Access
import dev.tessera.app.data.isAllowed
import dev.tessera.core.Source

/**
 * Asks Android for the permissions a widget needs. Whatever the answer is, the app carries on. [onAllowed] runs when
 * something that was asked for has been given.
 */
class AccessAsker(private val context: Context, private val onAllowed: () -> Unit) {
    /**
     * [explain] is set when nothing on the screen has said yet what the permissions are for, and [insist] when
     * the user pressed a button that exists only to ask.
     */
    class Request(val permissions: List<String>, val explain: Boolean, val insist: Boolean, val then: () -> Unit) {
        /** Android's own dialog outlives a rotation, so it must not be opened again after one. */
        var isOpen by mutableStateOf(false)
        var wasRefusedOnce = false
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
    LifecycleResumeEffect(asker) {
        asker.recheck()
        onPauseOrDispose {}
    }

    fun mayAsk(permission: String) = activity?.shouldShowRequestPermissionRationale(permission) == true
    val launcher = rememberLauncherForActivityResult(RequestMultiplePermissions()) { answers ->
        val request = asker.request
        // After two refusals Android says no without asking, and a button would seem to do nothing.
        val refusedSilently = request?.wasRefusedOnce == false && answers.any { (permission, allowed) -> !allowed && !mayAsk(permission) }
        if (request?.insist == true && refusedSilently) {
            activity?.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)),
            )
        }
        asker.answered()
    }

    val request = asker.request ?: return
    val open = {
        request.isOpen = true
        request.wasRefusedOnce = request.permissions.any(::mayAsk)
        launcher.launch(request.permissions.toTypedArray())
    }
    if (request.isOpen) return
    if (!request.explain) return LaunchedEffect(request) { open() }
    AlertDialog(
        onDismissRequest = asker::answered,
        title = { Text("Allow what this widget needs?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                request.permissions.forEach { Text(reason(it)) }
                Text("The widget also works without, but that part of it stays empty.")
            }
        },
        confirmButton = { TextButton(onClick = open) { Text("Continue") } },
        dismissButton = { TextButton(onClick = asker::answered) { Text("Not now") } },
    )
}

private fun reason(permission: String) = when (permission) {
    Manifest.permission.READ_CALENDAR -> "Calendar, to show your next events"
    Manifest.permission.ACTIVITY_RECOGNITION -> "Physical activity, to count your steps"
    Manifest.permission.POST_NOTIFICATIONS -> "Notifications, to tell you when a timer is over"
    else -> permission.substringAfterLast('.').lowercase().replace('_', ' ')
}
