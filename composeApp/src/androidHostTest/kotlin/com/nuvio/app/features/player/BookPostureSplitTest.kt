package com.nuvio.app.features.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.foldable.ProvideFoldPosture
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/** An 840 × 900 dp window at 1x density; a 20 px window-testing hinge spans x = 410–430 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class BookPostureSplitTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var playersCreated = 0
    private var playerCompositions = 0

    @Test
    fun `in book posture the player and the panel take a side of the hinge each`() {
        show()
        publish(State.HALF_OPENED)

        val player = compose.onNodeWithTag(PLAYER).getUnclippedBoundsInRoot()
        val panel = compose.onNodeWithTag(PANEL).getUnclippedBoundsInRoot()
        assertEquals(430.dp, player.left)
        assertEquals(840.dp, player.right)
        assertEquals(0.dp, panel.left)
        assertEquals(410.dp, panel.right)
    }

    @Test
    fun `leaving book posture drops the panel and keeps the same player`() {
        show()
        publish(State.HALF_OPENED)
        publish(State.FLAT)

        compose.onNodeWithTag(PANEL).assertDoesNotExist()
        val player = compose.onNodeWithTag(PLAYER).getUnclippedBoundsInRoot()
        assertEquals(0.dp, player.left)
        assertEquals(840.dp, player.right)
        assertEquals(1, playersCreated, "The player is never recreated")
        assertEquals(1, playerCompositions, "A posture change only relayouts the player")
    }

    private fun show() {
        compose.setContent {
            ProvideFoldPosture {
                val split = remember { BookPostureSplit() }
                Box(Modifier.fillMaxSize().then(split.playerModifier).testTag(PLAYER)) {
                    remember { ++playersCreated }
                    SideEffect { playerCompositions++ }
                }
                split.SidePane { Box(Modifier.testTag(PANEL)) }
            }
        }
        compose.waitForIdle()
    }

    private fun publish(state: State) {
        val feature = FoldingFeature(compose.activity, size = 20, state = state, orientation = Orientation.VERTICAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }

    private companion object {
        const val PLAYER = "player"
        const val PANEL = "panel"
    }
}
