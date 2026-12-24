package dev.tessera.app.ui

import android.content.Context
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import dev.tessera.app.data.WidgetState
import dev.tessera.app.widget.WidgetContent

/** The same RemoteViews the launcher would get, minus the tap actions. */
@OptIn(ExperimentalGlanceRemoteViewsApi::class)
suspend fun previewViews(context: Context, state: WidgetState, size: DpSize): RemoteViews =
    GlanceRemoteViews().compose(context, size) { WidgetContent(state, interactive = false) }.remoteViews

@Composable
fun WidgetPreview(state: WidgetState, size: DpSize, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val views by produceState<RemoteViews?>(null, state, size, LocalConfiguration.current) {
        value = previewViews(context, state, size)
    }
    AndroidView(
        factory = { FrameLayout(it) },
        update = { frame ->
            val current = views
            if (frame.tag !== current) {
                frame.tag = current
                frame.removeAllViews()
                current?.let { frame.addView(it.apply(frame.context, frame)) }
            }
        },
        modifier = modifier.size(size),
    )
}
