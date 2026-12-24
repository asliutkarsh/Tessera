package dev.tessera.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tessera.app.R
import dev.tessera.app.data.WidgetState
import dev.tessera.app.ui.ai.AiSheet
import dev.tessera.app.ui.share.QrDialog
import dev.tessera.app.widget.requestPin
import dev.tessera.core.ImportLink
import dev.tessera.core.ParseResult
import dev.tessera.core.PhotoCard
import dev.tessera.core.Sharing
import dev.tessera.core.WidgetTemplate
import dev.tessera.core.hosts

private enum class PreviewSize(val label: String, val width: Dp, val height: Dp) {
    SMALL("Small", 160.dp, 160.dp),
    WIDE("Wide", 340.dp, 160.dp),
    LARGE("Large", 340.dp, 260.dp),
}

private enum class EditorTab(val title: String) { JSON("JSON"), DATA("Data"), STYLE("Style") }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(model: AppViewModel, draft: Draft, snackbar: SnackbarHostState, onOpenSettings: () -> Unit = {}) {
    val context = LocalContext.current
    val parsed by model.parsed.collectAsStateWithLifecycle()
    val preview by model.preview.collectAsStateWithLifecycle()
    val valid = parsed as? ParseResult.Valid
    var tab by rememberSaveable { mutableStateOf(EditorTab.JSON) }
    var size by rememberSaveable { mutableStateOf(PreviewSize.WIDE) }
    var confirmClose by remember { mutableStateOf(false) }
    var asksAi by rememberSaveable { mutableStateOf(false) }
    var qrLink by remember { mutableStateOf<String?>(null) }
    val typing = WindowInsets.isImeVisible
    val page = if (tab == EditorTab.DATA && valid != null) model.data.page else DataPage.Sources

    val pickPhoto = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> uri?.let(model::pickPhoto) }
    val close = {
        when {
            page != DataPage.Sources -> model.data.back()
            draft.changed && draft.json != draft.original -> confirmClose = true
            else -> model.close()
        }
    }
    val save = { then: suspend (String) -> Unit ->
        model.validTemplate()?.let { template -> model.access.ask(template, explain = true) { model.save(then) } }
        Unit
    }
    BackHandler(onBack = close)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val title = page.title ?: valid?.template?.name ?: preview?.widget?.name ?: "Editor"
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = close) { Icon(painterResource(R.drawable.ic_previous), contentDescription = "Back") }
                },
                actions = {
                    if (model.canUndo && page.showsPreview) {
                        IconButton(onClick = model::undo) { Icon(painterResource(R.drawable.ic_undo), contentDescription = "Undo") }
                    }
                    if (page is DataPage.Opened) TextButton(onClick = { model.data.remove(page.name) }) { Text("Remove") }
                    if (page == DataPage.Sources) {
                        TextButton(
                            onClick = { save { model.message("Saved") } },
                            enabled = valid != null && draft.changed,
                        ) { Text("Save") }
                        MoreMenu(
                            canShare = valid != null,
                            onAskAi = { asksAi = true },
                            onShare = { model.export()?.let { shareJson(context, it); model.reportRemoved(it) } },
                            onCopyLink = { model.export()?.let { copyLink(context, it); model.message("Link copied"); model.reportRemoved(it) } },
                            onShowQr = { model.export()?.let { qrLink = ImportLink.create(it.json); model.reportRemoved(it) } },
                            onDelete = if (draft.savedId != null) model::delete else null,
                        )
                    }
                },
            )
        },
        bottomBar = {
            if (!typing && page == DataPage.Sources) {
                Button(
                    onClick = {
                        save { id ->
                            val views = preview?.let { previewViews(context, it, DpSize(340.dp, 160.dp)) }
                            if (!requestPin(context, id, views)) {
                                model.message("Saved. Your launcher needs you to add it: long-press the home screen, then Widgets")
                            }
                        }
                    },
                    enabled = valid != null,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).height(52.dp),
                ) { Text("Add to home screen") }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().padding(horizontal = 16.dp),
        ) {
            val space = maxHeight
            Column {
                if (page.showsPreview && !(typing && space < ROOM_TO_TYPE)) {
                    PreviewArea(preview, size, shrink = space < ROOM_FOR_EVERYTHING, stale = valid == null, onTurn = model::turnPage)
                }
                if (page != DataPage.Sources) {
                    if (valid != null) DataPageContent(model, page, valid.template, preview)
                    return@Column
                }
                if (!typing && space >= ROOM_FOR_EVERYTHING) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PreviewSize.entries.forEach { option ->
                            FilterChip(selected = option == size, onClick = { size = option }, label = { Text(option.label) })
                        }
                    }
                }
                StatusLine(
                    parsed, preview, model,
                    onAddKey = { key ->
                        tab = EditorTab.DATA
                        model.data.reset()
                        model.data.open(DataPage.Key(key.source, key.host, key.secret))
                    },
                )
                if (!typing) {
                    PrimaryTabRow(selectedTabIndex = tab.ordinal, containerColor = Color.Transparent) {
                        EditorTab.entries.forEach { entry ->
                            Tab(selected = tab == entry, onClick = { tab = entry }, text = { Text(entry.title) })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        tab == EditorTab.JSON -> JsonEditor(
                            json = draft.json,
                            onChange = { model.edit(it) },
                            errorLine = (parsed as? ParseResult.Invalid)?.errors?.first()?.line,
                            modifier = Modifier.fillMaxSize(),
                        )
                        valid == null -> Text("Fix the JSON first, then come back here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        tab == EditorTab.DATA -> DataPanel(model, valid.template, preview)
                        else -> {
                            val hasPhoto = valid.template.cards.any { it is PhotoCard }
                            StylePanel(
                                theme = valid.template.theme,
                                onChange = model::setTheme,
                                onPickPhoto = if (hasPhoto) ({ pickPhoto.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }) else null,
                            )
                        }
                    }
                }
            }
        }
    }

    AccessPrompt(model.access)
    RemoveDialog(model.data)
    if (asksAi) {
        AiSheet(
            current = draft.json,
            onResult = { asksAi = false; model.edit(it, ChangeKind.OTHER) },
            onOpenSettings = onOpenSettings,
            onDismiss = { asksAi = false },
        )
    }
    qrLink?.let { QrDialog(it, onDismiss = { qrLink = null }) }
    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text("Discard your changes?") },
            confirmButton = { TextButton(onClick = { confirmClose = false; model.close() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("Keep editing") } },
        )
    }
}

/** Below this the preview is drawn smaller and only in one size, which leaves more of a small phone to the tabs. */
private val ROOM_FOR_EVERYTHING = 520.dp

/** Below this there is no space for the preview while the keyboard is open. */
private val ROOM_TO_TYPE = 400.dp

private val DataPage.showsPreview: Boolean get() = this == DataPage.Sources || this is DataPage.Opened

private val DataPage.title: String?
    get() = when (this) {
        DataPage.Sources -> null
        DataPage.Kinds -> "Add data"
        is DataPage.Form -> kind.title
        is DataPage.Opened -> name
        is DataPage.Key -> "Add a key"
        is DataPage.NewAlert -> "New alert"
    }

@Composable
private fun DataPageContent(model: AppViewModel, page: DataPage, template: WidgetTemplate, state: WidgetState?) = when (page) {
    DataPage.Sources -> Unit
    DataPage.Kinds -> KindList(onPick = { model.data.open(DataPage.Form(it)) })
    is DataPage.Form -> SourceForm(model, page)
    is DataPage.Opened -> SourcePage(model, page, template, state)
    is DataPage.Key -> KeyPage(model, page)
    is DataPage.NewAlert -> AlertForm(model, page)
}

@Composable
private fun PreviewArea(state: WidgetState?, size: PreviewSize, shrink: Boolean, stale: Boolean, onTurn: () -> Unit) {
    val scale = if (shrink) 0.7f else 1f
    val chosen = if (shrink) PreviewSize.WIDE else size
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(chosen.height * scale + 24.dp).alpha(if (stale) 0.45f else 1f),
        contentAlignment = Alignment.Center,
    ) {
        val shown = DpSize(chosen.width.coerceAtMost(maxWidth), chosen.height)
        if (state != null) {
            WidgetPreview(state, shown, Modifier.requiredSize(shown).scale(scale))
            if (state.widget.cards.size > 1) {
                Box(
                    Modifier.matchParentSize().clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = "Show the next card",
                        onClick = onTurn,
                    ),
                )
            }
        }
    }
}

/** One line that says what is wrong, or where the numbers in the preview come from. */
@Composable
private fun StatusLine(parsed: ParseResult?, state: WidgetState?, model: AppViewModel, onAddKey: (MissingKey) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val template = (parsed as? ParseResult.Valid)?.template
    val hosts = template?.hosts.orEmpty()
    val keys by model.data.keys.collectAsStateWithLifecycle()
    val missingKey = remember(template, keys) {
        if (template == null) null else keys?.let { model.data.missingKeys(template, it).firstOrNull() }
    }
    val (text, color) = when (parsed) {
        null -> "" to scheme.onSurfaceVariant
        is ParseResult.Invalid -> parsed.errors.first().toString() to scheme.error
        is ParseResult.Valid -> {
            val failure = state?.errors?.entries?.firstOrNull()
            when {
                missingKey != null -> "Needs your key for ${missingKey.host}" to scheme.error
                parsed.warnings.isNotEmpty() -> parsed.warnings.first().toString() to scheme.error
                failure != null -> "${failure.key}: ${inPlainWords(failure.value)}" to scheme.error
                hosts.isEmpty() -> "Works offline" to scheme.onSurfaceVariant
                state != null && state.missing.isNotEmpty() -> "Sample data. Connects to ${hosts.joinToString()}" to scheme.onSurfaceVariant
                else -> "Connects to ${hosts.joinToString()}" to scheme.onSurfaceVariant
            }
        }
    }
    val isFetching = model.isFetching || model.data.isWorking
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            color = color,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (missingKey != null) {
            TextButton(onClick = { onAddKey(missingKey) }) { Text("Add key") }
        } else if (hosts.isNotEmpty()) {
            TextButton(onClick = model::fetch, enabled = !isFetching) {
                if (isFetching) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Fetch")
            }
        }
    }
}

@Composable
private fun MoreMenu(
    canShare: Boolean,
    onAskAi: () -> Unit,
    onShare: () -> Unit,
    onCopyLink: () -> Unit,
    onShowQr: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Change with AI") }, onClick = { open = false; onAskAi() })
            DropdownMenuItem(text = { Text("Share JSON") }, enabled = canShare, onClick = { open = false; onShare() })
            DropdownMenuItem(text = { Text("Copy import link") }, enabled = canShare, onClick = { open = false; onCopyLink() })
            DropdownMenuItem(text = { Text("Show QR code") }, enabled = canShare, onClick = { open = false; onShowQr() })
            if (onDelete != null) {
                DropdownMenuItem(
                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                    onClick = { open = false; onDelete() },
                )
            }
        }
    }
}

private fun AppViewModel.reportRemoved(export: Sharing.Export) {
    if (export.removed.isNotEmpty()) message("Left out: ${export.removed.joinToString()}")
}

private fun shareJson(context: Context, export: Sharing.Export) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, export.json)
    context.startActivity(Intent.createChooser(send, null))
}

private fun copyLink(context: Context, export: Sharing.Export) {
    context.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText("Widget", ImportLink.create(export.json)))
}
