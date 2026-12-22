package com.nuvio.app.features.auth

import android.app.Application
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.startup.AppInitializer
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.network.ServerCapabilities
import com.nuvio.app.core.network.ServerConfiguration
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.settings.accountSettingsContent
import com.nuvio.app.foldable.officialAccountsConfigured
import com.russhwolf.settings.SettingsInitializer
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Open-source builds ship no account server: the auth screen and the Account page must not offer a dead sign-in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AuthScreenNoBackendTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        AppInitializer.getInstance(context).initializeComponent(SettingsInitializer::class.java)
        AuthStorage.initialize(context)
        ServerConfigurationStorage.initialize(context)
        assertFalse(officialAccountsConfigured, "host builds have no official account server")
    }

    @After
    fun tearDown() {
        AuthStorage.clearAnonymousUserId()
        ServerConfigurationRepository.useOfficial()
        AuthRepository.reinitialize()
    }

    @Test
    fun authScreenOffersOnlyGuestModeAndOwnServer() {
        compose.setContent { NuvioTheme(darkTheme = true) { AuthScreen() } }

        SignInLabels.forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
        compose.onAllNodesWithText(CONTINUE).assertCountEquals(1)
        compose.onAllNodesWithText(CONNECT).assertCountEquals(if (AppFeaturePolicy.customServerConnectionsEnabled) 1 else 0)
    }

    @Test
    fun continueWithoutAccountStartsGuestMode() {
        compose.setContent { NuvioTheme(darkTheme = true) { AuthScreen() } }

        compose.onNodeWithText(CONTINUE).performClick()
        compose.waitForIdle()

        val state = AuthRepository.state.value
        assertTrue(state is AuthState.Authenticated && state.isAnonymous, "was $state")
    }

    @Test
    fun selfHostedServerKeepsTheSignInForm() {
        assumeTrue(AppFeaturePolicy.customServerConnectionsEnabled)
        assertTrue(ServerConfigurationRepository.saveCustom(SelfHostedServer))

        compose.setContent { NuvioTheme(darkTheme = true) { AuthScreen() } }

        compose.onAllNodesWithText(EMAIL).assertCountEquals(1)
        compose.onAllNodesWithText(PASSWORD).assertCountEquals(1)
    }

    @Test
    fun guestAccountPageExplainsLocalDataAndOffersOwnServer() {
        AuthRepository.signInAnonymously()

        compose.setContent { NuvioTheme(darkTheme = true) { LazyColumn { accountSettingsContent(isTablet = false) } } }

        compose.onAllNodesWithText(GUEST_NOTE).assertCountEquals(1)
        compose.onAllNodesWithText(CONNECT).assertCountEquals(if (AppFeaturePolicy.customServerConnectionsEnabled) 1 else 0)
        compose.onAllNodesWithText(RESET_DEVICE).assertCountEquals(1)
        listOf("Sign In", "Create Account", "Sign Out", "Delete Account").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
    }

    @Test
    fun selfHostedAccountPageHasNoGuestNote() {
        assumeTrue(AppFeaturePolicy.customServerConnectionsEnabled)
        assertTrue(ServerConfigurationRepository.saveCustom(SelfHostedServer))
        AuthRepository.signInAnonymously()

        compose.setContent { NuvioTheme(darkTheme = true) { LazyColumn { accountSettingsContent(isTablet = false) } } }

        compose.onAllNodesWithText(GUEST_NOTE).assertCountEquals(0)
    }

    private companion object {
        const val EMAIL = "Email"
        const val PASSWORD = "Password"
        const val CONTINUE = "Continue without account"
        const val CONNECT = "Connect to your own server"
        const val RESET_DEVICE = "Reset this device"
        const val GUEST_NOTE = "Using Nuvio Fold without an account — data is stored on this device."
        val SignInLabels = listOf(EMAIL, PASSWORD, "Sign Up", "Sign In", "Sign In with Link")

        val SelfHostedServer = ServerConfiguration(
            backendUrl = "https://nuvio.example.test",
            publishableKey = "k",
            capabilities = ServerCapabilities(emailPasswordAuth = true, tvLogin = true),
            isCustom = true,
        )
    }
}
