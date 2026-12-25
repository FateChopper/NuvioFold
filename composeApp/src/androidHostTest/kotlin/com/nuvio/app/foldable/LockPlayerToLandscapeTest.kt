package com.nuvio.app.foldable

import android.app.Application
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.window.layout.FoldingFeature.Orientation.Companion.HORIZONTAL
import androidx.window.layout.FoldingFeature.State
import androidx.window.layout.FoldingFeature.State.Companion.FLAT
import androidx.window.layout.FoldingFeature.State.Companion.HALF_OPENED
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.OrientationTrackingActivity
import com.nuvio.app.features.player.LockPlayerToLandscape
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [OrientationTrackingActivity::class])
class LockPlayerToLandscapeTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @BeforeTest
    fun clearRequests() {
        OrientationTrackingActivity.requests.clear()
    }

    @Test
    fun `half-opened follows the sensor and posture changes swap the lock without releasing it`() {
        var playerShown by mutableStateOf(true)
        compose.setContent {
            ProvideFoldPosture {
                if (playerShown) LockPlayerToLandscape()
            }
        }
        compose.waitForIdle()
        assertEquals(listOf(SCREEN_ORIENTATION_SENSOR_LANDSCAPE), OrientationTrackingActivity.requests)

        publishFold(HALF_OPENED)
        assertEquals(SCREEN_ORIENTATION_SENSOR, OrientationTrackingActivity.requests.last())

        publishFold(FLAT)
        assertEquals(
            listOf(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, SCREEN_ORIENTATION_SENSOR, SCREEN_ORIENTATION_SENSOR_LANDSCAPE),
            OrientationTrackingActivity.requests,
        )

        playerShown = false
        compose.waitForIdle()
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, OrientationTrackingActivity.requests.last())
    }

    private fun publishFold(state: State) {
        val feature = FoldingFeature(compose.activity, state = state, orientation = HORIZONTAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }
}
