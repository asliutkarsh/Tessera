package dev.tessera.app.ui

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.tessera.app.ui.settings.KeysScreen
import dev.tessera.app.ui.settings.LicencesScreen
import dev.tessera.app.ui.settings.ProviderScreen
import dev.tessera.app.ui.settings.SettingsScreen
import dev.tessera.app.ui.share.rememberQrScanner
import dev.tessera.core.ai.AiProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** In order of depth. A [secure] screen takes keys, so it stays out of screenshots and the list of recent apps. */
private enum class Screen(val secure: Boolean = false) {
    HOME, COMMUNITY, EDITOR, SETTINGS, PROVIDER(secure = true), KEYS(secure = true), LICENCES
}

/**
 * The editor is open whenever there is a draft, so only what lies below and above it is kept here.
 * Settings go above, which lets the user add a key and come back to unsaved work.
 */
@Composable
fun Screens(model: AppViewModel) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { model.messages.collect { snackbar.showSnackbar(it) } }

    val draft = model.draft
    var inCommunity by rememberSaveable { mutableStateOf(false) }
    var above by rememberSaveable { mutableStateOf(listOf<Screen>()) }
    var provider by rememberSaveable { mutableStateOf(AiProvider.OPENCODE_GO) }
    val stack = listOfNotNull(
        Screen.HOME,
        Screen.COMMUNITY.takeIf { inCommunity },
        Screen.EDITOR.takeIf { draft != null },
    ) + above
    val screen = stack.last()
    val onBack = { if (above.isEmpty()) inCommunity = false else above = above.dropLast(1) }
    val open = { next: Screen -> if (next != screen) above = above + next }

    var importNote by remember { mutableStateOf<String?>(null) }
    val openImport = { text: String, note: String? ->
        importNote = note
        model.importText = text
    }
    val scan = rememberQrScanner(
        onResult = { text ->
            val found = textToImport(text)
            openImport(found.orEmpty(), if (found == null) "There is no widget in that code." else null)
        },
        onRefused = { openImport("", "Scanning needs the camera. You can allow it in Android's settings, or paste the link here.") },
    )

    val activity = LocalActivity.current
    val takesKey = screen.secure || screen == Screen.EDITOR && model.data.page is DataPage.Key
    DisposableEffect(takesKey) {
        if (takesKey) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    val kept = rememberSaveableStateHolder()
    LaunchedEffect(stack) { (Screen.entries - stack.toSet()).forEach { kept.removeState(it.name) } }

    val state = remember { SeekableTransitionState(screen) }
    LaunchedEffect(screen) { state.animateTo(screen) }
    val scope = rememberCoroutineScope()

    rememberTransition(state, "screens").AnimatedContent(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        transitionSpec = {
            // The deeper screen moves on top of the other one, which stays put. A back gesture so uncovers what is below.
            val change =
                if (targetState > initialState) fadeIn(tween(200)) + scaleIn(tween(200), 0.96f) togetherWith ExitTransition.KeepUntilTransitionsFinished
                else EnterTransition.None togetherWith fadeOut(tween(100, delayMillis = 150)) + scaleOut(tween(250), 0.85f)
            change.apply { targetContentZIndex = targetState.ordinal.toFloat() }
        },
    ) { shown ->
        kept.SaveableStateProvider(shown.name) {
            when (shown) {
                Screen.HOME -> HomeScreen(
                    model, snackbar,
                    onImport = { openImport("", null) },
                    onScan = scan,
                    onCommunity = { inCommunity = true },
                    onSettings = { open(Screen.SETTINGS) },
                )
                Screen.COMMUNITY -> CommunityScreen(
                    onBack = onBack,
                    onPick = model::open,
                    onSettings = { open(Screen.SETTINGS) },
                )
                Screen.EDITOR -> if (draft != null) EditorScreen(model, draft, snackbar, onOpenSettings = { open(Screen.SETTINGS) })
                Screen.SETTINGS -> SettingsScreen(
                    snackbar,
                    onBack = onBack,
                    onProvider = { provider = it; open(Screen.PROVIDER) },
                    onKeys = { open(Screen.KEYS) },
                    onLicences = { open(Screen.LICENCES) },
                )
                Screen.PROVIDER -> ProviderScreen(provider, onBack)
                Screen.KEYS -> KeysScreen(onBack)
                Screen.LICENCES -> LicencesScreen(onBack)
            }
        }
        // The editor asks before it closes, so it handles Back itself. This has to come after it to win while both are shown.
        if (shown == screen && shown != Screen.EDITOR && shown != Screen.HOME) {
            PredictiveBackHandler { gesture ->
                try {
                    gesture.collect { state.seekTo(it.progress, stack[stack.lastIndex - 1]) }
                    onBack()
                } catch (e: CancellationException) {
                    scope.launch { state.animateTo(screen) }
                    throw e
                }
            }
        }
    }

    model.importText?.let { text ->
        ImportDialog(
            text = text,
            note = importNote ?: "This takes the place of your unsaved changes.".takeIf { draft != null && draft.json != draft.original },
            onChange = { model.importText = it },
            onScan = scan,
            onImport = {
                above = emptyList()
                model.import(it)
            },
        )
    }
}
