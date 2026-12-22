package com.nuvio.app.features.home.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.foldable.FoldNavigationRail
import com.nuvio.app.foldable.ProvideFoldPosture
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Windows at 1x density with a 20 px tabletop hinge across their middle (y = 440–460 dp on an 840 × 900 window). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TabletopHomeTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w900dp-h840dp-mdpi")
    fun `on a Z Fold inner screen the hero ends at the hinge and the rows start below it`() {
        showTabletopHome()

        assertPanes(hingeTop = 410.dp, hingeBottom = 430.dp)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-mdpi")
    fun `on a Flip the mobile hero ends at the hinge and the rows start below it`() {
        showTabletopHome()

        assertPanes(hingeTop = 447.5.dp, hingeBottom = 467.5.dp)
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the classic rail drops below the hinge and leaves the hero uncovered`() {
        var railShown by mutableStateOf(true)
        showTabletopHome {
            if (railShown) {
                FoldNavigationRail(
                    items = listOf(FloatingNavigationItem(selected = true, onClick = {}, icon = Icons.Filled.Home, label = HOME)),
                    classic = true,
                    glowEnabled = false,
                    hazeState = null,
                )
            }
        }
        val railItem = compose.onNodeWithContentDescription(HOME).getUnclippedBoundsInRoot()
        val title = compose.onAllNodesWithText(items.first().name).onFirst().getUnclippedBoundsInRoot()
        assertTrue(railItem.top >= 460.dp, "The rail starts below the hinge, at ${railItem.top}")
        assertTrue(title.left < railItem.right, "The title starts within the rail's width, at ${title.left}")

        compose.mainClock.autoAdvance = false
        val withRail = compose.onRoot().captureToImage().toPixelMap()
        railShown = false
        compose.mainClock.advanceTimeByFrame()
        val withoutRail = compose.onRoot().captureToImage().toPixelMap()
        val railRight = railItem.right.value.roundToInt()
        val changed = (0 until 440).sumOf { y -> (0 until railRight).count { x -> withRail[x, y] != withoutRail[x, y] } }
        assertEquals(0, changed, "Pixels of the hero pane that the classic rail covers")
    }

    /** r007 CR #4: a pane too short for the genre drops "Movie", and a wider one (book → flat) brings it back. */
    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the type label comes back when the meta row widens`() {
        var width by mutableStateOf(220.dp)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(width)) {
                    HomeHeroMetaRows(item = MetaRowItem, isTablet = true, showImdbRating = true, showMdbListRatings = false)
                }
            }
        }
        compose.onNodeWithText(MOVIE).assertIsNotDisplayed()

        width = 600.dp
        compose.waitForIdle()
        compose.onNodeWithText(MOVIE).assertIsDisplayed()
    }

    private fun assertPanes(hingeTop: Dp, hingeBottom: Dp) {
        val hero = compose.onNodeWithTag(HERO).getUnclippedBoundsInRoot()
        val firstRow = compose.onNodeWithTag(FIRST_ROW).getUnclippedBoundsInRoot()
        assertEquals(0.dp, hero.top)
        assertTrue(hero.bottom <= hingeTop + 0.5.dp, "Hero bottom ${hero.bottom}, hinge top $hingeTop")
        assertTrue(hero.bottom >= hingeTop - 0.5.dp, "The hero fills the top pane")
        assertTrue(firstRow.top >= hingeBottom - 0.5.dp, "First row top ${firstRow.top}, hinge bottom $hingeBottom")
    }

    private fun showTabletopHome(rail: @Composable BoxScope.() -> Unit = {}) {
        compose.setContent {
            MaterialTheme {
                ProvideFoldPosture {
                    Box {
                        HomePostureLayout(
                            heroInTopPane = true,
                            hero = { fillPane ->
                                HomeHeroSection(items = items, modifier = Modifier.testTag(HERO), fillPane = fillPane)
                            },
                            rows = { heroSlot ->
                                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    item { heroSlot() }
                                    item { Box(Modifier.fillMaxWidth().height(200.dp).testTag(FIRST_ROW)) }
                                }
                            },
                        )
                        rail()
                    }
                }
            }
        }
        val feature = FoldingFeature(compose.activity, size = 20, state = State.HALF_OPENED, orientation = Orientation.HORIZONTAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }

    private companion object {
        const val HERO = "hero"
        const val FIRST_ROW = "firstRow"
        const val HOME = "Home"
        const val MOVIE = "Movie"
        val items = List(3) { MetaPreview(id = "hero-$it", type = "movie", name = "Hero $it") }
        val MetaRowItem = MetaPreview(
            id = "meta-row",
            type = "movie",
            name = "Hinge of Dawn",
            genres = listOf("Action Adventure"),
            runtime = "101 min",
            releaseInfo = "2020",
            imdbRating = "6.6",
        )
    }
}
