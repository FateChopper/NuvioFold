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
    fun `the pitch keeps whole-px cards within 10 percent, or 20 when it must, and the gap at least the minimum`() {
        assertEquals(RowPitch(cardWidth = 138f, spacing = 32f / 1.5f), hingeAlignedPitch(308f, baseWidth = 126f, minSpacing = 20f))
        assertEquals(
            RowPitch(cardWidth = 151f, spacing = 24f),
            hingeAlignedPitch(338f, baseWidth = 126f, minSpacing = 20f),
            "No ±10 % pitch keeps the gap within 2× the minimum, so ±20 % is used",
        )
        assertNull(hingeAlignedPitch(60f, baseWidth = 126f, minSpacing = 20f), "No card fits before the hinge")
    }

    @Test
    fun `of the pitches that fit, the larger card wins`() {
        // Within ±20 %, two cards of 151 (gap 35.3) or three of 101 (gap 20.8) fit; the row takes two.
        assertEquals(151f, hingeAlignedPitch(355f, baseWidth = 126f, minSpacing = 20f)?.cardWidth)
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

    /** Every card keeps [HingeClearance] clear on each side of the hinge. */
    private fun assertCardsClearOfHinge() {
        val cards = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }
        assertTrue(cards.size > 3, "Cards are on screen")
        val clearance = HingeClearance.value
        val tooClose = cards.filter { it.crossesX(HINGE_X - clearance, HINGE_X + clearance) }
        assertTrue(tooClose.isEmpty(), "Cards within $clearance dp of the hinge: $tooClose")
    }

    private fun Rect.crossesX(from: Float, to: Float) = left < to && right > from

    private companion object {
        const val HINGE_X = 420f
    }
}
