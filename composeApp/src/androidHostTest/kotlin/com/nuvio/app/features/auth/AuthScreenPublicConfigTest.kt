package com.nuvio.app.features.auth

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.startup.AppInitializer
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerCapabilities
import com.nuvio.app.core.network.ServerConfiguration
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.foldable.guestSkipsProfileGate
import com.nuvio.app.foldable.supportsAccountSignIn
import com.russhwolf.settings.SettingsInitializer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Alpha's release ships the official public client config (build-nuvio.sh: api.nuvio.tv + a publishable key). With it, our
 * guest-only guards must be inert: the auth screen is Alpha 7's sign-in, and a guest keeps Alpha's profile gate.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AuthScreenPublicConfigTest {
    @get:Rule
    val compose = createComposeRule()

    private var clientRequestsBefore = 0

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        AppInitializer.getInstance(context).initializeComponent(SettingsInitializer::class.java)
        AuthStorage.initialize(context)
        ServerConfigurationStorage.initialize(context)
        ServerConfigurationRepository.setActiveForTest(AlphaPublicConfig)
        clientRequestsBefore = SupabaseProvider.clientRequestCount
    }

    @After
    fun tearDown() {
        AuthStorage.clearAnonymousUserId()
        ServerConfigurationRepository.useOfficial()
        AuthRepository.reinitialize()
    }

    @Test
    fun publicConfigShowsAlphasSignInAndNoGuestOnlyScreen() {
        assertTrue(AlphaPublicConfig.supportsAccountSignIn())

        compose.setContent { NuvioTheme(darkTheme = true) { AuthScreen() } }

        listOf("Email", "Password", ALPHA_CONTINUE).forEach { compose.onAllNodesWithText(it).assertCountEquals(1) }
        assertTrue(compose.onAllNodesWithText("Sign In").fetchSemanticsNodes().isNotEmpty(), "Alpha's Sign In button")
        listOf(GUEST_ONLY_CONTINUE, GUEST_ONLY_WELCOME, GUEST_ONLY_BODY).forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
        assertEquals(clientRequestsBefore, SupabaseProvider.clientRequestCount, "showing the screen creates no client")
    }

    @Test
    fun alphasContinueWithoutAccountStillStartsAGuest() {
        compose.setContent { NuvioTheme(darkTheme = true) { AuthScreen() } }

        compose.onAllNodesWithText(ALPHA_CONTINUE)[0].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        val state = AuthRepository.state.value
        assertTrue(state is AuthState.Authenticated && state.isAnonymous, "was $state")
    }

    @Test
    fun guestKeepsAlphasProfileGateWithThePublicConfig() {
        val guest = AuthState.Authenticated(userId = "guest", email = null, isAnonymous = true)
        val account = AuthState.Authenticated(userId = "u", email = "a@example.test", isAnonymous = false)
        val noServer = AlphaPublicConfig.copy(backendUrl = "", publishableKey = "")

        assertFalse(guestSkipsProfileGate(guest, AlphaPublicConfig), "public config: Alpha's Who's watching gate")
        assertFalse(guestSkipsProfileGate(account, AlphaPublicConfig))
        assertTrue(guestSkipsProfileGate(guest, noServer), "open-source build: guest goes straight to Home")
        assertFalse(guestSkipsProfileGate(account, noServer))
    }

    private companion object {
        const val ALPHA_CONTINUE = "Continue Without Account"
        const val GUEST_ONLY_CONTINUE = "Continue without account"
        const val GUEST_ONLY_WELCOME = "Welcome to NUVIO MAX"
        const val GUEST_ONLY_BODY =
            "This build has no account server. Your library and settings stay on this device. Connect your own server any time."

        /** The shape of Alpha's official config; the key is a stand-in, nothing is contacted. */
        val AlphaPublicConfig = ServerConfiguration(
            backendUrl = "https://api.nuvio.tv",
            publishableKey = "sb_publishable_hosttest",
            capabilities = ServerCapabilities(emailPasswordAuth = true, tvLogin = true, watchParty = true),
            isCustom = false,
        )
    }
}
