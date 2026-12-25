package com.nuvio.app.foldable.dock

import android.app.Application
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The drop under a finger that moves on every frame, as fingers do. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class FoldDockDropletTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var droplet: FoldDockDroplet
    private val geometry = FoldDockGeometry(4, 60.dp)
    private val density = Density(2f)

    @BeforeTest
    fun show() {
        compose.setContent { droplet = rememberFoldDockDroplet(0, animated = true) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun frame(change: () -> Unit = {}) {
        compose.runOnUiThread(change)
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeByFrame()
    }

    @Test
    fun `the drop stays under a finger that never pauses`() {
        repeat(40) { step ->
            val finger = 3f * step / 39
            frame { droplet.lead(finger) }
            assertEquals(finger, droplet.position, 0.01f, "frame $step")
            val drawn = droplet.bounds(geometry, density)
            assertEquals(with(density) { geometry.centerOf(finger).toPx() }, drawn.centerY, 1f, "drawn in frame $step")
        }
    }

    @Test
    fun `it reaches a finger that lands elsewhere within a tenth of a second`() {
        frame { droplet.lead(2f) }
        assertTrue(droplet.position < 1.5f, "it glides there, was ${droplet.position}")
        repeat(6) { frame { droplet.lead(2f) } }
        assertEquals(2f, droplet.position, 0.1f)
    }

    @Test
    fun `it stretches with speed and gathers itself when the finger rests`() {
        val resting = droplet.bounds(geometry, density).halfHeight
        repeat(12) { step -> frame { droplet.lead(0.8f + step * 0.08f) } }
        assertTrue(droplet.bounds(geometry, density).halfHeight > resting * 1.1f)
        repeat(30) { frame() }
        assertEquals(resting, droplet.bounds(geometry, density).halfHeight, 0.5f)
    }

    @Test
    fun `letting go runs on from the finger without a jump`() {
        repeat(20) { step -> frame { droplet.lead(1.6f * (step + 1) / 20) } }
        var last = droplet.position
        frame { droplet.letGo(2f) }
        repeat(90) {
            assertTrue(abs(droplet.position - last) < 0.15f, "jumped from $last to ${droplet.position}")
            last = droplet.position
            frame()
        }
        assertEquals(2f, droplet.position, 0.01f)
    }

    @Test
    fun `a finger can take the drop again while it settles`() {
        repeat(10) { step -> frame { droplet.lead(step / 10f) } }
        frame { droplet.letGo(1f) }
        frame()
        repeat(20) { step -> frame { droplet.lead(1f + step / 10f) } }
        assertEquals(2.9f, droplet.position, 0.02f)
    }
}
