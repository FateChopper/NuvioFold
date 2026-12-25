package com.nuvio.app.foldable.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText as showsText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.size.Size
import com.nuvio.app.foldable.ProvideFoldPosture
import com.nuvio.app.foldable.hinge.sendHingeAngle
import com.nuvio.app.foldable.motion.DeviceScreen
import java.io.File
import org.robolectric.RuntimeEnvironment
import com.nuvio.app.foldable.motion.commitSwipe
import com.nuvio.app.foldable.motion.moveSwipe
import com.nuvio.app.foldable.motion.startSwipe
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog

/**
 * A window shaped like [device] (or [window], when a screen sees the device rotated): launches an activity at its
 * size, publishes its hinge through [ProvideFoldPosture] (the same bridge the app uses), and saves PNGs with the
 * hinge marked.
 *
 * The compose clock is driven by hand so endless animations (shimmer, loaders) cannot stall a capture.
 *
 * Fixture art is decoded whole (`Size.ORIGINAL`) and only scaled when drawn, so the PNGs prove layout, not production
 * image sizing: a poster that the app decodes too small and draws upscaled (blurry) looks sharp here (r019 review F4).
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
    private var onCover by mutableStateOf(false)

    init {
        RuntimeEnvironment.setQualifiers(window.qualifiers)
        // Coil decoded a poster at the size its card had when it asked (mid-layout, sometimes) and reused that bitmap
        // for other sizes, so the title's edges changed with timing and with the order tests ran in (r018 m5). Here
        // fixture art is decoded whole and uncached, and only drawing scales it, to the card's final size.
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(RuntimeEnvironment.getApplication())
                .components { add(Interceptor { chain -> chain.withSize(Size.ORIGINAL).proceed() }) }
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build(),
        )
        scenario = ActivityScenario.launch(ComponentActivity::class.java)
        compose.mainClock.autoAdvance = false
    }

    /** Shows [content] with the hinge in [posture]: the device's own by default, or e.g. flat before a fold. */
    fun show(posture: State? = device.posture.state, content: @Composable () -> Unit) {
        scenario.onActivity {
            it.setContent {
                val whole = LocalWindowInfo.current
                val density = LocalDensity.current
                val info = remember(whole, density, onCover) { if (onCover) CoverWindow(whole, density) else whole }
                CompositionLocalProvider(LocalWindowInfo provides info) {
                    Box(if (onCover) Modifier.size(CoverSize) else Modifier.fillMaxSize()) { ProvideFoldPosture(info.deviceScreen(), content) }
                }
            }
        }
        compose.waitForIdle()
        posture?.let(::fold)
    }

    /** The screen that a window like this fills. */
    private fun WindowInfo.deviceScreen() = DeviceScreen(
        size = containerSize,
        rotated = !onCover && window.hinge == Orientation.HORIZONTAL && !device.name.startsWith("Flip"),
    )

    /** Closes the device while a screen is open: the app gets a window of the cover's size, without a hinge. */
    fun toCover() {
        onCover = true
        hinge = null
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(emptyList()))
        compose.waitForIdle()
    }

    /** Opens it again. */
    fun toInner() {
        onCover = false
        fold(State.FLAT)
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

    /** Reports [degrees] as the hinge's angle; the device has a hinge sensor from the first call on, so call it before [show]. */
    fun bend(degrees: Float) = sendHingeAngle(degrees)

    /** Bends the hinge from [from] to [to] degrees like a hand, a frame at a time, and stops there without letting it rest. */
    fun bend(from: Int, to: Int) {
        val step = if (to < from) -2 else 2
        for (degrees in IntProgression.fromClosedRange(from, to, step)) {
            bend(degrees.toFloat())
            compose.mainClock.advanceTimeByFrame()
        }
        repeat(HAND_FRAMES) { compose.mainClock.advanceTimeByFrame() }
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

    /**
     * Advances frame by frame, with real time for background loads, until [done]; fails after [timeoutMs] of real
     * time. Lets a capture count frames from an event that takes real time, such as a file load.
     */
    fun advanceUntil(timeoutMs: Long = 10_000, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs // wall time: Robolectric's SystemClock stands still
        while (!done()) {
            check(System.currentTimeMillis() < deadline) { "timed out after $timeoutMs ms on $device" }
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(REAL_TIME_PER_STEP_MS)
            compose.waitForIdle()
        }
    }

    /**
     * Runs one frame, then gives the images it requested real time to load before the next, so a capture taken
     * mid-animation shows them in every run rather than when the fixture server happened to answer.
     */
    fun settleImages() {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(IMAGE_LOAD_MS)
        compose.waitForIdle()
    }

    /** Taps the element a user would find by its accessibility label, such as a nav-bar tab. */
    fun tap(label: String) {
        compose.onNodeWithContentDescription(label).performClick()
        compose.waitForIdle()
    }

    /** Taps the (first) element showing [text], scrolling it into view first, such as a settings row. */
    fun tapText(text: String) {
        scrollTo(text)
        moveClearOfDock(text)
        compose.onAllNodesWithText(text)[0].performClick()
        advance(PAGE_SETTLE_MS)
    }

    /** Scrolls [text] on when it only just came into view, under the floating tab bar, which would take the tap. A dialog covers the bar. */
    private fun moveClearOfDock(text: String) {
        val root = compose.onAllNodes(isRoot()).fetchSemanticsNodes().singleOrNull() ?: return
        val node = compose.onAllNodesWithText(text)[0].fetchSemanticsNode()
        val dock = compose.onAllNodes(hasContentDescription("Home")).fetchSemanticsNodes().firstOrNull()?.boundsInRoot ?: return
        val atSide = dock.bottom < root.size.height * 0.85f
        if (atSide || node.boundsInRoot.center.y !in dock.top..dock.bottom) return
        val list = generateSequence(node.parent) { it.parent }.firstOrNull { SemanticsActions.ScrollBy in it.config } ?: return
        compose.runOnUiThread { list.config[SemanticsActions.ScrollBy].action?.invoke(0f, dock.height * 2) }
        advance(PAGE_SETTLE_MS)
    }

    /**
     * Opens Settings › [page] from the Settings tab: in its [category] with a sidebar, else from the one long list.
     * A row only just in view there can sit under the floating tab bar, so the list moves on by a quarter first.
     */
    fun tapSettingsPage(category: String, page: String) {
        if (hasText(category)) {
            tapText(category)
        } else {
            scrollTo(page)
            val height = compose.onRoot().fetchSemanticsNode().size.height
            if (compose.onAllNodesWithText(page)[0].fetchSemanticsNode().boundsInRoot.center.y > height / 2) {
                compose.onAllNodes(hasScrollToNodeAction())[0].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, height / 4f) }
                advance(PAGE_SETTLE_MS)
            }
        }
        tapText(page)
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
        startBack()
        advance(PAGE_SETTLE_MS)
    }

    /** Presses the system back button without letting any time pass. */
    fun startBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    }

    /** Drags a back swipe from [from] to [to], a step every frame, and holds it there; from 0 it starts one. */
    fun swipeBack(from: Float, to: Float) {
        if (from == 0f) onBackDispatcher { startSwipe() }
        for (step in 1..SWIPE_FRAMES) {
            onBackDispatcher { moveSwipe(from + (to - from) * step / SWIPE_FRAMES) }
            compose.mainClock.advanceTimeByFrame()
        }
        advance(PAGE_SETTLE_MS)
    }

    /** Lets go of the back swipe, so that it goes through. */
    fun releaseSwipe() {
        onBackDispatcher { commitSwipe() }
        advance(PAGE_SETTLE_MS)
    }

    /** The topmost dialog's dispatcher if one is open, else the activity's. */
    private fun onBackDispatcher(block: OnBackPressedDispatcher.() -> Unit) {
        val dialog = if (dialogWindows().isEmpty()) null else ShadowDialog.getLatestDialog() as ComponentDialog
        scenario.onActivity { (dialog?.onBackPressedDispatcher ?: it.onBackPressedDispatcher).block() }
    }

    /** The hinge's bounds in the window while it is bent, else null. */
    val bentHinge: Rect? get() = hinge?.takeIf { hingeState == State.HALF_OPENED }

    fun hasText(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** Fails if any element showing one of [texts] lies across a bent hinge (a flat or missing hinge passes). */
    fun assertClearOfHinge(vararg texts: String) = texts.forEach { assertClearOfHinge(showsText(it)) }

    /** Fails if any element matching [matcher] lies across a bent hinge (a flat or missing hinge passes). */
    fun assertClearOfHinge(matcher: SemanticsMatcher) {
        val crease = hinge?.takeIf { hingeState == State.HALF_OPENED } ?: return
        compose.onAllNodes(matcher).fetchSemanticsNodes().forEach { node ->
            val bounds = node.boundsInWindow
            // Real hinges report zero width, so "across" means the bounds straddle the crease line.
            val across = bounds.left < crease.right && bounds.right > crease.left &&
                bounds.top < crease.bottom && bounds.bottom > crease.top
            check(!across) { "${matcher.description} at $bounds lies across the hinge $crease on $device" }
        }
    }

    /** With a bent horizontal hinge, every node matching [matcher] starts below it, in the bottom pane. */
    fun assertBelowHinge(matcher: SemanticsMatcher) {
        val crease = hinge?.takeIf { hingeState == State.HALF_OPENED && it.width() > it.height() } ?: return
        compose.onAllNodes(matcher).fetchSemanticsNodes().forEach { node ->
            val bounds = node.boundsInWindow
            check(bounds.top >= crease.bottom) { "${matcher.description} at $bounds starts above the hinge $crease on $device" }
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
     * Dialog and sheet windows open over the activity, with the dimming they ask for. captureToImage cannot reach them
     * under Robolectric (it copies the activity window), so they are drawn at their place on screen: by the hardware
     * renderer where the test uses it, as blurs and lenses need it, else by hand.
     */
    private fun drawDialogWindows(canvas: Canvas) = dialogWindows().forEach { view ->
        val location = IntArray(2).also(view::getLocationOnScreen)
        val params = view.layoutParams as? WindowManager.LayoutParams
        if (params != null && params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) {
            canvas.drawColor(Color.argb((params.dimAmount * 255).toInt(), 0, 0, 0))
        }
        val layer = canvas.save()
        canvas.translate(location[0].toFloat(), location[1].toFloat())
        if (Build.VERSION.SDK_INT >= 34 && System.getProperty("robolectric.pixelCopyRenderMode") == "hardware") {
            canvas.drawBitmap(hardwareCopy(view), 0f, 0f, null)
        } else {
            view.draw(canvas)
        }
        canvas.restoreToCount(layer)
    }

    @RequiresApi(34)
    private fun hardwareCopy(view: View): Bitmap {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        var status = -1
        PixelCopy.request(PixelCopy.Request.Builder.ofWindow(view).setSourceRect(Rect(0, 0, view.width, view.height)).setDestinationBitmap(bitmap).build(), Runnable::run) { status = it.status }
        shadowOf(Looper.getMainLooper()).idle()
        check(status == PixelCopy.SUCCESS) { "copying a dialog failed: $status" }
        return bitmap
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

    /** Also hands later tests in this JVM back Coil's default loader, not the uncached whole-size one set above. */
    @OptIn(DelicateCoilApi::class)
    override fun close() {
        try {
            scenario.close()
        } finally {
            SingletonImageLoader.reset()
        }
    }

    companion object {
        /** Override with `-Dnuvio.foldScreensDir=...`; defaults to `composeApp/build/fold-screens`. */
        val outputDir = File(System.getProperty("nuvio.foldScreensDir") ?: "build/fold-screens")

        private const val FRAME_STEP_MS = 100L
        private const val SWIPE_FRAMES = 10
        private const val HAND_FRAMES = 6
        private const val PAGE_SETTLE_MS = 1_000L
        private const val REAL_TIME_PER_STEP_MS = 15L
        private const val IMAGE_LOAD_MS = 500L
        private const val HINGE_MARK_PX = 6
        private const val FLAT_HINGE = 0x5500E5FF
        private const val BENT_HINGE = 0x88FF2D95.toInt()
    }
}

private val CoverSize = DpSize(FoldDevice.FoldCover.widthDp.dp, FoldDevice.FoldCover.heightDp.dp)

private class CoverWindow(whole: WindowInfo, density: Density) : WindowInfo by whole {
    override val containerSize = with(density) { IntSize(CoverSize.width.roundToPx(), CoverSize.height.roundToPx()) }
    override val containerDpSize = CoverSize
}

/** Every window's root view in this process, activity and dialogs alike (WindowManagerGlobal keeps the list). */
@Suppress("UNCHECKED_CAST")
private fun windowRootViews(): List<View> {
    val global = Class.forName("android.view.WindowManagerGlobal")
    val instance = global.getMethod("getInstance").invoke(null)
    val views = global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>
    return views.toList()
}
