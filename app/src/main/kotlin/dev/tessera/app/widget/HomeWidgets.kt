package dev.tessera.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.core.os.BundleCompat
import dev.tessera.app.R
import dev.tessera.app.data.Contents
import dev.tessera.app.data.SavedWidget
import dev.tessera.app.data.WidgetStore
import dev.tessera.app.data.motionOf
import dev.tessera.app.ui.MainActivity
import dev.tessera.core.motion.Drawing
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.motion.Tap
import dev.tessera.core.motion.TapArea
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Draws the widgets on the home screen. Since Android 16 the launcher has a player that runs a drawing by itself, 60 times
 * a second. For older phones it is turned into a [Flipbook].
 */
class HomeWidgets(
    private val context: Context, private val store: WidgetStore, private val stages: Stages, private val standsAlone: Boolean = canPlay && !canNest(context),
) {
    private val manager get() = AppWidgetManager.getInstance(context)

    /** Two drawings of the same widget sent in the wrong order would leave the older one there. */
    private val drawing = Mutex()

    /** How often each place was asked to change, so that work for an older state can be left out. */
    private val asked = ConcurrentHashMap<Int, Int>()

    /** [before] is what counters stood at before a tap, so that they move from there. */
    suspend fun update(appWidgetId: Int, before: Map<String, Double> = emptyMap(), entering: Boolean = false) = withContext(Dispatchers.Default) {
        val turn = asked.merge(appWidgetId, 1, Int::plus)
        drawing.withLock {
            val saved = store.placed(appWidgetId) ?: return@withLock manager.updateAppWidget(appWidgetId, empty(appWidgetId))
            // A flipbook takes a moment to draw, and a tap should be seen at once.
            if (!canPlay && before.isNotEmpty()) manager.updateAppWidget(appWidgetId, views(saved, appWidgetId, isStill = true))
            if (canPlay || asked[appWidgetId] == turn) manager.updateAppWidget(appWidgetId, views(saved, appWidgetId, before, entering))
        }
    }

    /** Whose taps they are, and what is [chosen] for a tap on the whole of it. */
    private class Owner(val widgetId: String, val chosen: PendingIntent?)

    internal suspend fun views(
        saved: SavedWidget, appWidgetId: Int, before: Map<String, Double> = emptyMap(), entering: Boolean = false, isStill: Boolean = false,
    ): RemoteViews {
        val motion = motionOf(saved.json) ?: return empty(appWidgetId)
        val contents = store.contents(saved.id, motion).first()
        val sizes = sizes(manager.getAppWidgetOptions(appWidgetId), motion)
        val owner = Owner(saved.id, chosenTap(store.answer(saved.id, TAPPED))?.let { TapActivity.intent(context, saved.id, it) })
        return if (canPlay) moving(motion, contents, sizes, owner, before, entering) else flipbook(motion, contents, sizes.first(), owner, isStill)
    }

    suspend fun updateAll(widgetId: String? = null, before: Map<String, Double> = emptyMap()) =
        store.places(widgetId).forEach { update(it, before) }

    /** Forgets places that the launcher no longer knows, which it does not always tell. */
    suspend fun forgetRemoved() {
        val known = PROVIDERS.flatMap { manager.getAppWidgetIds(ComponentName(context, it)).asList() }.toSet()
        val gone = store.places().filter { it !in known }
        if (gone.isNotEmpty()) store.removePlaces(gone)
    }

    suspend fun variant(json: String, turn: Int): RemoteViews? = withContext(Dispatchers.Default) {
        val motion = motionOf(json) ?: return@withContext null
        val contents = store.contents(null, motion, samples = true).first()
        val size = SizeF(motion.width, motion.height)
        android.util.Log.w("TESSERA", "variant $turn")
        when (turn) {
            0 -> null
            1 -> flipbook(motion, contents, size, null, isStill = true)
            2 -> if (canPlay) moving(motion, contents, listOf(size), null, emptyMap(), entering = false) else null
            else -> RemoteViews(context.packageName, R.layout.widget_empty)
        }
    }

    /** What the launcher shows while it asks where to put the widget. */
    suspend fun preview(json: String): RemoteViews? = withContext(Dispatchers.Default) {
        val motion = motionOf(json) ?: return@withContext null
        val contents = store.contents(null, motion, samples = true).first()
        val size = SizeF(motion.width, motion.height)
        // The window in which Android 16.0 asks stays empty with a drawing that moves.
        if (canPlay && !isFirst16) moving(motion, contents, listOf(size), null, emptyMap(), entering = false) else flipbook(motion, contents, size, null, isStill = true)
    }

    /**
     * One drawing for each size that the launcher may show the widget in, such as upright and on its side. If its colours
     * follow the phone, there is one for the day and one for the night. All of them go to the launcher in one piece, which
     * must not be too large. If it is, photos become less sharp, and then there are fewer drawings.
     */
    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun moving(motion: Motion, contents: Contents, sizes: List<SizeF>, owner: Owner?, before: Map<String, Double>, entering: Boolean): RemoteViews {
        val plans = listOf(Triple(1f, sizes, true), Triple(0.6f, sizes, true), Triple(0.6f, sizes.take(1), true), Triple(0.4f, sizes.take(1), false))
        plans.forEachIndexed { i, (sharpness, some, bothModes) ->
            var bytes = 0
            fun one(size: SizeF, dark: Boolean) = layer(motion, contents, size, owner, before, entering, dark, sharpness) { bytes += it }
            val views = some.associateWith { size ->
                if (standsAlone) alone(motion, contents, size, owner, before, entering, bothModes, sharpness) { bytes += it }
                else if (!motion.followsDark || !bothModes) one(size, stages.isDark)
                else RemoteViews(context.packageName, R.layout.widget_day_night).apply {
                    removeAllViews(R.id.day)
                    addView(R.id.day, one(size, dark = false))
                    removeAllViews(R.id.night)
                    addView(R.id.night, one(size, dark = true))
                }
            }
            if (bytes <= MAX_BYTES || i == plans.lastIndex) return RemoteViews(views)
        }
        error("The last plan is always taken")
    }

    /**
     * The player sits inside an ordinary layout, because some launchers of Android 16 only accept that as the outermost part.
     * In Android 16.0 it brings down the launcher when a screen reader, or any app that may read the screen, comes across a drawing without a layout.
     */
    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun layer(
        motion: Motion, contents: Contents, size: SizeF, owner: Owner?, before: Map<String, Double>, entering: Boolean,
        dark: Boolean = stages.isDark, sharpness: Float = 1f, count: (bytes: Int) -> Unit = {},
    ): RemoteViews {
        val drawing = MotionPainter(motion, stages.stage(size.width, size.height, contents.data, before, entering, dark = dark, sharpness = sharpness))
            .paint(hasLayout = isFirst16)
        count(drawing.bytes.size)
        return RemoteViews(context.packageName, R.layout.widget_moving).apply {
            removeAllViews(R.id.stage)
            addView(R.id.stage, RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(drawing.bytes)).build()))
            taps(drawing, size, motion, owner)
        }
    }

    /** The same for a phone where nothing may be around or on top of the player. The places to tap are in the drawing, and so is its look by night. */
    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun alone(
        motion: Motion, contents: Contents, size: SizeF, owner: Owner?, before: Map<String, Double>, entering: Boolean,
        bothModes: Boolean, sharpness: Float, count: (bytes: Int) -> Unit,
    ): RemoteViews {
        val density = if (owner != null) context.resources.displayMetrics.density else null
        fun stage(dark: Boolean) = stages.stage(size.width, size.height, contents.data, before, entering, dark = dark, sharpness = sharpness)
        val drawing = (if (motion.followsDark && bothModes) MotionPainter(motion, stage(dark = false)).paint(stage(dark = true), density).takeIf { !it.isCut } else null)
            ?: MotionPainter(motion, stage(stages.isDark)).paint(density = density)
        count(drawing.bytes.size)
        return RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(drawing.bytes)).build()).apply {
            if (owner == null) return@apply
            setOnClickPendingIntent(MotionPainter.ELSEWHERE, owner.chosen ?: MainActivity.open(context, owner.widgetId))
            drawing.taps.forEachIndexed { i, area -> setOnClickPendingIntent(MotionPainter.tapId(i), intent(area, owner)) }
        }
    }

    private fun flipbook(motion: Motion, contents: Contents, size: SizeF, owner: Owner?, isStill: Boolean): RemoteViews {
        val stage = stages.stage(size.width, size.height, contents.data, corner = if (Flipbook.CLIPS_ITSELF) 0f else stages.corner, clocksApart = true)
        val drawing = MotionPainter(motion, stage).paint()
        return Flipbook(context).views(drawing, size, if (isStill) null else motion.loop).apply { taps(drawing, size, motion, owner) }
    }

    /** Places to tap, on top of the picture. A tap anywhere else opens the widget in the app. */
    private fun RemoteViews.taps(drawing: Drawing, size: SizeF, motion: Motion, owner: Owner?) {
        setContentDescription(android.R.id.background, motion.name)
        removeAllViews(R.id.taps)
        if (owner == null) return
        setOnClickPendingIntent(android.R.id.background, owner.chosen ?: MainActivity.open(context, owner.widgetId))
        val density = context.resources.displayMetrics.density
        drawing.taps.forEach { area ->
            val layer = RemoteViews(context.packageName, R.layout.widget_tap)
            fun px(share: Float, length: Float) = (share * length * density).roundToInt()
            layer.setViewPadding(
                R.id.tap_area, px(area.left, size.width), px(area.top, size.height), px(1 - area.right, size.width), px(1 - area.bottom, size.height),
            )
            layer.setOnClickPendingIntent(R.id.tap, intent(area, owner))
            layer.setContentDescription(R.id.tap, area.label)
            addView(R.id.taps, layer)
        }
    }

    private fun intent(area: TapArea, owner: Owner): PendingIntent = if (owner.chosen != null && area.isUpToYou) owner.chosen else intent(area, owner.widgetId)

    private fun intent(area: TapArea, widgetId: String): PendingIntent = when (val tap = area.taps.singleOrNull()) {
        is Tap.Open -> PendingIntent.getActivity(
            context, 0, Intent(Intent.ACTION_VIEW, Uri.parse(tap.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        is Tap.Opens -> TapActivity.intent(context, widgetId, tap)
        else -> TapReceiver.intent(context, widgetId, area.taps)
    }

    private fun empty(appWidgetId: Int) = RemoteViews(context.packageName, R.layout.widget_empty).apply {
        val choose = Intent(context, ConfigureActivity::class.java)
            // PendingIntents that differ only in their extras are the same one, so the id goes in the address too.
            .setData(Uri.fromParts("place", "$appWidgetId", null))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 0, choose, PendingIntent.FLAG_IMMUTABLE))
    }

    /** In dp, upright first. A widget that has just been added may not have a size yet. */
    private fun sizes(options: Bundle, motion: Motion): List<SizeF> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val exact = BundleCompat.getParcelableArrayList(options, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java).orEmpty()
                .filter { it.width >= 1 && it.height >= 1 }.distinct()
            if (exact.isNotEmpty()) return exact.sortedBy { it.width }.take(MAX_SIZES)
        }
        fun option(name: String) = options.getInt(name).toFloat()
        val upright = SizeF(option(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), option(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT))
        return listOf(if (upright.width >= 1 && upright.height >= 1) upright else SizeF(motion.width, motion.height))
    }

    companion object {
        /** The version of the drawing format that is used here. */
        private const val PLAYER_VERSION = 6
        private const val MAX_SIZES = 4

        /** Android takes no more than a megabyte in one piece, and other things need some of it too. */
        private const val MAX_BYTES = 450_000

        /** One for each size that a new widget can have. */
        val PROVIDERS = listOf(SmallWidgetReceiver::class.java, TesseraWidgetReceiver::class.java, LargeWidgetReceiver::class.java)

        /** Whether the player may be a part of a layout. Android 17 refuses that since version 37.2, and the way to find out is to try. */
        @RequiresApi(Build.VERSION_CODES.BAKLAVA)
        private fun canNest(context: Context): Boolean {
            val layout = RemoteViews(context.packageName, R.layout.widget_moving)
            val player = RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(ByteArray(0))).build())
            return try {
                layout.addView(R.id.stage, player)
                true
            } catch (_: IllegalArgumentException) {
                false
            }
        }

        /** Only to be asked about a phone that [canPlay]. */
        private val isFirst16: Boolean
            @RequiresApi(Build.VERSION_CODES.BAKLAVA)
            get() = Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.BAKLAVA_1

        val canPlay: Boolean
            get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && RemoteViews.DrawInstructions.getSupportedVersion() >= PLAYER_VERSION
    }
}
