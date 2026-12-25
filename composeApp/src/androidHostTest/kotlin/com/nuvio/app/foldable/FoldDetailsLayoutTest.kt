package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.NuvioBackButton
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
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
        show(hero = { Box(it.fillMaxWidth().height(2000.dp).testTag(HERO)) })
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

    @Test
    fun `the first section lines up with the back arrow beside the hero`() {
        compose.setContent {
            ProvideFoldPosture {
                FoldDetailsLayout(
                    onBackdrop = false,
                    // Placed as MetaDetailsScreen's header overlay places it, with no status bar.
                    hero = { NuvioBackButton(onClick = {}, modifier = Modifier.padding(start = 12.dp, top = 8.dp), contentDescription = BACK) },
                    fallbackStartWidth = 378.dp,
                ) {
                    Column {
                        Spacer(Modifier.height(detailsSectionsTopGap(screenTopInset = 0.dp)))
                        Box(Modifier.fillMaxWidth().height(40.dp).testTag(SECTIONS))
                    }
                }
            }
        }
        compose.waitForIdle()

        val arrowTop = compose.onNodeWithContentDescription(BACK, useUnmergedTree = true).getUnclippedBoundsInRoot().top
        val sectionTop = compose.onNodeWithTag(SECTIONS).getUnclippedBoundsInRoot().top
        // r003 inset: the section starts 2 dp above the icon box, so its heading text reads level with the arrow.
        assertTrue(abs((sectionTop - arrowTop).value) <= 2f, "Section top $sectionTop, arrow top $arrowTop")
    }

    private fun show(hero: (@Composable (Modifier) -> Unit)?) {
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
                    val hero: @Composable (Modifier) -> Unit = { Box(it.fillMaxSize().testTag(HERO)) }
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
        const val BACK = "back"
    }
}
