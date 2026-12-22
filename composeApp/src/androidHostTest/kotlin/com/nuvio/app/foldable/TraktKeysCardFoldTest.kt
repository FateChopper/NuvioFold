package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.toSize
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktAuthStorage
import com.nuvio.app.features.trakt.TraktConnectionMode
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The "Disconnect Trakt?" confirm on a Z Fold inner screen at 1x density with a 20 px half-opened hinge: x = 410–430
 * dp in book (840 × 900 dp), y = 410–430 dp in tabletop (900 × 840 dp). Like the PIN dialog, it keeps to one pane.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TraktKeysCardFoldTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = RuntimeEnvironment.getApplication()

    @Before
    fun saveFakeKeysAndConnect() {
        TraktUserKeyStorage.initialize(context, ReversingCipher)
        TraktUserKeys.save("fake-client-id", "fake-client-secret")
        TraktAuthRepository.onUserKeysChanged()
        TraktAuthStorage.initialize(context)
        TraktAuthStorage.savePayload(ProfileId, """{"accessToken":"fake-access","refreshToken":"fake-refresh"}""")
        TraktAuthRepository.onProfileChanged(ProfileId)
        assertEquals(TraktConnectionMode.CONNECTED, TraktAuthRepository.uiState.value.mode)
    }

    @After
    fun clear() {
        TraktAuthStorage.removeProfile(ProfileId)
        TraktAuthRepository.onProfileChanged(ProfileId)
        TraktUserKeys.clear()
        TraktAuthRepository.onUserKeysChanged()
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `book opens the disconnect confirm in the end pane, clear of the hinge`() {
        showConfirm(Orientation.VERTICAL).forEach { (label, bounds) ->
            assertTrue(bounds.left >= HingeEnd + HingeClearance.value, "$label starts at ${bounds.left}, inside the hinge clearance")
        }
    }

    @Test
    @Config(qualifiers = "w900dp-h840dp-mdpi")
    fun `tabletop opens the disconnect confirm in the top pane, clear of the hinge`() {
        showConfirm(Orientation.HORIZONTAL).forEach { (label, bounds) ->
            assertTrue(bounds.bottom <= HingeStart - HingeClearance.value, "$label ends at ${bounds.bottom}, inside the hinge clearance")
        }
    }

    /**
     * Opens the confirm from "Remove keys" with a bent hinge along [orientation], and returns its texts' bounds in the
     * activity's coordinates (px = dp at 1x): the dialog is a window of its own.
     */
    private fun showConfirm(orientation: Orientation): Map<String, Rect> {
        compose.setContent {
            NuvioTheme(darkTheme = true) { ProvideFoldPosture { TraktKeysCard(Modifier, disconnectAndAwait = ::noTraktRequest) } }
        }
        val feature = FoldingFeature(compose.activity, size = 20, state = State.HALF_OPENED, orientation = orientation)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()

        compose.onNodeWithText("Remove keys").performClick()
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()

        val activityOrigin = compose.onAllNodes(isRoot())[0].fetchSemanticsNode().positionOnScreen
        return listOf("Disconnect Trakt?", "Cancel", "Disconnect").associateWith { text ->
            val node = compose.onNode(hasText(text)).fetchSemanticsNode()
            Rect(node.positionOnScreen - activityOrigin, node.size.toSize())
        }.also { assertEquals(3, it.size) }
    }

    /** The confirm is only opened, never accepted, so no Trakt request may start. */
    private suspend fun noTraktRequest(): Unit = error("The confirm test must not disconnect Trakt")

    private object ReversingCipher : PayloadCipher {
        override fun encrypt(plain: String) = plain.reversed()
        override fun decrypt(stored: String) = stored.reversed()
    }

    private companion object {
        const val ProfileId = 1
        const val HingeStart = 410f
        const val HingeEnd = 430f
    }
}
