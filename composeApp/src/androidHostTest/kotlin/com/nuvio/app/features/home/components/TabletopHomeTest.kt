package com.nuvio.app.features.home.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.foldable.ProvideFoldPosture
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Windows at 1x density with a 20 px tabletop hinge across their middle. */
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

    private fun assertPanes(hingeTop: Dp, hingeBottom: Dp) {
        val hero = compose.onNodeWithTag(HERO).getUnclippedBoundsInRoot()
        val firstRow = compose.onNodeWithTag(FIRST_ROW).getUnclippedBoundsInRoot()
        assertEquals(0.dp, hero.top)
        assertTrue(hero.bottom <= hingeTop + 0.5.dp, "Hero bottom ${hero.bottom}, hinge top $hingeTop")
        assertTrue(hero.bottom >= hingeTop - 0.5.dp, "The hero fills the top pane")
        assertTrue(firstRow.top >= hingeBottom - 0.5.dp, "First row top ${firstRow.top}, hinge bottom $hingeBottom")
    }

    private fun showTabletopHome() {
        compose.setContent {
            MaterialTheme {
                ProvideFoldPosture {
                    HomeTabletopLayout(
                        hero = { paneHeight ->
                            HomeHeroSection(items = items, modifier = Modifier.testTag(HERO), paneHeight = paneHeight)
                        },
                        rows = {
                            LazyColumn(Modifier.fillMaxSize()) {
                                item { Box(Modifier.fillMaxWidth().height(200.dp).testTag(FIRST_ROW)) }
                            }
                        },
                    )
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
        val items = List(3) { MetaPreview(id = "hero-$it", type = "movie", name = "Hero $it") }
    }
}
