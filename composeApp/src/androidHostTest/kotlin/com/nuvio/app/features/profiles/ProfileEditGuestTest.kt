package com.nuvio.app.features.profiles

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.startup.AppInitializer
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerCapabilities
import com.nuvio.app.core.network.ServerConfiguration
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.NuvioTheme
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

/** A guest in a build without an account server has no avatar catalog and no PIN: colours replace both. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h2000dp")
class ProfileEditGuestTest {
    @get:Rule
    val compose = createComposeRule()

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
    fun `a new guest profile offers colours instead of loading avatars`() {
        showEditor(profile = null)

        assertEquals(PROFILE_COLORS.size, compose.onAllNodes(isSelectable()).fetchSemanticsNodes().size)
        compose.onAllNodesWithText(LOADING_AVATARS).assertCountEquals(0)
        compose.onAllNodesWithText(NEEDS_SERVER).assertCountEquals(1)
    }

    @Test
    fun `the picked colour is saved with the profile`() {
        var saved = false
        showEditor(profile = null, onSaved = { saved = true })

        compose.onAllNodes(hasSetTextAction())[0].performTextInput("Sam")
        compose.onNodeWithContentDescription("Colour 3").performScrollTo().performClick()
        compose.onNodeWithText(CREATE).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 5_000) { saved }

        val profile = ProfileRepository.state.value.profiles.single()
        assertEquals("Sam", profile.name)
        assertEquals(PROFILE_COLORS[2], profile.avatarColorHex)
    }

    @Test
    fun `an existing guest profile has no PIN lock`() {
        runBlocking { ProfileRepository.createProfile(name = "Sam", avatarColorHex = PROFILE_COLORS.first()) }
        val profile = ProfileRepository.state.value.profiles.single()

        showEditor(profile = profile)

        assertTrue(compose.onAllNodes(isSelectable()).fetchSemanticsNodes().isNotEmpty())
        listOf(SECURITY, SET_PIN).forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
    }

    @Test
    fun `without an account server there is no custom avatar URL`() {
        showEditor(profile = null)

        compose.onAllNodesWithText(CUSTOM_AVATAR_URL).assertCountEquals(0)
    }

    @Test
    fun `a guest on a custom server still has no PIN lock`() {
        assertTrue(ServerConfigurationRepository.saveCustom(SelfHostedServer))
        try {
            runBlocking { ProfileRepository.createProfile(name = "Sam", avatarColorHex = PROFILE_COLORS.first()) }
            showEditor(profile = ProfileRepository.state.value.profiles.single())

            compose.onAllNodesWithText(CUSTOM_AVATAR_URL).assertCountEquals(1)
            listOf(SECURITY, SET_PIN).forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
        } finally {
            ServerConfigurationRepository.useOfficial()
        }
    }

    /** A Z Fold inner screen in tabletop at 1x density: the 20 dp hinge spans y = 410–430 dp. */
    @Test
    @Config(qualifiers = "w900dp-h840dp-mdpi")
    fun `in tabletop no line of the form crosses the hinge`() {
        val hinge = DpRect(0.dp, 410.dp, 900.dp, 430.dp)
        val posture = FoldPosture(
            state = FoldPosture.State.HalfOpened,
            orientation = FoldPosture.Orientation.Horizontal,
            hinge = hinge,
            isSeparating = true,
            isOccluding = false,
        )
        showEditor(profile = null) { editor ->
            CompositionLocalProvider(LocalFoldPosture provides posture, LocalFold provides posture.toFold()) { editor() }
        }

        val texts = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue(texts.isNotEmpty())
        texts.forEach { node ->
            val bounds = node.boundsInRoot
            val label = node.config[SemanticsProperties.Text].joinToString()
            assertTrue(
                bounds.bottom <= hinge.top.value || bounds.top >= hinge.bottom.value,
                "\"$label\" spans ${bounds.top}–${bounds.bottom}, across the hinge",
            )
        }
    }

    private fun showEditor(
        profile: NuvioProfile?,
        onSaved: () -> Unit = {},
        wrap: @Composable (@Composable () -> Unit) -> Unit = { it() },
    ) {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                wrap { ProfileEditScreen(profile = profile, onBack = {}, onSaved = onSaved) }
            }
        }
        compose.waitForIdle()
    }

    private companion object {
        const val LOADING_AVATARS = "Loading avatars..."
        const val NEEDS_SERVER = "Picture avatars need your own Nuvio server."
        const val CREATE = "Create Profile"
        const val SECURITY = "Security"
        const val SET_PIN = "Set PIN Lock"
        const val CUSTOM_AVATAR_URL = "Custom avatar URL"
        val SelfHostedServer = ServerConfiguration(
            backendUrl = "https://nuvio.example.test",
            publishableKey = "k",
            capabilities = ServerCapabilities(emailPasswordAuth = true, tvLogin = true),
            isCustom = true,
        )
    }
}
