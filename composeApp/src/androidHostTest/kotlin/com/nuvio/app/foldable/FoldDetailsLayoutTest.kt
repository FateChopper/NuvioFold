package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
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
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An 840 × 900 dp window at 1x density; a 20 px window-testing hinge spans x = 410–430 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class FoldDetailsLayoutTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `without a hero the sections fill the width`() {
        show(hero = null)

        val sections = compose.onNodeWithTag(SECTIONS).getUnclippedBoundsInRoot()
        assertEquals(0.dp, sections.left)
        assertEquals(840.dp, sections.right)
    }

    @Test
    fun `a book hinge splits the hero from the sections`() {
        show(hero = { Box(Modifier.fillMaxWidth().height(2000.dp).testTag(HERO)) })
        val feature = FoldingFeature(compose.activity, size = 20, state = State.HALF_OPENED, orientation = Orientation.VERTICAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()

        val hero = compose.onNodeWithTag(HERO).getUnclippedBoundsInRoot()
        val sections = compose.onNodeWithTag(SECTIONS).getUnclippedBoundsInRoot()
        assertEquals(410.dp, hero.right)
        assertEquals(430.dp, sections.left)
        assertEquals(900.dp, sections.bottom, "A hero taller than the window scrolls in its own pane")
    }

    @Test
    fun `an expanded window without a hinge gives the hero its own pane`() {
        showAsScreen()

        assertEquals(378.dp, compose.onNodeWithTag(SECTIONS).getUnclippedBoundsInRoot().left)
    }

    @Test
    @Config(qualifiers = "w673dp-h841dp-mdpi")
    fun `a medium window without a hinge keeps one column`() {
        showAsScreen()

        compose.onNodeWithTag(HERO).assertDoesNotExist()
        assertEquals(0.dp, compose.onNodeWithTag(SECTIONS).getUnclippedBoundsInRoot().left)
    }

    @Test
    @Config(qualifiers = "w673dp-h841dp-mdpi")
    fun `a medium window split by a hinge gives the hero its own pane`() {
        showAsScreen()
        val feature = FoldingFeature(compose.activity, size = 20, state = State.FLAT, orientation = Orientation.VERTICAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()

        val hero = compose.onNodeWithTag(HERO).getUnclippedBoundsInRoot()
        val sections = compose.onNodeWithTag(SECTIONS).getUnclippedBoundsInRoot()
        assertTrue(hero.right < sections.left, "The hinge separates the panes")
    }

    private fun show(hero: (@Composable () -> Unit)?) {
        compose.setContent {
            ProvideFoldPosture {
                FoldDetailsLayout(onBackdrop = false, hero = hero, fallbackStartWidth = 378.dp) {
                    Box(Modifier.fillMaxSize().testTag(SECTIONS))
                }
            }
        }
        compose.waitForIdle()
    }

    /** Picks the hero's pane the way MetaDetailsScreen does. */
    private fun showAsScreen() {
        compose.setContent {
            ProvideFoldPosture {
                BoxWithConstraints {
                    val hero: @Composable () -> Unit = { Box(Modifier.fillMaxSize().testTag(HERO)) }
                    FoldDetailsLayout(
                        onBackdrop = false,
                        hero = hero.takeIf { detailsHeroHasOwnPane(maxWidth) },
                        fallbackStartWidth = maxWidth * DetailsHeroPaneFraction,
                    ) {
                        Box(Modifier.fillMaxSize().testTag(SECTIONS))
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private companion object {
        const val HERO = "hero"
        const val SECTIONS = "sections"
    }
}
