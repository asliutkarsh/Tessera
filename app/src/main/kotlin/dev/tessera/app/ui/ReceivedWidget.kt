package dev.tessera.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.tessera.app.graph
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.sampleData
import dev.tessera.core.share.Community
import dev.tessera.core.share.SharedWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A widget from somebody else, as in a link. [id] is set for one of the community, and [by] is who made it. */
data class Shared(val packed: String, val id: String? = null, val by: String? = null)

/** What is below a widget from somebody else as long as it is not saved. Nothing is read from the network until then. */
@Composable
fun ReceivedWidget(model: MakerModel, shared: Shared, json: String, motion: Motion, asker: AccessAsker) {
    val graph = LocalContext.current.graph
    val widget = remember(json) { SharedWidget.open(json) as? SharedWidget }
    val isComplete by produceState(true, motion) {
        value = withContext(Dispatchers.Default) {
            val data = motion.sources.mapNotNull { (name, source) -> source.sampleData?.let { name to it } }.toMap()
            MotionPainter(motion, graph.stages.stage(motion.width, motion.height, data)).paint().problems.isEmpty()
        }
    }
    Button(
        onClick = { asker.ask(motion.sources.values, explain = true) { model.addToHome() } },
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = CircleShape,
    ) { Text("Add to home screen") }
    OutlinedButton(onClick = model::keep, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = CircleShape) { Text("Keep it") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val origin = if (shared.id == null) "This widget comes from somebody else" else if (shared.by == null) "This widget comes from the community" else "${shared.by} made this widget and published it"
        Text("$origin. It is not saved yet, and what it shows is an example.")
        Text(widget?.reads?.let { "Once you keep it, it reads $it." } ?: "It reads nothing from the internet.")
        widget?.pages?.takeIf { it.isNotEmpty() }?.let { Text("A tap on it can open ${words(it)}.") }
        if (!isComplete) Text("Some of it may be missing. It may need a newer version of Tessera.")
        if (shared.id != null) LinkButton("Report this widget", Community.report(shared.id))
    }
}
