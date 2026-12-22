package com.nuvio.app.features.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.foldable.HingeClearance
import com.nuvio.app.foldable.ProvideFoldPosture
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The player's Audio and Subtitle panels on bent fold windows at 1x density, with a 20 px window-testing hinge in
 * the middle. The side pane and the fold controls are solid white, so anything of theirs left showing through a
 * panel's backdrop is measurable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerModalFoldTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `book keeps the audio panel over the side pane, clear of the hinge and opaque`() {
        show(Orientation.VERTICAL) { FixtureAudioModal() }
        // The side pane is the left one on a tie (Z Fold inner: 410 | hinge | 410).
        assertModalInside(Rect(0f, 0f, 410f - HingeClearance.value, 900f))
        assertOpaqueAt(x = 380, y = 880)
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `book keeps the subtitle panel over the side pane, clear of the hinge and opaque`() {
        show(Orientation.VERTICAL) { FixtureSubtitleModal() }
        assertModalInside(Rect(0f, 0f, 410f - HingeClearance.value, 900f))
        assertOpaqueAt(x = 380, y = 880)
    }

    @Test
    @Config(qualifiers = "w900dp-h840dp-mdpi")
    fun `fold tabletop keeps the audio panel below the hinge and opaque`() {
        show(Orientation.HORIZONTAL) { FixtureAudioModal() }
        assertModalInside(Rect(0f, 430f, 900f, 840f))
        assertOpaqueAt(x = 890, y = 830)
    }

    @Test
    @Config(qualifiers = "w900dp-h840dp-mdpi")
    fun `fold tabletop keeps the subtitle panel below the hinge and opaque`() {
        show(Orientation.HORIZONTAL) { FixtureSubtitleModal() }
        assertModalInside(Rect(0f, 430f, 900f, 840f))
        assertOpaqueAt(x = 890, y = 830)
    }

    @Test
    @Config(qualifiers = "w760dp-h900dp-mdpi")
    fun `pixel fold tabletop keeps the audio panel below the hinge`() {
        show(Orientation.HORIZONTAL) { FixtureAudioModal() }
        assertModalInside(Rect(0f, 460f, 760f, 900f))
    }

    @Test
    @Config(qualifiers = "w412dp-h916dp-mdpi")
    fun `flip tabletop scrolls the last audio section into the bottom pane`() {
        show(Orientation.HORIZONTAL) { FixtureAudioModal() }
        val pane = Rect(0f, 468f, 412f, 916f)
        assertModalInside(pane)

        // Unmerged: the panel's dismiss scrim merges the scroll column into itself, hiding the column's viewport.
        val strong = compose.onNodeWithText("Strong", useUnmergedTree = true)
        strong.performScrollTo()
        compose.waitForIdle()

        val chip = strong.fetchSemanticsNode().boundsInRoot
        assertTrue(chip.height > 0f && pane.contains(chip.topLeft) && chip.bottom <= pane.bottom, "Strong is at $chip")
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `book stacks the subtitle rails, so delay and font scroll into the pane uncut`() {
        show(Orientation.VERTICAL) { FixtureSubtitleModal() }
        assertSubtitleRailsFit(Rect(0f, 0f, 410f - HingeClearance.value, 900f))
    }

    @Test
    @Config(qualifiers = "w412dp-h916dp-mdpi")
    fun `flip tabletop stacks the subtitle rails, so delay and font scroll into the pane uncut`() {
        show(Orientation.HORIZONTAL) { FixtureSubtitleModal() }
        assertSubtitleRailsFit(Rect(0f, 468f, 412f, 916f))
    }

    /** Every text of the subtitle panel lies across [pane] uncut, and its last rail's rows scroll into it. */
    private fun assertSubtitleRailsFit(pane: Rect) {
        val texts = compose.onAllNodes(hasAnyAncestor(hasTestTag(MODAL)) and hasTextValue, useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue(texts.size > 5, "the panel shows ${texts.size} texts")
        texts.forEach { node ->
            val left = node.layoutInfo.coordinates.positionInRoot().x
            val right = left + node.size.width
            assertTrue(left >= pane.left && right <= pane.right, "${node.config[SemanticsProperties.Text]} spans $left..$right")
        }
        listOf("Subtitle Delay", "Font").forEach { text ->
            val node = compose.onNodeWithText(text, useUnmergedTree = true)
            node.performScrollTo()
            compose.waitForIdle()
            val bounds = node.fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.height > 0f && pane.contains(bounds.topLeft) && bounds.bottom <= pane.bottom, "$text is at $bounds")
        }
    }

    private fun show(orientation: Orientation, modal: @Composable () -> Unit) {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                ProvideFoldPosture {
                    val split = remember { BookPostureSplit() }
                    Box(Modifier.fillMaxSize().then(split.playerModifier).background(Color.White))
                    split.SidePane { Box(Modifier.fillMaxSize().background(Color.White)) { Text("Chapter 9") } }
                    val fold = LocalFold.current
                    val pane = if (fold != null) Modifier.fillMaxSize().padding(top = fold.bottom) else Modifier.fillMaxSize()
                    split.ModalPane(modifier = pane, open = true) {
                        Box(Modifier.testTag(MODAL)) { modal() }
                    }
                }
            }
        }
        val feature = FoldingFeature(compose.activity, size = 20, state = State.HALF_OPENED, orientation = orientation)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
    }

    /** Every visible node of the open panel lies inside [pane]. Nodes scrolled out of view have empty bounds. */
    private fun assertModalInside(pane: Rect) {
        val nodes = compose.onAllNodes(hasAnyAncestor(hasTestTag(MODAL))).fetchSemanticsNodes()
            .map { it.boundsInRoot }
            .filter { it.width > 0f && it.height > 0f }
        assertTrue(nodes.size > 3, "the panel shows ${nodes.size} nodes")
        nodes.forEach { bounds ->
            assertTrue(
                bounds.left >= pane.left && bounds.top >= pane.top && bounds.right <= pane.right && bounds.bottom <= pane.bottom,
                "$bounds is outside the pane $pane",
            )
        }
    }

    /** A corner of the pane the panel leaves empty shows the backdrop, not the white beneath it. */
    private fun assertOpaqueAt(x: Int, y: Int) {
        val pixel = compose.onRoot().captureToImage().toPixelMap()[x, y]
        assertTrue(pixel.red < 0.05f && pixel.green < 0.05f && pixel.blue < 0.05f, "($x, $y) shows $pixel through the panel")
    }

    private companion object {
        const val MODAL = "modal"
        val hasTextValue = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
    }
}

@Composable
private fun FixtureAudioModal() = AudioTrackModal(
    visible = true,
    audioTracks = listOf(
        AudioTrack(index = 0, id = "a0", label = "English · E-AC3 5.1 Atmos", language = "en", isSelected = true),
        AudioTrack(index = 1, id = "a1", label = "English · AAC 2.0", language = "en"),
        AudioTrack(index = 2, id = "a2", label = "Deutsch · E-AC3 5.1", language = "de"),
        AudioTrack(index = 3, id = "a3", label = "Español (Latinoamérica) · AAC 2.0", language = "es"),
    ),
    selectedIndex = 0,
    onTrackSelected = {},
    onDismiss = {},
    showAudioDelay = true,
    showAudioAmplification = true,
    showNightMode = true,
)

@Composable
private fun FixtureSubtitleModal() = SubtitleModal(
    visible = true,
    subtitleTracks = listOf(
        SubtitleTrack(index = 0, id = "s0", label = "English", language = "en", isSelected = true),
        SubtitleTrack(index = 1, id = "s1", label = "English SDH", language = "en"),
        SubtitleTrack(index = 2, id = "s2", label = "Deutsch", language = "de"),
    ),
    selectedSubtitleIndex = 0,
    addonSubtitles = emptyList(),
    selectedAddonSubtitleId = null,
    isLoadingAddonSubtitles = false,
    preferredSubtitleLanguage = "en",
    secondaryPreferredSubtitleLanguage = null,
    subtitleStyle = SubtitleStyleState.DEFAULT,
    subtitleDelayMs = 0,
    selectedAddonSubtitle = null,
    subtitleAutoSyncState = SubtitleAutoSyncUiState(),
    onBuiltInTrackSelected = {},
    onAddonSubtitleSelected = {},
    onStyleChanged = {},
    onSubtitleDelayChanged = {},
    onSubtitleDelayReset = {},
    onAutoSyncCapture = {},
    onAutoSyncCueSelected = {},
    onAutoSyncReload = {},
    onDismiss = {},
)
