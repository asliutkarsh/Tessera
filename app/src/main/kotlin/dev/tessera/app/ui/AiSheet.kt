package dev.tessera.app.ui

import android.content.ClipData
import android.content.Context
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/** Which AI draws: one that is connected, or any other app by copying the request there and the answer back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSheet(model: AiUser, onConnect: () -> Unit) {
    ModalBottomSheet(onDismissRequest = { model.chooseAi(false) }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        AiChoices(model, onConnect)
    }
}

@Composable
internal fun AiChoices(model: AiUser, onConnect: () -> Unit) {
    val ai by model.ai.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Which AI should draw?", style = MaterialTheme.typography.titleLarge)
        model.notice?.let { NoticeText(it) }
        val accounts = ai?.accounts.orEmpty()
        accounts.forEach { account ->
            val isSelected = account.provider == ai?.selected
            Row(
                Modifier.fillMaxWidth().selectable(isSelected, role = Role.RadioButton) { model.use(account.provider); model.chooseAi(false) }.heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RadioButton(selected = isSelected, onClick = null)
                Column {
                    Text(account.provider.title, style = MaterialTheme.typography.bodyLarge)
                    Hint(account.model)
                }
            }
        }
        PageRow(if (accounts.isEmpty()) "Connect an AI" else "Connect another AI", "ChatGPT, Claude, Gemini, OpenCode or Azure", onClick = onConnect)
        HorizontalDivider()
        AnyApp(model)
    }
}

@Composable
private fun AnyApp(model: AiUser) {
    val context = LocalContext.current
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val scope = rememberCoroutineScope()
    var isCopied by rememberSaveable { mutableStateOf(false) }
    Text("Or use any AI app", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
    Hint(
        if (!model.hasRequest) "Describe what you want first. Then you can copy the request for any AI app here."
        else "Free, without a key. Copy the request, send it in the app of your choice${if (model.hasPicture) " together with your picture" else ""}, copy its whole answer, and come back.",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
                scope.launch {
                    clipboard.setPrimaryClip(ClipData.newPlainText("Widget request", model.prompt()))
                    isCopied = true
                    model.notice = null
                }
            },
            enabled = model.hasRequest,
        ) { Text(if (isCopied) "1. Copied" else "1. Copy request") }
        OutlinedButton(
            onClick = { model.paste(clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()) },
            enabled = isCopied,
        ) { Text("2. Paste answer") }
    }
}
