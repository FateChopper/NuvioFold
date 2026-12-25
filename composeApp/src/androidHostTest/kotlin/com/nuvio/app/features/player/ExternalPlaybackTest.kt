package com.nuvio.app.features.player

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ExternalPlaybackTest {
    @get:Rule
    val compose = createComposeRule()

    private var installed = true
    private var requestCode = 0
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            if (!installed) throw ActivityNotFoundException()
            this@ExternalPlaybackTest.requestCode = requestCode
        }
    }
    private val activity = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private lateinit var launch: (ExternalPlayerIntentResult.Success) -> Boolean

    @Before
    fun show() {
        activity.lifecycle.currentState = Lifecycle.State.RESUMED
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner, LocalLifecycleOwner provides activity) {
                launch = rememberExternalPlayerLauncher {}
            }
        }
        compose.waitForIdle()
    }

    @After
    fun end() = ExternalPlayback.end()

    private fun open() = compose.runOnUiThread { launch(ExternalPlayerIntentResult.Success(Intent(Intent.ACTION_VIEW))) }

    @Test
    fun lastsUntilThePlayerAnswersEvenWithoutAResult() {
        assertFalse(ExternalPlayback.isOpen)
        assertTrue(open())
        assertTrue(ExternalPlayback.isOpen)

        compose.runOnUiThread { registry.dispatchResult(requestCode, Activity.RESULT_CANCELED, null) }

        assertFalse(ExternalPlayback.isOpen)
    }

    @Test
    fun endsWhenTheUserComesBackWithoutAnAnswer() {
        open()
        compose.runOnUiThread { activity.lifecycle.currentState = Lifecycle.State.CREATED }
        assertTrue(ExternalPlayback.isOpen)

        compose.runOnUiThread { activity.lifecycle.currentState = Lifecycle.State.STARTED }

        assertFalse(ExternalPlayback.isOpen)
    }

    @Test
    fun aPlayerThatNeverOpenedDoesNotCount() {
        installed = false
        assertFalse(open())
        assertFalse(ExternalPlayback.isOpen)
    }

    @Test
    fun aPlayerNobodyReturnsFromStopsCounting() {
        open()
        ShadowSystemClock.advanceBy(Duration.ofHours(5))
        assertTrue(ExternalPlayback.isOpen)
        ShadowSystemClock.advanceBy(Duration.ofHours(1))
        assertFalse(ExternalPlayback.isOpen)
    }
}
