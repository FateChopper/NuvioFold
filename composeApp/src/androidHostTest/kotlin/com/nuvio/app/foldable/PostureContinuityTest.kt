package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.features.home.components.HomeHeroPlace
import com.nuvio.app.features.home.components.HomePostureLayout
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Folding into tabletop and back moves Home's and Details' panes instead of recreating them. An 840 × 900 dp window at
 * 1x density, with a 20 px window-testing hinge across its middle.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class PostureContinuityTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var heroesCreated = 0
    private lateinit var heroPager: PagerState
    private lateinit var list: LazyListState

    @Test
    fun `home keeps the hero page and the list scroll`() {
        show {
            val flatList = rememberLazyListState()
            val tabletopList = rememberLazyListState()
            HomePostureLayout(
                place = if (LocalFold.current != null) HomeHeroPlace.TopPane else HomeHeroPlace.InRows,
                width = 840.dp,
                hero = { Hero() },
                rows = { heroSlot ->
                    val state = if (LocalFold.current != null) tabletopList else flatList
                    SideEffect { list = state }
                    Rows(state) { item(key = "hero") { heroSlot() } }
                },
            )
        }
        assertSurvivesTabletop(scrollBy = 100f)
    }

    @Test
    fun `details keep the hero page and the sections scroll`() {
        show {
            val sections = rememberLazyListState()
            SideEffect { list = sections }
            FoldDetailsLayout(
                onBackdrop = false,
                hero = { Hero() },
                fallbackStartWidth = 378.dp,
                sections = { Rows(sections) },
            )
        }
        assertSurvivesTabletop(scrollBy = 1_000f)
    }

    private fun assertSurvivesTabletop(scrollBy: Float) {
        compose.runOnIdle {
            runBlocking {
                heroPager.scrollToPage(3)
                list.scrollBy(scrollBy)
            }
        }
        compose.waitForIdle()
        val position = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset

        publish(State.HALF_OPENED)
        publish(State.FLAT)

        assertEquals(3, heroPager.currentPage)
        assertEquals(position, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
        assertEquals(1, heroesCreated, "The hero is moved, never recreated")
    }

    @Composable
    private fun Hero() {
        remember { ++heroesCreated }
        val pager = rememberPagerState { 5 }
        SideEffect { heroPager = pager }
        HorizontalPager(pager, Modifier.fillMaxWidth().height(300.dp)) {
            Box(Modifier.fillMaxSize())
        }
    }

    @Composable
    private fun Rows(state: LazyListState, header: LazyListScope.() -> Unit = {}) {
        LazyColumn(Modifier.fillMaxSize(), state = state, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            header()
            items(40, key = { it }) { Box(Modifier.fillMaxWidth().height(120.dp)) }
        }
    }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { ProvideFoldPosture(content = content) }
        publish(State.FLAT)
    }

    private fun publish(state: State) {
        val feature = FoldingFeature(compose.activity, size = 20, state = state, orientation = Orientation.HORIZONTAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }
}
