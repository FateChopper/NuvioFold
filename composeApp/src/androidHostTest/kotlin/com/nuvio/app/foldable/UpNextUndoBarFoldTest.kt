package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.storage.PlatformLocalAccountDataCleaner
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * N5: the undo bar stays off a bent hinge, on a Z Fold inner screen at 1x with a 20 px half-opened hinge: x = 410–430
 * dp in book (840 × 900 dp), y = 410–430 dp in tabletop (900 × 840 dp).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpNextUndoBarFoldTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        FoldProfileStorage.initialize(context)
        PlatformLocalAccountDataCleaner.initialize(context)
        ProfileRepository.selectProfile(1)
    }

    @AfterTest
    fun reset() {
        PlatformLocalAccountDataCleaner.wipe()
        UpNextHideRepository.clearLocalState()
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `book keeps the undo bar in the end pane`() {
        val bounds = showBar(Orientation.VERTICAL)
        assertTrue(bounds.all { it.first >= 430f + HingeClearance.value && it.second <= 840f }, "bar at $bounds")
    }

    @Test
    @Config(qualifiers = "w900dp-h840dp-mdpi")
    fun `tabletop keeps the undo bar below the hinge`() {
        val bounds = showBar(Orientation.HORIZONTAL)
        assertTrue(bounds.all { it.third >= 430f }, "bar at $bounds")
    }

    /** The left, right and top (dp) of the bar's message and Undo button. */
    private fun showBar(orientation: Orientation): List<Triple<Float, Float, Float>> {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                ProvideFoldPosture {
                    Box(Modifier.fillMaxSize()) {
                        UpNextUndoBar(bottomBarHeight = 0.dp, modifier = Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
        val feature = FoldingFeature(compose.activity, size = 20, state = State.HALF_OPENED, orientation = orientation)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        UpNextHideRepository.dropShow(Show)
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()
        return listOf("Show is dropped until you watch it again.", "Undo").map { text ->
            val box = compose.onNodeWithText(text).getUnclippedBoundsInRoot()
            Triple(box.left.value, box.right.value, box.top.value)
        }
    }

    private companion object {
        val Show = ContinueWatchingItem(
            parentMetaId = "tt1", parentMetaType = "series", videoId = "tt1:1:2", title = "Show", subtitle = "",
            imageUrl = null, seasonNumber = 1, episodeNumber = 2, isNextUp = true,
            resumePositionMs = 0L, durationMs = 0L, progressFraction = 0f,
        )
    }
}
