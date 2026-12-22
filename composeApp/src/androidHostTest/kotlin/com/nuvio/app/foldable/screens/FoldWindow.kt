package com.nuvio.app.foldable.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText as showsText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.foldable.ProvideFoldPosture
import org.robolectric.RuntimeEnvironment
import java.io.File

/**
 * A window shaped like [device] (or [window], when a screen sees the device rotated): launches an activity at its
 * size, publishes its hinge through [ProvideFoldPosture] (the same bridge the app uses), and saves PNGs with the
 * hinge marked.
 *
 * The compose clock is driven by hand so endless animations (shimmer, loaders) cannot stall a capture.
 */
class FoldWindow(
    private val compose: ComposeTestRule,
    private val publisher: WindowLayoutInfoPublisherRule,
    val device: FoldDevice,
    private val window: DeviceWindow = device.window,
) : AutoCloseable {
    private val scenario: ActivityScenario<ComponentActivity>
    private var hinge: Rect? = null
    private var hingeState: State? = null

    init {
        RuntimeEnvironment.setQualifiers(window.qualifiers)
        scenario = ActivityScenario.launch(ComponentActivity::class.java)
        compose.mainClock.autoAdvance = false
    }

    /** Shows [content] with the hinge in [posture]: the device's own by default, or e.g. flat before a fold. */
    fun show(posture: State? = device.posture.state, content: @Composable () -> Unit) {
        scenario.onActivity { it.setContent { ProvideFoldPosture(content) } }
        compose.waitForIdle()
        posture?.let(::fold)
    }

    /** Bends or flattens the hinge mid-test, the way a user folds the device while a screen is open. */
    fun fold(state: State) {
        val orientation = checkNotNull(window.hinge) { "$device has no hinge to fold" }
        scenario.onActivity { activity ->
            val feature = FoldingFeature(activity, state = state, orientation = orientation)
            hinge = feature.bounds
            hingeState = state
            publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        }
        compose.waitForIdle()
    }

    /** Warms up native graphics with one plain frame; a cold JVM can abort on its first complex capture. */
    fun warmUpGraphics() {
        show { Box(Modifier.fillMaxSize()) }
        compose.onRoot().captureToImage()
    }

    /**
     * Advances [millis] of frame time in [FRAME_STEP_MS] steps (a shorter last one), giving background loads
     * (fixture addon, resources) real time too.
     */
    fun advance(millis: Long) {
        var left = millis
        while (left > 0) {
            val step = minOf(left, FRAME_STEP_MS)
            compose.mainClock.advanceTimeBy(step)
            Thread.sleep(REAL_TIME_PER_STEP_MS)
            compose.waitForIdle()
            left -= step
        }
    }

    /** Taps the element a user would find by its accessibility label, such as a nav-bar tab. */
    fun tap(label: String) {
        compose.onNodeWithContentDescription(label).performClick()
        compose.waitForIdle()
    }

    /** Taps the (first) element showing [text], scrolling it into view first, such as a settings row. */
    fun tapText(text: String) {
        scrollTo(text)
        compose.onAllNodesWithText(text)[0].performClick()
        advance(PAGE_SETTLE_MS)
    }

    /** Scrolls the element showing [text] into view, if it sits in a scrolling list. */
    fun scrollTo(text: String) = scrollTo(showsText(text))

    /** Scrolls the (first) element matching [matcher] into view, if it sits in a scrolling list. */
    fun scrollTo(matcher: SemanticsMatcher) {
        if (compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty()) {
            // Not composed yet: a lazy list composes it on the way.
            compose.mainClock.autoAdvance = true
            try {
                compose.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(matcher)
            } finally {
                compose.mainClock.autoAdvance = false // also when nothing matches, for callers checking absence
            }
        }
        val node = compose.onAllNodes(matcher)[0]
        val ancestors = generateSequence(node.fetchSemanticsNode().parent) { it.parent }
        if (ancestors.none { SemanticsActions.ScrollBy in it.config }) return
        // Scroll actions animate, so they need the clock to run by itself.
        compose.mainClock.autoAdvance = true
        node.performScrollTo()
        compose.mainClock.autoAdvance = false
        advance(PAGE_SETTLE_MS)
    }

    /** Presses the system back button. */
    fun back() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        advance(PAGE_SETTLE_MS)
    }

    /** The hinge's bounds in the window while it is bent, else null. */
    val bentHinge: Rect? get() = hinge?.takeIf { hingeState == State.HALF_OPENED }

    fun hasText(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** Fails if any element showing one of [texts] lies across a bent hinge (a flat or missing hinge passes). */
    fun assertClearOfHinge(vararg texts: String) {
        val crease = hinge?.takeIf { hingeState == State.HALF_OPENED } ?: return
        texts.forEach { text ->
            compose.onAllNodesWithText(text).fetchSemanticsNodes().forEach { node ->
                val bounds = node.boundsInWindow
                // Real hinges report zero width, so "across" means the bounds straddle the crease line.
                val across = bounds.left < crease.right && bounds.right > crease.left &&
                    bounds.top < crease.bottom && bounds.bottom > crease.top
                check(!across) { "\"$text\" at $bounds lies across the hinge $crease on $device" }
            }
        }
    }

    /**
     * Taps the topmost window (an open dialog, else the activity) at a point given as fractions of the activity's
     * size, the way a finger lands outside a dialog's surface.
     */
    fun tapTopWindowAt(xFraction: Float, yFraction: Float) {
        var activityRoot: View? = null
        scenario.onActivity { activityRoot = it.window.decorView }
        val activity = checkNotNull(activityRoot)
        val top = windowRootViews().last { it.isShown }
        val at = IntArray(2).also(activity::getLocationOnScreen)
        val topAt = IntArray(2).also(top::getLocationOnScreen)
        val x = at[0] + activity.width * xFraction - topAt[0]
        val y = at[1] + activity.height * yFraction - topAt[1]
        val downTime = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
            top.dispatchTouchEvent(event)
            event.recycle()
        }
        advance(PAGE_SETTLE_MS)
    }

    /** Saves `<screen>_<device>.png` into [outputDir], with open dialogs and sheets drawn over the screen. */
    fun capture(screen: String) {
        val root = compose.onAllNodes(isRoot())[0] // the activity's; dialogs add roots after it
        val bitmap = root.captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
        val origin = root.fetchSemanticsNode().boundsInWindow
        drawDialogWindows(Canvas(bitmap))
        hinge?.let { markHinge(bitmap, Rect(it).apply { offset(-origin.left.toInt(), -origin.top.toInt()) }) }
        outputDir.mkdirs()
        File(outputDir, "${screen}_${device.fileName}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    /**
     * Dialog and sheet windows open over the activity. captureToImage cannot reach them under Robolectric (it
     * copies the activity window), so they are drawn by hand at their place on screen.
     */
    private fun drawDialogWindows(canvas: Canvas) = dialogWindows().forEach { view ->
        val location = IntArray(2).also(view::getLocationOnScreen)
        val layer = canvas.save()
        canvas.translate(location[0].toFloat(), location[1].toFloat())
        view.draw(canvas)
        canvas.restoreToCount(layer)
    }

    private fun dialogWindows(): List<View> {
        var activityWindow: View? = null
        scenario.onActivity { activityWindow = it.window.decorView }
        return windowRootViews().filter { it !== activityWindow && it.isShown }
    }

    /** A translucent band over the crease; widened to a few px because real hinges report zero width. */
    private fun markHinge(bitmap: Bitmap, bounds: Rect) {
        val band = HINGE_MARK_PX / 2
        val area = Rect(bounds).apply {
            if (width() < HINGE_MARK_PX) inset(-band, 0)
            if (height() < HINGE_MARK_PX) inset(0, -band)
        }
        val paint = Paint().apply { color = if (hingeState == State.FLAT) FLAT_HINGE else BENT_HINGE }
        Canvas(bitmap).drawRect(area, paint)
    }

    override fun close() = scenario.close()

    companion object {
        /** Override with `-Dnuvio.foldScreensDir=...`; defaults to `composeApp/build/fold-screens`. */
        val outputDir = File(System.getProperty("nuvio.foldScreensDir") ?: "build/fold-screens")

        private const val FRAME_STEP_MS = 100L
        private const val PAGE_SETTLE_MS = 1_000L
        private const val REAL_TIME_PER_STEP_MS = 15L
        private const val HINGE_MARK_PX = 6
        private const val FLAT_HINGE = 0x5500E5FF
        private const val BENT_HINGE = 0x88FF2D95.toInt()
    }
}

/** Every window's root view in this process, activity and dialogs alike (WindowManagerGlobal keeps the list). */
@Suppress("UNCHECKED_CAST")
private fun windowRootViews(): List<View> {
    val global = Class.forName("android.view.WindowManagerGlobal")
    val instance = global.getMethod("getInstance").invoke(null)
    val views = global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>
    return views.toList()
}
