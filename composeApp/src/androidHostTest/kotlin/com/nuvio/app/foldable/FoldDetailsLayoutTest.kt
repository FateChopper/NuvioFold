package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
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

    private companion object {
        const val HERO = "hero"
        const val SECTIONS = "sections"
    }
}
