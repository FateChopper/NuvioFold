package com.nuvio.app.foldable.glass

import android.app.Application
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.PlayerSettingsStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class FoldGlassCalmTest {
    @get:Rule
    val compose = createComposeRule()

    private var compositions = 0
    private val list = LazyListState()
    private lateinit var scope: CoroutineScope

    @BeforeTest
    fun initialize() = PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())

    @AfterTest
    fun reset() = FoldGlassSettings.setCalmWhileScrolling(true)

    private fun showList() {
        compose.setContent {
            SideEffect { compositions++ }
            scope = rememberCoroutineScope()
            Box(Modifier.nestedScroll(rememberFoldGlassCalmConnection())) {
                LazyColumn(Modifier.testTag("list").size(200.dp), list) { items(50) { Box(Modifier.height(48.dp)) } }
            }
        }
    }

    private fun drag() = compose.onNodeWithTag("list").performTouchInput {
        down(center)
        repeat(4) { moveBy(Offset(0f, -30f)) }
    }

    @Test
    fun `glass is calm from the drag until the list rests, without recomposing`() {
        showList()
        compose.waitForIdle()
        val before = compositions

        drag()
        compose.waitForIdle()
        assertEquals(1f, FoldGlassCalm.amount)

        compose.onNodeWithTag("list").performTouchInput { up() }
        rest()
        assertEquals(0f, FoldGlassCalm.amount)
        assertEquals(before, compositions)
    }

    @Test
    fun `glass comes back when something else stops the fling`() {
        showList()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("list").performTouchInput { swipeUp(durationMillis = 50) }
        compose.mainClock.advanceTimeBy(200)
        assertTrue(list.isScrollInProgress && FoldGlassCalm.amount > 0f, "the list must still be flinging")

        compose.runOnUiThread { scope.launch { list.stopScroll() } }
        rest()

        assertFalse(list.isScrollInProgress)
        assertEquals(0f, FoldGlassCalm.amount)
    }

    @Test
    fun `glass comes back after a TalkBack scroll`() {
        showList()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("list").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 300f) }
        compose.mainClock.advanceTimeBy(100)
        assertTrue(FoldGlassCalm.amount > 0f)

        rest()

        assertEquals(0f, FoldGlassCalm.amount)
    }

    private fun rest() {
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
    }

    @Test
    fun `with the setting off, scrolling leaves the glass alone`() {
        FoldGlassSettings.setCalmWhileScrolling(false)
        showList()

        drag()
        compose.waitForIdle()

        assertEquals(0f, FoldGlassCalm.amount)
    }
}
