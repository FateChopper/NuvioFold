package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText as showsText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.network.NetworkStatusRepository
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.features.auth.ServerConnectionController
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.themestore.SkinRepository
import com.nuvio.app.foldable.FoldProfileStorage
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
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
            scrollTo(CHECK_SERVER)
            compose.onAllNodes(showsText(CHECK_SERVER))[0].performClick()
            // The check runs on a background thread. Ending it before the next frame keeps the field from being drawn
            // disabled mid-check, so it keeps its focus ring in every run (r018 m5).
            val deadline = System.currentTimeMillis() + 10_000
            while (ServerConnectionController.state.value.run { isDiscovering || failure == null && discoveredServer == null }) {
                check(System.currentTimeMillis() < deadline) { "the server check did not end on $device" }
                Thread.sleep(10)
            }
            advance(1_000)
            capture("auth-connect-official")
            assertTrue(hasText(OFFICIAL_SERVER_ERROR), "entering $OFFICIAL_SERVER does not explain itself")
        }
    }

    /**
     * Continue without account → Home, with no profile step → the fixture addon →
     * a title's details → More actions → Add to library → Library → Settings, where a guest finds no Watch party →
     * Account (Reset this device) → Switch Profile → Manage Profiles → Add Profile.
     */
    @Test
    fun guestSmoke() {
        assumeTrue("$device is not a flow window", device in FLOW_WINDOWS)
        firstRun {
            tapText(CONTINUE)
            advance(HOME_SETTLE_MS)
            capture("guest-first-screen")
            log("after-continue", "whoIsWatching=${hasText(WHO_IS_WATCHING)}")
            // r008 E1: the guest gets a profile of their own and lands on Home, never on an empty "Who's watching?".
            assertFalse(hasText(WHO_IS_WATCHING), "\"$CONTINUE\" led to \"$WHO_IS_WATCHING\"")
            pickTheme()

            capture("guest-home-first")
            log("home-first", "noSources=${hasText(NO_CONTENT_SOURCES)}")
            installFixtureAddon() // what the user does next: a fresh install has no addons
            advance(HOME_SETTLE_MS)
            capture("guest-home")
            tapLabel(SAVED_TITLE)
            advance(HOME_SETTLE_MS)
            tapLabel(MORE_ACTIONS)
            capture("guest-details-actions") // the expanded action row (on these windows More actions opens no sheet)
            tapLabel(ADD_TO_LIBRARY)
            capture("guest-details-saved")
            assertClearOfHinge(SAVED_TOAST) // r009 T3: the toast stays in one pane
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
            // r008 E2: a build without an account server offers a guest no Watch party, neither as a row nor in "You".
            assertFalse(offersSomewhere(WATCH_PARTY), "Settings offers $WATCH_PARTY to a guest")
            if (hasText(YOU_CATEGORY)) { // wide windows group the pages by category
                tapText(YOU_CATEGORY)
                capture("guest-settings-you")
                assertFalse(offersSomewhere(WATCH_PARTY), "Settings → $YOU_CATEGORY offers $WATCH_PARTY to a guest")
            }
            log("settings")

            tapText(ACCOUNT)
            capture("guest-account")
            assertTrue(hasText(RESET_DEVICE), "the guest Account page has no \"$RESET_DEVICE\"")
            assertFalse(hasText(SIGN_OUT), "the guest Account page offers \"$SIGN_OUT\"")
            back()
            if (!offersSomewhere(SWITCH_PROFILE)) tapText(YOU_CATEGORY) // wide windows: back to the "You" pages
            addSecondProfile()
        }
    }

    /** The first-launch theme page: it covers Home until a theme is picked, and then never comes back. */
    private fun FoldWindow.pickTheme() {
        assertFalse(hasText(NO_CONTENT_SOURCES), "Home can be read out under the theme page")
        compose.onNodeWithText(START_WITH_NUVIO).assertIsDisplayed()
        assertClearOfHinge(START_WITH_NUVIO, "Pick your look")
        tapText(START_WITH_NUVIO)
        advance(TAB_SETTLE_MS)
        assertFalse(hasText(START_WITH_NUVIO), "the theme page stays")
        assertFalse(SkinRepository.asksFirst.value)
        SkinRepository.load()
        assertFalse(SkinRepository.asksFirst.value, "the theme page comes back")
    }

    /**
     * Settings → Switch Profile, which now lists the guest's own profile → Manage Profiles → Add Profile with a name,
     * the form that crossed the hinge in book posture in r007 (T5). Stops before Create.
     */
    private fun FoldWindow.addSecondProfile() {
        tapText(SWITCH_PROFILE)
        capture("guest-switch-profile")
        val profiles = ProfileRepository.state.value.profiles.map { it.name }
        log("switch-profile", "profiles=$profiles")
        assertClearOfHinge(WHO_IS_WATCHING, MANAGE_PROFILES, *profiles.toTypedArray()) // r008 T1
        tapText(MANAGE_PROFILES)
        capture("guest-profiles-manage")
        assertClearOfHinge(WHO_IS_WATCHING, DONE, ADD_PROFILE, *profiles.toTypedArray())
        tapText(ADD_PROFILE)
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(PROFILE_NAME)
        advance(TAB_SETTLE_MS)
        capture("guest-profile-new")
        capture("profile-edit-guest") // the same form under the name the r008 brief asks for
        assertFalse(hasText(LOADING_AVATARS), "a guest without a server waits on \"$LOADING_AVATARS\"")
    }

    /** Whether [text] shows on screen or in a scrolling list, where a lazy row may not be composed yet. */
    private fun FoldWindow.offersSomewhere(text: String): Boolean = hasText(text) || runCatching { scrollTo(text) }.isSuccess

    /** Opens the app as a fresh install on the device window, records toasts, and checks nothing asks for an account client. */
    private fun firstRun(block: FoldWindow.() -> Unit) = FoldWindow(compose, publisher, device).use { window ->
        freshInstall()
        RuntimeEnvironment.getApplication().getSharedPreferences("nuvio_fold_profile", 0).edit().clear().commit()
        FoldProfileStorage.initialize(RuntimeEnvironment.getApplication())
        val clientRequests = SupabaseProvider.clientRequestCount
        initializeAppPlatforms()
        LibraryRepository.remove(SAVED_ID) // a run that failed mid-flow must not leave the title saved for the next
        installFixtureAddon()
        ToastRecorder().use { toasts ->
            try {
                window.show { App() }
                window.advance(GATE_SETTLE_MS)
                window.block()
                window.advance(TOAST_WINDOW_MS)
            } finally {
                window.log("end", "toasts=${toasts.messages}")
                LibraryRepository.remove(SAVED_ID)
                freshInstall()
            }
            assertEquals(emptyList(), toasts.messages.filter { it == SERVERS_UNREACHABLE }, "server toast shown")
            assertEquals(clientRequests, SupabaseProvider.clientRequestCount, "something asked for an account client")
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
        private const val START_WITH_NUVIO = "Start with Nuvio"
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
        private const val SAVED_TOAST = "Added to Plan to Watch"
        private const val LIBRARY_TAB = "Library"
        private const val PROFILE_TAB = "Profile"
        private const val YOU_CATEGORY = "You"
        private const val WATCH_PARTY = "Watch party"
        private const val WHO_IS_WATCHING = "Who's watching?"
        private const val MANAGE_PROFILES = "Manage Profiles"
        private const val ADD_PROFILE = "Add Profile"
        private const val DONE = "Done"
        private const val SWITCH_PROFILE = "Switch Profile"
        private const val ACCOUNT = "Account"
        private const val RESET_DEVICE = "Reset this device"
        private const val SIGN_OUT = "Sign Out"
        private const val LOADING_AVATARS = "Loading avatars..."
        private const val PROFILE_NAME = "Fold Tester"
        private val SignInLabels = listOf("Email", "Password", "Sign In", "Sign Up", "Sign In with Link")

        private const val GATE_SETTLE_MS = 5_000L
        private const val HOME_SETTLE_MS = 4_000L
        private const val TAB_SETTLE_MS = 2_000L

        /** Long enough for the first network probe to land and any toast it raises to show. */
        private const val TOAST_WINDOW_MS = 3_000L

        /** Windows for the multi-step flows: the cover screen, and the inner screen flat, in book and in tabletop. */
        private val FLOW_WINDOWS = setOf(
            FoldDevice.FoldCover,
            FoldDevice.FoldInnerFlat,
            FoldDevice.FoldInnerBook,
            FoldDevice.FoldInnerTabletop,
        )

        @JvmStatic
        @Parameters(name = "{0}")
        fun devices(): List<FoldDevice> = FoldDevice.matrix
    }
}
