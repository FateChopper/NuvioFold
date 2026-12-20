package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A Z Fold inner screen in tabletop: 900 × 840 dp at 1x density, with a 20 px hinge across y = 410–430 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w900dp-h840dp-mdpi")
class TabletopDetailsTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `tabletop puts the hero above the hinge and the sections below it`() {
        showDetails(heroHeight = 300.dp)
        publishTabletop()

        val hero = compose.onNodeWithTag(HERO).getUnclippedBoundsInRoot()
        assertEquals(0.dp, hero.left)
        assertEquals(410.dp, hero.bottom, "The hero fills the top pane, down to the hinge")
        assertTrue(compose.onNodeWithTag(FIRST_SECTION).getUnclippedBoundsInRoot().top >= 430.dp)
    }

    @Test
    fun `a hero taller than the top pane scrolls in it instead of crossing the hinge`() {
        showDetails(heroHeight = 600.dp)
        publishTabletop()

        assertEquals(410.dp, compose.onNodeWithTag(HERO).getBoundsInRoot().bottom, "The hero is clipped at its pane")
        assertTrue(compose.onNodeWithTag(FIRST_SECTION).getUnclippedBoundsInRoot().top >= 430.dp)
    }

    @Test
    fun `a flat horizontal crease keeps the side by side panes`() {
        showDetails(heroHeight = 300.dp)
        val feature = FoldingFeature(compose.activity, size = 20, state = State.FLAT, orientation = Orientation.HORIZONTAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()

        assertEquals(405.dp, compose.onNodeWithTag(FIRST_SECTION).getUnclippedBoundsInRoot().left)
    }

    /** Picks the hero's pane the way MetaDetailsScreen does. */
    private fun showDetails(heroHeight: Dp) {
        compose.setContent {
            ProvideFoldPosture {
                BoxWithConstraints {
                    val hero: @Composable (Modifier) -> Unit = { Box(it.fillMaxWidth().height(heroHeight).testTag(HERO)) }
                    FoldDetailsLayout(
                        onBackdrop = false,
                        hero = hero.takeIf { detailsHeroHasOwnPane(maxWidth) },
                        fallbackStartWidth = maxWidth * DetailsHeroPaneFraction,
                    ) {
                        LazyColumn(Modifier.fillMaxSize()) {
                            item { Box(Modifier.fillMaxWidth().height(80.dp).testTag(FIRST_SECTION)) }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun publishTabletop() {
        val feature = FoldingFeature(compose.activity, size = 20, state = State.HALF_OPENED, orientation = Orientation.HORIZONTAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }

    private companion object {
        const val HERO = "hero"
        const val FIRST_SECTION = "firstSection"
    }
}
