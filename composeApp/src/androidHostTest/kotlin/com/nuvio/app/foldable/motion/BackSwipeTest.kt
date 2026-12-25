package com.nuvio.app.foldable.motion

import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.PlatformBackHandler
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-mdpi")
class BackSwipeTest {
    private var durationScale = 1f

    @get:Rule
    val compose = createComposeRule(effectContext = object : MotionDurationScale {
        override val scaleFactor get() = durationScale
    })
    private lateinit var dispatcher: OnBackPressedDispatcher

    private fun setContent(content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            dispatcher = assertNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            content()
        }
        advance(1_000)
    }

    private fun advance(millis: Long) = repeat((millis / FRAME_MS).toInt()) {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun swipe(on: OnBackPressedDispatcher = dispatcher, to: Float, frames: Int) = repeat(frames) { frame ->
        compose.runOnIdle { on.moveSwipe(to * (frame + 1) / frames) }
        advance(FRAME_MS)
    }

    @Test
    fun `one event in every frame moves it in every frame`() {
        lateinit var swipe: BackSwipe
        setContent { swipe = rememberBackSwipe(enabled = true, onBack = {}) }
        compose.runOnIdle { dispatcher.startSwipe() }
        advance(FRAME_MS)
        repeat(40) { event ->
            val finger = (event + 1) / 40f
            compose.runOnIdle { dispatcher.moveSwipe(finger) }
            advance(FRAME_MS)
            assertEquals(finger, swipe.progress, 0.03f, "after event $event")
        }
    }

    @Test
    fun `cancelling returns without a jump and a new swipe catches it on the way`() {
        lateinit var swipe: BackSwipe
        setContent { swipe = rememberBackSwipe(enabled = true, onBack = {}) }
        compose.runOnIdle { dispatcher.startSwipe() }
        swipe(to = 0.8f, frames = 10)
        compose.runOnIdle { dispatcher.cancelSwipe() }
        var last = swipe.progress
        repeat(6) {
            advance(FRAME_MS)
            assertTrue(abs(swipe.progress - last) < 0.2f, "Jumped from $last to ${swipe.progress}")
            last = swipe.progress
        }
        assertTrue(last in 0.05f..0.8f, "$last")
        compose.runOnIdle { dispatcher.startSwipe() }
        advance(FRAME_MS)
        assertEquals(last, swipe.progress, 0.12f)
        compose.runOnIdle { dispatcher.cancelSwipe() }
        advance(1_000)
        assertEquals(0f, swipe.progress)
    }

    @Test
    fun `only the topmost enabled handler moves and is called`() {
        val called = mutableListOf<String>()
        var panel by mutableStateOf(true)
        lateinit var page: BackSwipe
        lateinit var top: BackSwipe
        setContent {
            PlatformBackHandler(enabled = true) { called += "app" }
            page = rememberBackSwipe(enabled = true, onBack = { called += "page" })
            top = rememberBackSwipe(enabled = panel, onBack = {
                called += "panel"
                panel = false
            })
        }
        compose.runOnIdle { dispatcher.startSwipe() }
        swipe(to = 0.5f, frames = 5)
        assertTrue(top.progress > 0.4f)
        assertEquals(0f, page.progress)
        compose.runOnIdle { dispatcher.commitSwipe() }
        advance(1_000)
        compose.runOnIdle { dispatcher.startSwipe() }
        swipe(to = 0.5f, frames = 5)
        assertTrue(page.progress > 0.4f)
        compose.runOnIdle { dispatcher.commitSwipe() }
        assertEquals(listOf("panel", "page"), called)
    }

    @Test
    fun `an idle handler leaves back to the system`() {
        setContent { rememberBackSwipe(enabled = false, onBack = {}) }
        compose.runOnIdle { assertTrue(!dispatcher.hasEnabledCallbacks()) }
    }

    @Test
    fun `a page steps aside under the finger and the one before takes over`() {
        var page by mutableIntStateOf(1)
        setContent {
            val step = rememberPageStep(page, order = page, backEnabled = page > 0, onBack = { page = 0 })
            Box(step.size(100.dp).testTag("page"))
        }
        fun left() = compose.onNodeWithTag("page").getBoundsInRoot().left.value
        assertEquals(0f, left())
        compose.runOnIdle { dispatcher.startSwipe() }
        swipe(to = 0.5f, frames = 5)
        assertEquals(24f, left(), 1f)
        compose.runOnIdle { dispatcher.commitSwipe() }
        advance(FRAME_MS)
        advance(FRAME_MS)
        assertTrue(left() in -25f..-4f, "The page before starts at ${left()}")
        advance(1_000)
        assertEquals(0f, left())
        assertEquals(0, page)
    }

    @Test
    fun `without animations nothing moves but back works`() {
        durationScale = 0f
        var backs = 0
        lateinit var swipe: BackSwipe
        setContent { swipe = rememberBackSwipe(enabled = true, onBack = { backs++ }) }
        compose.runOnIdle { dispatcher.startSwipe() }
        swipe(to = 0.5f, frames = 5)
        assertEquals(0f, swipe.progress)
        compose.runOnIdle { dispatcher.commitSwipe() }
        assertEquals(1, backs)
    }

    @Test
    fun `a dialog follows the swipe and then closes`() {
        var open by mutableStateOf(true)
        setContent { if (open) DialogSurface(onDismissRequest = { open = false }) { Box(Modifier.size(100.dp).testTag("pane")) } }
        assertFollowsAndCloses { !open }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun `a sheet follows the swipe and then closes`() {
        var open by mutableStateOf(true)
        setContent {
            if (open) NuvioModalBottomSheet(onDismissRequest = { open = false }, sheetState = rememberModalBottomSheetState()) {
                Box(Modifier.size(100.dp).testTag("pane"))
            }
        }
        assertFollowsAndCloses { !open }
    }

    private fun assertFollowsAndCloses(closed: () -> Boolean) {
        val window = (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher
        fun width() = compose.onNodeWithTag("pane").getBoundsInRoot().width.value
        val whole = width()
        compose.runOnIdle { window.startSwipe() }
        swipe(window, to = 0.5f, frames = 5)
        val half = width()
        swipe(window, to = 1f, frames = 5)
        assertTrue(width() < half && half < whole, "$whole, $half, ${width()}")
        compose.runOnIdle { window.cancelSwipe() }
        advance(1_000)
        assertEquals(whole, width(), 0.5f)
        compose.runOnIdle { window.startSwipe() }
        swipe(window, to = 0.5f, frames = 5)
        compose.runOnIdle { window.commitSwipe() }
        advance(1_000)
        assertTrue(closed())
    }

    private companion object {
        const val FRAME_MS = 16L
    }
}
