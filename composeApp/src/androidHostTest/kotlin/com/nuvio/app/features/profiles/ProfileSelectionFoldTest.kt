package com.nuvio.app.features.profiles

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.startup.AppInitializer
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.foldable.HingeClearance
import com.nuvio.app.foldable.ProvideFoldPosture
import com.russhwolf.settings.SettingsInitializer
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "Who's watching?" on a Z Fold inner screen at 1x density with a 20 px half-opened hinge: x = 410–430 dp in book
 * (840 × 900 dp), y = 410–430 dp in tabletop (900 × 840 dp). Checked in browse and in edit mode (Done, Add Profile).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ProfileSelectionFoldTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @BeforeTest
    fun startAsGuest() {
        val context = RuntimeEnvironment.getApplication()
        AppInitializer.getInstance(context).initializeComponent(SettingsInitializer::class.java)
        AuthStorage.initialize(context)
        ServerConfigurationStorage.initialize(context)
        ProfileStorage.initialize(context)
        AuthStorage.clearAnonymousUserId()
        AuthRepository.reinitialize()
        AuthRepository.signInAnonymously()
    }

    @AfterTest
    fun leaveGuestMode() {
        AuthStorage.clearAnonymousUserId()
        AuthRepository.reinitialize()
        ProfileRepository.clearInMemory()
    }

    @Test
    @Config(qualifiers = BOOK)
    fun `book keeps one profile in the end pane`() = assertBook(profiles = 1)

    @Test
    @Config(qualifiers = BOOK)
    fun `book keeps four profiles in the end pane`() = assertBook(profiles = 4)

    @Test
    @Config(qualifiers = TABLETOP)
    fun `tabletop puts one profile above the hinge and the button below`() = assertTabletop(profiles = 1)

    @Test
    @Config(qualifiers = TABLETOP)
    fun `tabletop puts four profiles above the hinge and the button below`() = assertTabletop(profiles = 4)

    @Test
    @Config(qualifiers = TABLETOP)
    fun `tabletop opens the PIN dialog in the top pane`() {
        val dialog = showPinDialog(Orientation.HORIZONTAL)
        dialog.forEach { (label, bounds) ->
            assertTrue(bounds.top >= 0f, "$label starts at ${bounds.top}, above the window")
            assertTrue(bounds.bottom <= HingeStart.value - HingeClearance.value, "$label ends at ${bounds.bottom}, inside the hinge clearance")
        }
    }

    @Test
    @Config(qualifiers = BOOK)
    fun `book opens the PIN dialog in the end pane`() {
        val dialog = showPinDialog(Orientation.VERTICAL)
        dialog.forEach { (label, bounds) ->
            assertTrue(bounds.left >= HingeEnd.value + HingeClearance.value, "$label starts at ${bounds.left}, inside the hinge clearance")
            assertTrue(bounds.right <= 840f, "$label ends at ${bounds.right}, past the window")
        }
    }

    /** N6: with fingerprint unlock on, Use fingerprint joins the dialog in the top pane, clear of the hinge. */
    @Test
    @Config(qualifiers = TABLETOP)
    fun `tabletop keeps Use fingerprint in the PIN dialog's top pane`() {
        val dialog = showPinDialog(Orientation.HORIZONTAL, biometric = true)
        assertTrue(USE_FINGERPRINT in dialog)
        dialog.forEach { (label, bounds) ->
            assertTrue(bounds.top >= 0f, "$label starts at ${bounds.top}, above the window")
            assertTrue(bounds.bottom <= HingeStart.value - HingeClearance.value, "$label ends at ${bounds.bottom}, inside the hinge clearance")
        }
    }

    @Test
    @Config(qualifiers = BOOK)
    fun `book keeps Use fingerprint in the PIN dialog's end pane`() {
        val dialog = showPinDialog(Orientation.VERTICAL, biometric = true)
        dialog.forEach { (label, bounds) ->
            assertTrue(bounds.left >= HingeEnd.value + HingeClearance.value, "$label starts at ${bounds.left}, inside the hinge clearance")
            assertTrue(bounds.right <= 840f, "$label ends at ${bounds.right}, past the window")
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the cover screen shows Use fingerprint whole under the keypad`() {
        val dialog = showPinDialog(orientation = null, biometric = true)
        val fingerprint = dialog.getValue(USE_FINGERPRINT)
        assertTrue(fingerprint.top >= dialog.getValue("0").bottom, "Use fingerprint is at $fingerprint")
        assertTrue(fingerprint.left >= 0f && fingerprint.right <= 360f && fingerprint.bottom <= 800f, "$fingerprint leaves the cover")
    }

    @Test
    @Config(qualifiers = TABLETOP)
    fun `tabletop dismisses the PIN dialog on a tap in the bottom pane, not on the dialog`() {
        var dismissals = 0
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                ProvideFoldPosture {
                    PinEntryDialog(
                        profileName = "Viewer 1",
                        onVerify = { PinVerifyResult(unlocked = false) },
                        onDismiss = { dismissals++ },
                    )
                }
            }
        }
        val feature = FoldingFeature(compose.activity, size = 20, state = State.HALF_OPENED, orientation = Orientation.HORIZONTAL)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        settle()

        compose.onNodeWithText(PIN_TITLE).performClick()
        settle()
        assertEquals(0, dismissals, "a tap on the dialog dismissed it")

        compose.onAllNodes(isRoot())[1].performTouchInput { click(Offset(centerX, HingeEnd.value + 200f)) }
        settle()
        assertEquals(1, dismissals)
    }

    /**
     * Opens "Who's watching?" on a cached PIN profile, as at a signed-in start, and returns the dialog's title and
     * keys in the activity's coordinates (px = dp at 1x): the dialog is a window of its own.
     */
    private fun showPinDialog(orientation: Orientation?, biometric: Boolean = false): Map<String, Rect> {
        ProfileStorage.savePayload(
            """{"userId":"pin-user","profiles":[{"profile_index":1,"name":"Viewer 1","pin_enabled":true}]}""",
        )
        ProfileRepository.loadCachedProfiles()
        ProfilePinCacheStorage.initialize(RuntimeEnvironment.getApplication())
        ProfilePinCacheStorage.saveBiometricUnlock(1, biometric)
        // Answers nothing: the system prompt is not drawn by the app, only the dialog's own Use fingerprint is.
        val prompt = object : ProfileBiometricPrompt {
            override fun authenticate(profileIndex: Int, profileName: String, onResult: (ProfileBiometricResult) -> Unit) = Unit
            override fun isKeyValid(profileIndex: Int) = true
            override fun createKey(profileIndex: Int) = true
            override fun deleteKey(profileIndex: Int) = Unit
        }
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                CompositionLocalProvider(LocalProfileBiometricPromptOverride provides prompt) {
                    ProvideFoldPosture {
                        ProfileSelectionScreen(
                            onProfileSelected = {},
                            onEditProfile = {},
                            onAddProfile = {},
                            onBack = {},
                            startupUnlockProfileIndex = 1,
                        )
                    }
                }
            }
        }
        val features = listOfNotNull(
            orientation?.let { FoldingFeature(compose.activity, size = 20, state = State.HALF_OPENED, orientation = it) },
        )
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(features))
        settle()
        ProfilePinCacheStorage.saveBiometricUnlock(1, false)
        val activityOrigin = compose.onAllNodes(isRoot())[0].fetchSemanticsNode().positionOnScreen
        val labels = listOf(PIN_TITLE, "1", "2", "3", "4", "5", "6", "7", "8", "9", "0") + listOfNotNull(USE_FINGERPRINT.takeIf { biometric })
        return labels.associateWith { text ->
            val node = compose.onNode(hasText(text)).fetchSemanticsNode()
            Rect(node.positionOnScreen - activityOrigin, node.size.toSize())
        }
    }

    private fun assertBook(profiles: Int) {
        val names = show(profiles, Orientation.VERTICAL)
        forBothModes(names) { content, _ ->
            content.forEach { (label, bounds) ->
                assertTrue(bounds.left >= HingeEnd + HingeClearance, "$label starts at ${bounds.left}, inside the hinge clearance")
                assertTrue(bounds.right <= 840.dp, "$label ends at ${bounds.right}, past the window")
            }
        }
    }

    private fun assertTabletop(profiles: Int) {
        val names = show(profiles, Orientation.HORIZONTAL)
        forBothModes(names) { content, button ->
            content.forEach { (label, bounds) ->
                assertTrue(bounds.bottom <= HingeStart, "$label ends at ${bounds.bottom}, on or below the hinge")
            }
            assertTrue(button.top >= HingeEnd, "the button starts at ${button.top}, on or above the hinge")
        }
    }

    /** Runs [check] on the title, cards and button, in browse mode and again in edit mode. */
    private fun forBothModes(names: List<String>, check: (content: Map<String, DpRect>, button: DpRect) -> Unit) {
        listOf(MANAGE to names, DONE to names + ADD).forEach { (button, cards) ->
            if (button == DONE) {
                compose.onNodeWithText(MANAGE).performClick()
                settle()
            }
            val content = (cards + TITLE).associateWith { bounds(it) }
            val buttonBounds = bounds(button)
            check(content, buttonBounds)
            assertTrue(content.values.none { it.overlaps(buttonBounds) }, "$button $buttonBounds overlaps the content $content")
        }
    }

    private fun show(profiles: Int, orientation: Orientation): List<String> {
        val names = (1..profiles).map { "Viewer $it" }
        runBlocking {
            names.forEach { ProfileRepository.createProfile(name = it, avatarColorHex = PROFILE_COLORS.first()) }
        }
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                ProvideFoldPosture {
                    ProfileSelectionScreen(onProfileSelected = {}, onEditProfile = {}, onAddProfile = {}, onBack = {})
                }
            }
        }
        val feature = FoldingFeature(compose.activity, size = 20, state = State.HALF_OPENED, orientation = orientation)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        settle()
        return names
    }

    /** Lets the cards' entry animations (up to about a second) finish. */
    private fun settle() = repeat(2) {
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
    }

    private fun bounds(text: String): DpRect = compose.onNodeWithText(text).getUnclippedBoundsInRoot()

    private fun DpRect.overlaps(other: DpRect) =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    private companion object {
        const val BOOK = "w840dp-h900dp-mdpi"
        const val TABLETOP = "w900dp-h840dp-mdpi"
        const val TITLE = "Who's watching?"
        const val USE_FINGERPRINT = "Use fingerprint"
        const val MANAGE = "Manage Profiles"
        const val DONE = "Done"
        const val ADD = "Add Profile"
        const val PIN_TITLE = "Enter PIN"
        val HingeStart = 410.dp
        val HingeEnd = 430.dp
    }
}
