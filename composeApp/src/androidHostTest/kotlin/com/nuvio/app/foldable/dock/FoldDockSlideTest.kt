package com.nuvio.app.foldable.dock

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalVerticalBarPadding
import com.nuvio.app.core.ui.withVerticalBar
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The page making way for the dock on its new side. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class FoldDockSlideTest {
    @get:Rule
    val compose = createComposeRule()

    private var side by mutableStateOf(FoldDockSide.Right)
    private var compositions = 0

    private val left get() = compose.onNodeWithTag(PAGE).getUnclippedBoundsInRoot().left
    private val width get() = compose.onNodeWithTag(PAGE).getUnclippedBoundsInRoot().let { it.right - it.left }

    private fun show(animated: Boolean) = compose.setContent {
        CompositionLocalProvider(LocalVerticalBarPadding provides rememberFoldDockSlidingPadding(side, animated)) { Page() }
    }

    @Composable
    private fun Page() {
        SideEffect { compositions++ }
        Box(Modifier.fillMaxSize().padding(PaddingValues(horizontal = 24.dp).withVerticalBar()).testTag(PAGE))
    }

    @Test
    fun `the page slides over without recomposing`() {
        show(animated = true)
        val room = width
        assertEquals(24.dp, left)
        compose.mainClock.autoAdvance = false
        side = FoldDockSide.Left
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        val before = compositions
        val way = List(8) {
            compose.mainClock.advanceTimeBy(32)
            left
        }
        assertEquals(way.sorted(), way)
        assertTrue(way.toSet().size > 4 && way.first() < 24.dp + FoldDockGeometry.ReservedWidth / 2, "It jumps: $way")
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(24.dp + FoldDockGeometry.ReservedWidth, left)
        assertEquals(room, width)
        assertEquals(before, compositions)
    }

    @Test
    fun `without animations it is there at once`() {
        show(animated = false)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { side = FoldDockSide.Left }
        repeat(3) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        assertEquals(24.dp + FoldDockGeometry.ReservedWidth, left)
    }

    private companion object {
        const val PAGE = "page"
    }
}
