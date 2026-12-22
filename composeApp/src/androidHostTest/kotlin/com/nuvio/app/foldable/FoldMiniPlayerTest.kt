package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.navigation.PlayerRoute
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The mini player card placed by [foldMiniPlayerPane] in a window-filling host, at 1x density. Hinges are 20 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FoldMiniPlayerTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @AfterTest
    fun clearSession() = MiniPlayerSession.dismiss()

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `book puts the card bottom-end in the end pane, clear of the hinge`() {
        showCard()
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL)
        val card = cardBounds()
        assertTrue(card.left >= 430.dp + HingeClearance, "the card starts at ${card.left}, the hinge ends at 430 dp")
        assertBottomEnd(card, right = 840, bottom = 900)
    }

    /** A narrower book window, whose end pane (600 − 310 − 12 = 278 dp) is narrower than the card's 360 dp. */
    @Test
    @Config(qualifiers = "w600dp-h900dp-mdpi")
    fun `book narrows the card to the end pane when the pane is narrower than the card`() {
        showCard()
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL)
        val card = cardBounds()
        assertNear(310f + HingeClearance.value, card.left.value, "card left")
        assertBottomEnd(card, right = 600, bottom = 900)
        assertTargetsWhole()
    }

    @Test
    @Config(qualifiers = "w900dp-h840dp-mdpi")
    fun `tabletop keeps the card wholly below the hinge`() {
        showCard()
        publishHinge(State.HALF_OPENED, Orientation.HORIZONTAL)
        val card = cardBounds()
        assertTrue(card.top >= 430.dp + HingeClearance, "the card starts at ${card.top}, the hinge ends at 430 dp")
        assertBottomEnd(card, right = 900, bottom = 840)
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `inner flat keeps the card bottom-end at its full width`() {
        showCard()
        publishHinge(State.FLAT, Orientation.VERTICAL)
        val card = cardBounds()
        assertNear(FoldMiniPlayerMaxWidth.value, card.width.value, "card width")
        assertBottomEnd(card, right = 840, bottom = 900)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the cover keeps the card bottom-end, every target whole and at least 48 dp`() {
        showCard()
        assertBottomEnd(cardBounds(), right = 360, bottom = 800)
        assertTargetsWhole()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `play restores and close dismisses`() {
        var restored = 0
        var dismissed = 0
        showCard(onRestore = { restored++ }, onDismiss = { dismissed++ })
        compose.onNodeWithContentDescription(RESUME).performClick()
        compose.onNodeWithContentDescription(CLOSE).performClick()
        assertEquals(1 to 1, restored to dismissed)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the host shows the session's item unless hidden, and play opens its route and clears it`() {
        MiniPlayerSession.show(Item)
        var hidden by mutableStateOf(true)
        var opened: PlayerRoute? = null
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) { FoldMiniPlayerHost(hidden = hidden, onRestore = { opened = it }) }
            }
        }
        compose.onNodeWithContentDescription(RESUME).assertDoesNotExist()

        hidden = false
        compose.onNodeWithContentDescription(RESUME).performClick()
        compose.waitForIdle()
        assertEquals(Item.launch.title, opened?.title)
        assertNull(MiniPlayerSession.item.value)
        compose.onNodeWithContentDescription(RESUME).assertDoesNotExist()
    }

    /** 640×360 phone landscape shows a nav rail, so there is no bottom bar: the card sits just the gap off the bottom. */
    @Test
    @Config(qualifiers = "w640dp-h360dp-mdpi")
    fun `a rail window docks the card the gap above the window bottom, not lifted for a bar`() {
        val card = showHost(bottomBarHeight = 0.dp)
        assertNear(360f - FoldMiniPlayerGap.value, card.bottom.value, "card bottom")
        // The r013 card floated at 203–288 dp over the hero title; now it keeps to the bottom quarter of the window.
        assertTrue(card.top >= 360.dp * 0.7f, "the card starts at ${card.top} in a 360 dp window")
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `inner flat with a rail docks the card the gap above the window bottom`() {
        val card = showHost(bottomBarHeight = 0.dp)
        assertNear(900f - FoldMiniPlayerGap.value, card.bottom.value, "card bottom")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the cover keeps the card the gap above its bottom bar`() {
        val card = showHost(bottomBarHeight = 72.dp)
        assertNear(800f - 72f - FoldMiniPlayerGap.value, card.bottom.value, "card bottom")
        assertTrue(FoldMiniPlayerGap >= 8.dp, "gap ${FoldMiniPlayerGap}")
    }

    @Test
    fun `the bottom padding is the bar or the safe inset, whichever is taller, plus the gap`() {
        assertEquals(FoldMiniPlayerGap, foldMiniPlayerBottomPadding(bottomBarHeight = 0.dp, safeBottomInset = 0.dp))
        assertEquals(24.dp + FoldMiniPlayerGap, foldMiniPlayerBottomPadding(bottomBarHeight = 0.dp, safeBottomInset = 24.dp))
        assertEquals(96.dp + FoldMiniPlayerGap, foldMiniPlayerBottomPadding(bottomBarHeight = 96.dp, safeBottomInset = 24.dp))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the reported bottom bar height reaches the host and resets when the bar leaves`() {
        val height = mutableStateOf(0.dp)
        var barShown by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalFoldBottomBarHeight provides height) {
                if (barShown) ReportFoldBottomBarHeight(80.dp)
            }
        }
        compose.waitForIdle()
        assertEquals(80.dp, height.value)
        barShown = false
        compose.waitForIdle()
        assertEquals(0.dp, height.value)
    }

    private fun showHost(bottomBarHeight: Dp): DpRect {
        MiniPlayerSession.show(Item)
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                ProvideFoldPosture {
                    Box(Modifier.fillMaxSize()) {
                        FoldMiniPlayerHost(hidden = false, onRestore = {}, bottomBarHeight = bottomBarHeight)
                    }
                }
            }
        }
        compose.waitForIdle()
        return compose.onNodeWithTag(FoldMiniPlayerTag).getUnclippedBoundsInRoot()
    }

    private fun showCard(onRestore: () -> Unit = {}, onDismiss: () -> Unit = {}) {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                ProvideFoldPosture {
                    Box(Modifier.fillMaxSize()) {
                        FoldMiniPlayer(Item, onRestore, onDismiss, Modifier.foldMiniPlayerPane().testTag(CARD))
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun publishHinge(state: State, orientation: Orientation) {
        val feature = FoldingFeature(compose.activity, size = 20, state = state, orientation = orientation)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }

    private fun cardBounds(): DpRect = compose.onNodeWithTag(CARD).getUnclippedBoundsInRoot()

    private fun assertBottomEnd(card: DpRect, right: Int, bottom: Int) {
        assertNear(right.toFloat(), card.right.value, "card right")
        assertNear(bottom.toFloat(), card.bottom.value, "card bottom")
    }

    /** ▶ and × lie whole inside the card and are at least 48 × 48 dp. */
    private fun assertTargetsWhole() {
        val card = cardBounds()
        listOf(RESUME, CLOSE).forEach { label ->
            val target = compose.onNodeWithContentDescription(label).getUnclippedBoundsInRoot()
            assertTrue(target.width >= 48.dp && target.height >= 48.dp, "$label is ${target.width} × ${target.height}")
            assertTrue(target.left >= card.left && target.right <= card.right, "$label at $target is outside $card")
        }
        assertEquals(2, compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
    }

    private fun assertNear(expected: Float, actual: Float, what: String) =
        assertTrue(abs(expected - actual) <= 1f, "$what: expected $expected ± 1 dp, was $actual")

    private companion object {
        const val CARD = "mini-player"
        const val RESUME = "Resume"
        const val CLOSE = "Close"
        val Item = MiniPlayerItem(
            launch = PlayerLaunch(
                profileId = 1,
                title = "The Tabletop Society",
                sourceUrl = "https://example.invalid/video.mkv",
                streamTitle = "1080p",
                providerName = "Example",
                parentMetaId = "tt0000001",
                parentMetaType = "series",
                seasonNumber = 1,
                episodeNumber = 8,
            ),
            positionMs = 17 * 60_000L,
            durationMs = 48 * 60_000L,
        )
    }
}
