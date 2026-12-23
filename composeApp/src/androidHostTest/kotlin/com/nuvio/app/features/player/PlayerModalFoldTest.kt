package com.nuvio.app.features.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.foldable.HingeClearance
import com.nuvio.app.foldable.ProvideFoldPosture
import com.nuvio.app.foldable.ScrollEndFadeTag
import com.nuvio.app.foldable.SubtitleSizeByClass
import com.nuvio.app.foldable.SubtitleSizeClass
import com.nuvio.app.foldable.SubtitleSizeControl
import com.nuvio.app.foldable.SubtitleSizeControlTag
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @Test
    @Config(qualifiers = "w412dp-h916dp-mdpi")
    fun `flip tabletop caps a long Languages list so the Subtitles rail shows below it, None whole at the top`() {
        show(Orientation.HORIZONTAL) { FixtureSubtitleModal(LongSubtitleTracks) }
        val pane = Rect(0f, 468f, 412f, 916f)
        assertLongLanguageListLeavesRoom(pane)

        // Bent, the stacked column runs down to the pane's bottom (r011 T8: it stopped 76 dp short).
        val column = compose.onAllNodes(hasAnyAncestor(hasTestTag(MODAL)) and scrollsVertically, useUnmergedTree = true)
            .fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
        assertEquals(pane.bottom, column)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `upright cover caps a long Languages list so the Subtitles rail shows below it, None whole at the top`() {
        show(orientation = null) { FixtureSubtitleModal(LongSubtitleTracks) }
        assertLongLanguageListLeavesRoom(Rect(0f, 0f, 360f, 800f))
    }

    @Test
    @Config(qualifiers = "w760dp-h900dp-mdpi")
    fun `pixel fold tabletop puts Style below the lists, so the delay plus and the font chevron are whole`() {
        show(Orientation.HORIZONTAL) { FixtureSubtitleModal() }
        assertStyleControlsWhole(Rect(0f, 460f, 760f, 900f))
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-mdpi")
    fun `cover landscape shows None, English and the delay at scroll 0, with Languages beside Subtitles`() {
        show(orientation = null) { FixtureSubtitleModal() }
        assertShortLandscapeLayout(Rect(0f, 0f, 800f, 360f))
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-mdpi")
    fun `phone landscape shows None, English and the delay at scroll 0, with Languages beside Subtitles`() {
        show(orientation = null) { FixtureSubtitleModal() }
        assertShortLandscapeLayout(Rect(0f, 0f, 640f, 360f))
    }

    /** Beside the title the delay label reads on one line, uncut, and Reset still ends 8 dp before the lock. */
    @Test
    @Config(qualifiers = "w640dp-h360dp-mdpi")
    fun `phone landscape shows the English delay label on one line, Reset clear of the lock`() =
        assertDelayLabelOnOneLine("Subtitle Delay", reset = "Reset", lock = "Lock player controls")

    /** German has no delay label of its own (English shows) but a longer panel title and lock label. */
    @Test
    @Config(qualifiers = "de-w640dp-h360dp-mdpi")
    fun `phone landscape shows the German delay label on one line, Reset clear of the lock`() =
        assertDelayLabelOnOneLine("Subtitle Delay", reset = "Reset", lock = "Player-Steuerung sperren")

    /** Bulgarian has the longest delay label (24 characters). */
    @Test
    @Config(qualifiers = "bg-w640dp-h360dp-mdpi")
    fun `phone landscape shows the Bulgarian delay label on one line, Reset clear of the lock`() =
        assertDelayLabelOnOneLine("Закъснение на субтитрите", reset = "Нулиране", lock = "Заключи контролите на плейъра")

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `on the cover the size control steps the cover's subtitle size only`() {
        show(orientation = null) { FixtureSubtitleModal() }
        compose.onNodeWithTag(SubtitleSizeControlTag, useUnmergedTree = true).performScrollTo()
        compose.onNodeWithText("Size on this screen (Cover)", useUnmergedTree = true).assertIsDisplayed()
        repeat(2) { compose.onNodeWithContentDescription(LARGER).performClick() }
        compose.waitForIdle()
        assertEquals(1.2f, SubtitleSizeByClass.scale(SubtitleSizeClass.COVER))
        assertEquals(1f, SubtitleSizeByClass.scale(SubtitleSizeClass.INNER))
        compose.onNodeWithText("120%", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the size control disables plus at 200 percent and minus at 50 percent`() {
        SubtitleSizeByClass.setScale(SubtitleSizeClass.COVER, 2f)
        show(orientation = null) { SubtitleSizeControl(SubtitleSizeClass.COVER) }
        compose.onNodeWithContentDescription(LARGER).assertIsNotEnabled()
        compose.onNodeWithContentDescription(SMALLER).assertIsEnabled()

        SubtitleSizeByClass.setScale(SubtitleSizeClass.COVER, 0.5f)
        compose.waitForIdle()
        compose.onNodeWithContentDescription(SMALLER).assertIsNotEnabled()
        compose.onNodeWithContentDescription(LARGER).assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the size control sits directly under Font Size`() {
        show(orientation = null) { FixtureSubtitleModal() }
        val size = compose.onNodeWithTag(SubtitleSizeControlTag, useUnmergedTree = true).performScrollTo()
        compose.waitForIdle()
        val title = compose.onNodeWithText("Font Size", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        // Font Size ends with its stepper, the buttons just below its title.
        val fontSizeBottom = compose.onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.boundsInRoot }
            .filter { it.top in title.bottom..title.bottom + 20f }
            .maxOf { it.bottom }
        val top = size.fetchSemanticsNode().boundsInRoot.top
        assertTrue(top >= fontSizeBottom && top - fontSizeBottom <= 16f, "Size starts at $top dp, Font Size ends at $fontSizeBottom dp")
    }

    /** At 640×360 (Style below the lists) the delay's [label] is on one line, not cut, and [reset] ends 8 dp before [lock]. */
    private fun assertDelayLabelOnOneLine(label: String, reset: String, lock: String) {
        show(orientation = null) {
            Box(Modifier.fillMaxSize()) {
                FixtureSubtitleModal()
                PlayerToolbar(
                    isLocked = false, onLockToggle = {}, onBack = {},
                    modifier = Modifier.align(Alignment.TopEnd).padding(horizontal = 20.dp).width(IntrinsicSize.Max),
                )
            }
        }
        val node = compose.onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes().minBy { it.boundsInRoot.top }
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        // Not hasVisualOverflow: the semantics layout spans the label's whole max width, so a short line reads as overflow.
        val layout = layouts.single()
        assertEquals(1, layout.lineCount, "the delay label wraps at ${node.boundsInRoot.width} dp")
        assertFalse(layout.isLineEllipsized(0), "the delay label is cut at ${node.boundsInRoot.width} dp")
        // Uncrowded: the label ends at least the title row's 16 dp gap before the stepper's "−".
        val value = compose.onNodeWithText("+0.000s", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val minus = compose.onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.boundsInRoot }.filter { it.center.y in value.top..value.bottom }.minBy { it.left }
        assertTrue(node.boundsInRoot.right <= minus.left - 16f, "the label ends at ${node.boundsInRoot.right} dp, − starts at ${minus.left} dp")
        val resetBounds = compose.onAllNodesWithText(reset).fetchSemanticsNodes().minBy { it.boundsInRoot.top }.boundsInRoot
        val lockBounds = compose.onNodeWithContentDescription(lock).fetchSemanticsNode().boundsInRoot
        assertTrue(resetBounds.right <= lockBounds.left - 8f, "Reset ends at ${resetBounds.right} dp, the lock starts at ${lockBounds.left} dp")
    }

    @AfterTest
    fun resetSubtitleSize() = SubtitleSizeByClass.setScale(SubtitleSizeClass.COVER, 1f)

    @Test
    fun `the rails stack only below the width of Languages and Subtitles side by side`() {
        assertEquals(618f, SubtitleTwoColumnsBelow.value)
        assertEquals(SubtitleColumnsLayout.STACKED, subtitleColumnsLayout(617.dp))
        assertEquals(SubtitleColumnsLayout.STYLE_BELOW, subtitleColumnsLayout(618.dp))
        assertEquals(SubtitleColumnsLayout.STYLE_BELOW, subtitleColumnsLayout(823.dp))
        assertEquals(SubtitleColumnsLayout.ROW, subtitleColumnsLayout(824.dp))
    }

    @Test
    @Config(qualifiers = "w824dp-h600dp-mdpi")
    fun `at the stacking width the rails stay in a row with every style control whole`() {
        assertEquals(824f, SubtitleColumnsStackBelow.value)
        show(orientation = null) { FixtureSubtitleModal() }
        val languages = compose.onNodeWithText("Languages", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val style = compose.onNodeWithText("Style", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(languages.top, style.top, "the Style rail is beside Languages")
        assertStyleControlsWhole(Rect(0f, 0f, 824f, 600f))
    }

    @Test
    @Config(qualifiers = "w900dp-h760dp-mdpi")
    fun `fold and pixel fold flat show only whole colour swatches in the Style rail`() {
        show(orientation = null) { FixtureSubtitleModal() }
        assertSwatchesWhole()
    }

    @Test
    @Config(qualifiers = "w900dp-h760dp-mdpi")
    fun `fold and pixel fold flat fade the end of the swatch rows, as more colours follow`() {
        show(orientation = null) { FixtureSubtitleModal() }
        val rows = compose.onAllNodes(swatch, useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { it.parent }
            .distinctBy { it.id }
        assertTrue(rows.isNotEmpty(), "no swatch row")
        rows.forEach { row ->
            assertEquals(ScrollEndFadeTag, row.config.getOrNull(SemanticsProperties.TestTag), "the row has no end fade")
            val range = row.config[SemanticsProperties.HorizontalScrollAxisRange]
            assertTrue(range.value() < range.maxValue(), "the row does not overflow, so it should not fade")
        }
    }

    @Test
    @Config(qualifiers = "w841dp-h673dp-mdpi")
    fun `portrait medium rotated shows only whole colour swatches in the Style rail`() {
        show(orientation = null) { FixtureSubtitleModal() }
        assertSwatchesWhole()
    }

    /**
     * The rails are in a row, and every colour swatch is either whole or entirely scrolled out of the Style rail,
     * with no cut swatch or sliver at its end (r011 T6).
     */
    private fun assertSwatchesWhole() {
        // Size on this screen sits under Font Size, so the first colour row may start below the Style rail's end:
        // scroll the rail until that row's bottom is in view.
        val rail = compose.onAllNodes(scrollsVertically and hasAnyDescendant(swatch), useUnmergedTree = true)
            .fetchSemanticsNodes().minBy { it.size.height }
        val firstSwatch = compose.onAllNodes(swatch, useUnmergedTree = true).fetchSemanticsNodes().first()
        val below = firstSwatch.positionInRoot.y + firstSwatch.size.height - rail.boundsInRoot.bottom
        if (below > 0f) {
            compose.onNode(SemanticsMatcher("the Style rail") { it.id == rail.id }, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, below) }
            compose.waitForIdle()
        }
        val languages = compose.onNodeWithText("Languages", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val style = compose.onNodeWithText("Style", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(languages.top, style.top, "the Style rail is beside Languages")

        // Rows below the Style rail's viewport are empty; every row has the rail's width, so the rows in view tell.
        val rows = compose.onAllNodes(swatch, useUnmergedTree = true).fetchSemanticsNodes()
            .groupBy { it.config[SemanticsProperties.ContentDescription].first().substringBefore(" #") }
            .mapValues { (_, swatches) -> swatches.map { it.boundsInRoot.width to it.size.width.toFloat() } }
        val inView = rows.filterValues { row -> row.any { (visible, _) -> visible > 0f } }
        assertTrue(inView.isNotEmpty(), "the Style rail shows the swatch rows ${inView.keys} of ${rows.keys}")
        inView.forEach { (title, row) ->
            assertTrue(row.count { (visible, full) -> visible == full } >= 5, "$title shows $row")
        }
        rows.forEach { (title, row) ->
            row.forEach { (visible, full) ->
                assertTrue(visible == 0f || visible == full, "a $title swatch is cut to $visible of $full px: $row")
            }
        }
    }

    /**
     * On a short landscape window, Languages and Subtitles sit side by side. Before any scroll, "None", English (the
     * language and its track) and the Subtitle Delay −, value and + are whole (r011 showed them). The Style rail
     * follows below the lists, and its font control scrolls in whole.
     */
    private fun assertShortLandscapeLayout(pane: Rect) {
        val languages = compose.onNodeWithText("Languages", useUnmergedTree = true).fetchSemanticsNode()
        val subtitles = compose.onAllNodesWithText("Subtitles", useUnmergedTree = true)[1].fetchSemanticsNode()
        assertEquals(languages.boundsInRoot.top, subtitles.boundsInRoot.top, "the Subtitles rail is beside Languages")
        assertTrue(subtitles.boundsInRoot.left > languages.boundsInRoot.right, "Subtitles is right of Languages")
        assertWhole(compose.onNodeWithText("None", useUnmergedTree = true).fetchSemanticsNode(), pane)
        compose.onAllNodesWithText("English", useUnmergedTree = true).fetchSemanticsNodes().forEach { assertWhole(it, pane) }
        val value = compose.onNodeWithText("+0.000s", useUnmergedTree = true).fetchSemanticsNode()
        assertWhole(value, pane)
        val valueY = value.positionInRoot.y + value.size.height / 2
        val (minus, plus) = compose.onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
            .filter { valueY in it.positionInRoot.y..it.positionInRoot.y + it.size.height }
            .sortedBy { it.positionInRoot.x }
            .partition { it.positionInRoot.x < value.positionInRoot.x }
            .let { (before, after) -> before.last() to after.first() }
        assertWhole(minus, pane)
        assertWhole(plus, pane)
        val style = compose.onNodeWithText("Style", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(style.positionInRoot.y > languages.boundsInRoot.bottom, "the Style rail is below the lists")
        assertStyleControlsWhole(pane)
    }

    /** Stacked under 14 languages, the Subtitles rail title is in view below the list, and "None" is not cut. */
    private fun assertLongLanguageListLeavesRoom(pane: Rect) {
        val railTitle = compose.onAllNodesWithText("Subtitles", useUnmergedTree = true)[1] // [0] is the panel's
        assertWhole(railTitle.fetchSemanticsNode(), pane)
        val languages = hasScrollToIndexAction() and hasTestTag(ScrollEndFadeTag) and hasAnyDescendant(hasText("None"))
        val list = compose.onNode(languages, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val none = compose.onNodeWithText("None", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(none.positionInRoot.y >= list.top, "None starts at ${none.positionInRoot.y}, above the list top ${list.top}")
    }

    /** The Subtitle Delay "+" and the Font row with its "›" scroll into [pane] whole: nothing clips them. */
    private fun assertStyleControlsWhole(pane: Rect) {
        val value = compose.onNodeWithText("+0.000s", useUnmergedTree = true).fetchSemanticsNode()
        val valueY = value.positionInRoot.y + value.size.height / 2
        val plusId = compose.onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes().first {
            valueY in it.positionInRoot.y..it.positionInRoot.y + it.size.height && it.positionInRoot.x > value.positionInRoot.x
        }.id
        val plus = compose.onNode(SemanticsMatcher("the delay +") { it.id == plusId }, useUnmergedTree = true)
        // Beside the panel's title (Style below the lists), the delay does not scroll.
        if (hasAnyAncestor(hasScrollAction()).matches(plus.fetchSemanticsNode())) plus.performScrollTo()
        compose.waitForIdle()
        assertEquals(40, plus.fetchSemanticsNode().size.width, "the delay + is narrowed")
        assertWhole(plus.fetchSemanticsNode(), pane)

        // Unmerged, like the delay: the panel's dismiss scrim merges the scroll column into itself.
        val font = compose.onNode(hasClickAction() and hasAnyChild(hasText("Default")), useUnmergedTree = true)
        font.performScrollTo()
        compose.waitForIdle()
        assertWhole(font.fetchSemanticsNode(), pane)
    }

    /** [node] lies in [pane] and is drawn whole: its bounds clipped by every scroll viewport equal its full size. */
    private fun assertWhole(node: SemanticsNode, pane: Rect) {
        val clipped = node.boundsInRoot
        val full = Rect(node.positionInRoot, node.size.toSize())
        assertTrue(pane.contains(full.topLeft) && pane.contains(full.bottomRight - Offset(1f, 1f)), "$full is outside $pane")
        assertEquals(full.size, clipped.size, "$node is cut to $clipped")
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

    /** Shows [modal] in the player's modal pane, with a bent hinge along [orientation], or none when it is null. */
    private fun show(orientation: Orientation?, modal: @Composable () -> Unit) {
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
        val features = listOfNotNull(
            orientation?.let { FoldingFeature(compose.activity, size = 20, state = State.HALF_OPENED, orientation = it) },
        )
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(features))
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
        const val LARGER = "Larger subtitles"
        const val SMALLER = "Smaller subtitles"
        val hasTextValue = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
        val scrollsVertically = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        val swatch = SemanticsMatcher("a colour swatch") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { " #" in it }
        }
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

private val ShortSubtitleTracks = listOf(
    SubtitleTrack(index = 0, id = "s0", label = "English", language = "en", isSelected = true),
    SubtitleTrack(index = 1, id = "s1", label = "English SDH", language = "en"),
    SubtitleTrack(index = 2, id = "s2", label = "Deutsch", language = "de"),
)

/** A release with 14 subtitle languages (r011 T2), English selected. */
private val LongSubtitleTracks = listOf("en", "de", "es", "fr", "it", "pt", "nl", "sv", "da", "fi", "pl", "cs", "ja", "ko")
    .mapIndexed { index, language ->
        SubtitleTrack(index = index, id = "l$index", label = "Track ${index + 1}", language = language, isSelected = index == 0)
    }

@Composable
private fun FixtureSubtitleModal(tracks: List<SubtitleTrack> = ShortSubtitleTracks) = SubtitleModal(
    visible = true,
    subtitleTracks = tracks,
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
