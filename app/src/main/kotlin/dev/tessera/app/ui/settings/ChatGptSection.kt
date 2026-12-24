package dev.tessera.app.ui.settings

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.data.AiAccount
import dev.tessera.app.ui.CHATGPT_USAGE
import dev.tessera.app.ui.Hint
import dev.tessera.app.ui.LinkButton
import dev.tessera.app.ui.Notice
import dev.tessera.app.ui.NoticeText

@Composable
internal fun ChatGptSection(
    model: ProviderViewModel,
    account: AiAccount?,
    login: ChatGptLogin = ChatGptLogin.of(LocalContext.current.applicationContext as Application),
) {
    val state by login.state.collectAsStateWithLifecycle()
    val needsWelcome by login.needsWelcome.collectAsStateWithLifecycle()

    if (account == null) SignedOut(state, login) else SignedIn(model, account, state, login)

    (state as? ChatGptLogin.State.Idle)?.run { message?.let { NoticeText(Notice(it, isError = isError)) } }
    if (account != null && needsWelcome) WelcomeDialog(login::welcomed)
}

@Composable
private fun SignedOut(state: ChatGptLogin.State, login: ChatGptLogin) {
    Text("Use your ChatGPT plan", style = MaterialTheme.typography.titleMedium)
    Hint("Tessera can write widgets with the usage included in your ChatGPT plan or credits. It gets no access to your conversations.")
    if (state !is ChatGptLogin.State.Idle) return Busy(state, login)
    val lastEmail = login.lastEmail
    if (lastEmail != null) Hint("You were signed in as $lastEmail.")
    Button(onClick = { login.start() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Continue with ChatGPT") }
    if (lastEmail != null) TextButton(onClick = { login.start(asSomeoneElse = true) }) { Text("Use a different account") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SignedIn(model: ProviderViewModel, account: AiAccount, state: ChatGptLogin.State, login: ChatGptLogin) {
    Text(account.label?.let { "Signed in as $it" } ?: "Signed in to ChatGPT")
    LinkButton("Manage usage", CHATGPT_USAGE)
    ModelField(model, canAsk = true)
    Actions(model, canAsk = true, account)
    if (state !is ChatGptLogin.State.Idle) return Busy(state, login)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = login::signOut) { Text("Sign out") }
        TextButton(onClick = { login.start() }) { Text("Sign in again") }
        // Signing in again only works for the same person, and the message about that names this button.
        if (state.isError) TextButton(onClick = { login.start(asSomeoneElse = true) }) { Text("Use a different account") }
    }
}

@Composable
private fun Busy(state: ChatGptLogin.State, login: ChatGptLogin) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        Text(
            if (state is ChatGptLogin.State.Waiting) "Sign in with your browser, then come back here." else "Signing out",
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    if (state is ChatGptLogin.State.Waiting) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = login::openAgain, enabled = state.url != null) { Text("Open the browser again") }
            TextButton(onClick = login::cancel) { Text("Cancel") }
        }
    }
}

@Composable
internal fun WelcomeDialog(onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("You're using your ChatGPT plan") },
        text = { Text("When you describe a widget, Tessera uses your ChatGPT plan to write it. You can see and limit this in ChatGPT's settings.") },
        confirmButton = { TextButton(onClick = onDone) { Text("Got it") } },
        dismissButton = { LinkButton("Manage usage", CHATGPT_USAGE) },
    )
}
