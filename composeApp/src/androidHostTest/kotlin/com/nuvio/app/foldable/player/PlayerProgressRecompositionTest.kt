package com.nuvio.app.foldable.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.PlayerControlsShell
import com.nuvio.app.features.player.PlayerLayoutMetrics
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerResizeMode
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(InternalComposeTracingApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h380dp-mdpi")
class PlayerProgressRecompositionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a progress tick recomposes the time and the bar only`() {
        val position = mutableLongStateOf(61_000L)
        compose.setContent {
            NuvioTheme {
                PlayerControlsShell(
                    title = "Title",
                    streamTitle = "Stream",
                    providerName = "Provider",
                    seasonNumber = 1,
                    episodeNumber = 1,
                    episodeTitle = null,
                    playbackSnapshot = PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, durationMs = 600_000L),
                    displayedPositionMs = { position.longValue },
                    metrics = PlayerLayoutMetrics.fromWidth(840.dp),
                    resizeMode = PlayerResizeMode.Fit,
                    isLocked = false,
                    onLockToggle = {},
                    onBack = {},
                    onTogglePlayback = {},
                    onSeekBack = {},
                    onSeekForward = {},
                    onResizeModeClick = {},
                    onSpeedClick = {},
                    onSubtitleClick = {},
                    onAudioClick = {},
                    onScrubChange = {},
                    onScrubFinished = {},
                    horizontalSafePadding = 0.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        compose.onNodeWithText("01:01").assertIsDisplayed()

        val traced = mutableListOf<String>()
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                traced += info
            }
            override fun traceEventEnd() = Unit
        })
        try {
            position.longValue = 62_000L
            compose.waitForIdle()
        } finally {
            Composer.setTracer(null)
        }
        compose.onNodeWithText("01:02").assertIsDisplayed()

        val ours = traced.filter { it.startsWith("com.nuvio.app") }.map { it.substringBefore(" (").substringAfterLast('.').replace("<anonymous>", it.substringAfter(" (").substringBefore(':')) }.toSet()
        assertTrue(ours.isNotEmpty(), "Nothing was traced")
        assertEquals(emptySet(), ours - setOf("FoldElapsedTime", "FoldTotalTime", "FoldTimeText", "PlayerTimeline", "PlayerTimeline.kt", "PlayerChapterTitle", "<get-nuvioTypeScale>"))
    }
}
