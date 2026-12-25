package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomeCatalogRowSection
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An 840 × 900 dp window at 1x density, a book hinge at x = 420 dp and a row starting after an 88 dp rail. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class HingeRowTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `at scroll 0 a gap sits on the hinge`() {
        showRow()

        assertCardsClearOfHinge()
    }

    @Test
    fun `a flung row comes to rest with a gap on the hinge`() {
        showRow()
        val row = compose.onNode(hasScrollToIndexAction())
        row.performScrollToIndex(5)
        row.performTouchInput { swipeLeft(startX = right * 0.9f, endX = right * 0.6f, durationMillis = 120) }
        compose.waitForIdle()

        assertCardsClearOfHinge()
    }

    @Test
    @Config(qualifiers = "w900dp-h760dp-mdpi")
    fun `on a Pixel Fold the hinge gap is just as wide`() {
        showRow()

        assertCardsClearOfHinge(hingeX = 450f)
    }

    @Test
    fun `the card width takes the slack and the start shift the rounding`() {
        assertEquals(RowPitch(cardWidth = 136, spacing = 24, startShift = 0), hingeAlignedPitch(308f, 126f, spacing = 24))
        assertEquals(
            RowPitch(cardWidth = 151, spacing = 24, startShift = 0),
            hingeAlignedPitch(338f, 126f, spacing = 24),
            "Two cards 20 % wider beat three 26 % narrower",
        )
        assertEquals(RowPitch(cardWidth = 104, spacing = 24, startShift = -1), hingeAlignedPitch(371f, 126f, spacing = 24))
        assertNull(hingeAlignedPitch(60f, 126f, spacing = 24), "No card fits before the hinge")
    }

    private fun showRow() {
        val section = HomeCatalogSection(
            key = "row",
            title = "Popular",
            subtitle = "",
            addonName = "",
            target = CatalogTarget.Addon(manifestUrl = "", contentType = "movie", catalogId = "popular"),
            items = List(20) { MetaPreview(id = "m$it", type = "movie", name = "Movie $it") },
        )
        compose.setContent {
            ProvideFoldPosture {
                Box(Modifier.padding(start = 88.dp)) {
                    HomeCatalogRowSection(section = section, sectionPadding = 24.dp, onPosterClick = {})
                }
            }
        }
        val hinge = FoldingFeature(compose.activity, state = State.HALF_OPENED, orientation = Orientation.VERTICAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(hinge)))
        compose.waitForIdle()
    }

    /** The cards either side of the hinge rest [HingeClearance] from it, to within half a dp. */
    private fun assertCardsClearOfHinge(hingeX: Float = 420f) {
        val cards = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }
        assertTrue(cards.size > 3, "Cards are on screen")
        assertTrue(cards.none { it.crossesX(hingeX, hingeX) }, "A card crosses the hinge: $cards")
        val before = hingeX - cards.filter { it.right <= hingeX }.maxOf { it.right }
        val after = cards.filter { it.left >= hingeX }.minOf { it.left } - hingeX
        assertEquals(HingeClearance.value, before, 0.5f, "Gap before the hinge")
        assertEquals(HingeClearance.value, after, 0.5f, "Gap after the hinge")
    }

    private fun Rect.crossesX(from: Float, to: Float) = left < to && right > from
}
