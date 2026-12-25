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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.tessera.app.graph
import dev.tessera.app.ui.settings.LicencesScreen
import dev.tessera.app.ui.settings.ProviderScreen
import dev.tessera.app.ui.settings.SettingsScreen
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.SetWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** In order of depth. A [secure] screen takes keys, so it stays out of screenshots and the list of recent apps. */
private enum class Screen(val secure: Boolean = false) { HOME, SET, COMMUNITY, STUDIO, STACK, SETTINGS, PROVIDER(secure = true), LICENCES }

/** The studio is open whenever a widget is, so only what lies above and below it is kept here. */
@Composable
fun Screens(
    model: MakerModel,
    sets: SetModel = viewModel { app.graph.run { SetModel(app, store, SetWriter(aiClient, writer), aiAccounts, home, createSavedStateHandle()) } },
) {
    var isMakingSet by rememberSaveable { mutableStateOf(false) }
    var above by rememberSaveable { mutableStateOf(listOf<Screen>()) }
    var provider by rememberSaveable { mutableStateOf(AiProvider.CHATGPT) }
    // Below the studio, because that is where its widgets open.
    var isInCommunity by rememberSaveable { mutableStateOf(false) }
    val stack = listOfNotNull(Screen.HOME, Screen.SET.takeIf { isMakingSet }, Screen.COMMUNITY.takeIf { isInCommunity }, Screen.STUDIO.takeIf { model.subject != null }) + above
    val screen = stack.last()
    val onBack = {
        when {
            above.isNotEmpty() -> above = above.dropLast(1)
            model.subject != null -> model.open(null)
            isInCommunity -> isInCommunity = false
            else -> isMakingSet = false
        }
    }
    val open = { next: Screen -> if (next != screen) above = above + next }

    if (model.hasArrived) LaunchedEffect(Unit) {
        above = emptyList()
        isMakingSet = false
        isInCommunity = false
        model.hasArrived = false
    }

    val context = LocalContext.current
    // It stays when the phone is turned, because what was asked goes on then, and so does what comes after the answer.
    val asker = viewModel { AccessAsker(app) { model.refresh(force = false); sets.refresh() } }
    AccessPrompt(asker)

    val activity = LocalActivity.current
    DisposableEffect(screen.secure) {
        if (screen.secure) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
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
                    model, sets, onSet = { isMakingSet = true }, onStack = { open(Screen.STACK) }, onSettings = { open(Screen.SETTINGS) }, onCommunity = { isInCommunity = true },
                )
                Screen.SET -> SetScreen(sets, asker, onOpen = { model.open(Subject(id = it)) }, onBack)
                Screen.COMMUNITY -> CommunityScreen(onBack, onOpen = { model.open(Subject(shared = it)) })
                Screen.STUDIO -> StudioScreen(model, asker, onBack)
                Screen.STACK -> StackScreen(model, onBack, onStack = { above = emptyList(); model.stack(it) })
                Screen.SETTINGS -> SettingsScreen(
                    onBack = onBack,
                    onProvider = { provider = it; open(Screen.PROVIDER) },
                    onLicences = { open(Screen.LICENCES) },
                    onWidget = model::receive,
                )
                Screen.PROVIDER -> ProviderScreen(provider, onBack)
                Screen.LICENCES -> LicencesScreen(onBack)
            }
        }
        if (shown == screen && shown != Screen.HOME) {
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

    model.refusal?.let { reason ->
        AlertDialog(
            onDismissRequest = { model.refusal = null },
            title = { Text("This widget cannot be opened") },
            text = { Text(reason) },
            confirmButton = { TextButton(onClick = { model.refusal = null }) { Text("Close") } },
        )
    }

    // It stays open behind the settings, so that the user comes back to it with the new account.
    val user = if (screen == Screen.SET) sets.takeIf { it.isChoosingAi } else model.takeIf { it.isChoosingAi && above.isEmpty() }
    user?.let { AiSheet(it, onConnect = { open(Screen.SETTINGS) }) }
}
