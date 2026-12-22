package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText as showsText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.network.NetworkStatusRepository
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.profiles.ProfileRepository
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A fresh install of this build, through the real app gate (no `bypassAppGate`): the first screen a user sees,
 * then "Continue without account" into Home, Details, Library and Settings. Open-source builds have no account
 * server, so the first screen must not offer a sign-in that can only fail.
 *
 * Each step prints a `first-run:` line (screen, auth state, network condition, toasts) to the test's stdout.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldFirstRunMatrixTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    /** The first screen after install: the explanation and two ways forward, with no email form. */
    @Test
    fun auth() = firstRun {
        capture("auth")
        SignInLabels.forEach { assertFalse(hasText(it), "the auth screen offers \"$it\"") }
        assertTrue(hasText(CONTINUE), "no \"$CONTINUE\" button")
        log("auth", hasText(CONNECT).let { "connect=$it" })
    }

    /** "Connect to your own server", then the official server's address, which this build cannot use. */
    @Test
    fun authOfficialServer() {
        assumeTrue("$device is not a flow window", device in FLOW_WINDOWS)
        firstRun {
            tapText(CONNECT)
            capture("auth-connect")
            compose.onNode(hasSetTextAction()).performClick().performTextInput(OFFICIAL_SERVER)
            tapText(CHECK_SERVER)
            capture("auth-connect-official")
            assertTrue(hasText(OFFICIAL_SERVER_ERROR), "entering $OFFICIAL_SERVER does not explain itself")
        }
    }

    /**
     * Continue without account → (a first profile, if the app asks for one) → Home → the fixture addon →
     * a title's details → Add to library → Library → Settings → Watch party.
     */
    @Test
    fun guestSmoke() {
        assumeTrue("$device is not a flow window", device in FLOW_WINDOWS)
        firstRun {
            tapText(CONTINUE)
            advance(HOME_SETTLE_MS)
            capture("guest-first-screen")
            log("after-continue", "whoIsWatching=${hasText(WHO_IS_WATCHING)}")
            if (hasText(WHO_IS_WATCHING)) createFirstProfile()

            capture("guest-home-first")
            log("home-first", "noSources=${hasText(NO_CONTENT_SOURCES)}")
            installFixtureAddon() // what the user does next: a fresh install has no addons
            advance(HOME_SETTLE_MS)
            capture("guest-home")
            tapLabel(SAVED_TITLE)
            advance(HOME_SETTLE_MS)
            tapLabel(MORE_ACTIONS)
            tapLabel(ADD_TO_LIBRARY)
            capture("guest-details-saved")
            assertTrue(LibraryRepository.isSaved(SAVED_ID, "movie"), "$SAVED_TITLE was not saved")
            back()

            tap(LIBRARY_TAB)
            advance(TAB_SETTLE_MS)
            capture("guest-library")
            assertTrue(labelled(SAVED_TITLE), "Library does not list $SAVED_TITLE")
            log("library")

            tap(PROFILE_TAB)
            advance(TAB_SETTLE_MS)
            capture("guest-settings")
            log("settings")
            if (!hasText(WATCH_PARTY)) tapText(YOU_CATEGORY) // wide windows group the pages by category
            tapText(WATCH_PARTY)
            capture("guest-watch-party")
            log("watch-party")
            LibraryRepository.remove(SAVED_ID)
        }
    }

    /** "Who's watching?" with nobody yet: Manage Profiles → Add Profile → name → Create → Done → the new profile. */
    private fun FoldWindow.createFirstProfile() {
        tapText(MANAGE_PROFILES)
        capture("guest-profiles-manage")
        tapText(ADD_PROFILE)
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(PROFILE_NAME)
        advance(TAB_SETTLE_MS)
        capture("guest-profile-new")
        tapText(CREATE_PROFILE)
        advance(TAB_SETTLE_MS)
        capture("guest-profile-created")
        log("profile-created", "profiles=${ProfileRepository.state.value.profiles.map { it.name }} done=${hasText(DONE)}")
        // A single profile without a PIN is entered automatically; otherwise pick it.
        if (hasText(DONE)) tapText(DONE)
        if (hasText(PROFILE_NAME)) tapText(PROFILE_NAME)
        advance(HOME_SETTLE_MS)
    }

    /** Opens the app as a fresh install on the device window, records toasts, and checks no account client is made. */
    private fun firstRun(block: FoldWindow.() -> Unit) = FoldWindow(compose, publisher, device).use { window ->
        freshInstall()
        initializeAppPlatforms()
        installFixtureAddon()
        ToastRecorder().use { toasts ->
            try {
                window.show { App() }
                window.advance(GATE_SETTLE_MS)
                window.block()
                window.advance(TOAST_WINDOW_MS)
            } finally {
                window.log("end", "toasts=${toasts.messages}")
                freshInstall()
            }
            assertEquals(emptyList(), toasts.messages.filter { it == SERVERS_UNREACHABLE }, "server toast shown")
            assertFalse(SupabaseProvider.isClientCreated, "an account client was created")
        }
    }

    /** Nodes showing [label] as text or announcing it to accessibility, such as a poster or an icon button. */
    private fun labelledNodes(label: String) = compose.onAllNodes(showsText(label) or hasContentDescription(label))

    private fun labelled(label: String) = labelledNodes(label).fetchSemanticsNodes().isNotEmpty()

    private fun FoldWindow.tapLabel(label: String) {
        labelledNodes(label)[0].performClick()
        advance(TAB_SETTLE_MS)
    }

    private fun FoldWindow.log(step: String, extra: String = "") = println(
        "first-run: $device $step auth=${AuthRepository.state.value} " +
            "network=${NetworkStatusRepository.uiState.value.condition} $extra",
    )

    companion object {
        private const val CONTINUE = "Continue without account"
        private const val CONNECT = "Connect to your own server"
        private const val CHECK_SERVER = "Check server"
        private const val OFFICIAL_SERVER = "api.nuvio.tv"
        private const val OFFICIAL_SERVER_ERROR = "That's the official Nuvio server, which only works with " +
            "official app builds. Enter a self-hosted Nuvio server, or continue without an account."
        private const val SERVERS_UNREACHABLE = "Cannot reach servers"
        private const val NO_CONTENT_SOURCES = "No content sources"
        private const val MORE_ACTIONS = "More actions"
        private const val ADD_TO_LIBRARY = "Add to library"
        private const val SAVED_ID = "fx-m1"
        private const val SAVED_TITLE = "Hinge of Dawn"
        private const val LIBRARY_TAB = "Library"
        private const val PROFILE_TAB = "Profile"
        private const val YOU_CATEGORY = "You"
        private const val WATCH_PARTY = "Watch party"
        private const val WHO_IS_WATCHING = "Who's watching?"
        private const val MANAGE_PROFILES = "Manage Profiles"
        private const val ADD_PROFILE = "Add Profile"
        private const val CREATE_PROFILE = "Create Profile"
        private const val DONE = "Done"
        private const val PROFILE_NAME = "Fold Tester"
        private val SignInLabels = listOf("Email", "Password", "Sign In", "Sign Up", "Sign In with Link")

        private const val GATE_SETTLE_MS = 5_000L
        private const val HOME_SETTLE_MS = 4_000L
        private const val TAB_SETTLE_MS = 2_000L

        /** Long enough for the first network probe to land and any toast it raises to show. */
        private const val TOAST_WINDOW_MS = 3_000L

        /** Windows for the multi-step flows: the inner screen flat and in book posture, and the cover screen. */
        private val FLOW_WINDOWS = setOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldInnerBook, FoldDevice.FoldCover)

        @JvmStatic
        @Parameters(name = "{0}")
        fun devices(): List<FoldDevice> = FoldDevice.entries
    }
}
