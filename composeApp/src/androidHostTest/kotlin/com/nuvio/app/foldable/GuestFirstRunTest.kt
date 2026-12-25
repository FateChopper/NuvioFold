package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.features.profiles.PROFILE_COLORS
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import com.nuvio.app.foldable.screens.freshInstall
import com.nuvio.app.foldable.screens.initializeAppPlatforms
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Continue without account" on a build with no account backend leads straight to Home with one local profile. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuestFirstRunTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private var clientRequestsBefore = 0

    @BeforeTest
    fun startFresh() {
        freshInstall()
        assumeFalse(officialAccountsConfigured)
        clientRequestsBefore = SupabaseProvider.clientRequestCount
    }

    @AfterTest
    fun leaveFresh() = freshInstall()

    @Test
    fun `a new guest gets one active profile named Me`() = runBlocking {
        AuthRepository.signInAnonymously()

        val profile = ProfileRepository.ensureGuestDefaultProfile()

        val state = ProfileRepository.state.value
        assertEquals(listOf("Me"), state.profiles.map { it.name })
        assertEquals(profile, state.activeProfile)
        assertEquals(PROFILE_COLORS.first(), profile?.avatarColorHex)
        assertFalse(profile!!.usesPrimaryAddons)
        assertNull(profile.avatarId)
        assertNull(profile.avatarUrl)
        assertNoClientRequested()
    }

    @Test
    fun `concurrent calls still leave one profile`() = runBlocking {
        AuthRepository.signInAnonymously()

        val results = List(2) { async { ProfileRepository.ensureGuestDefaultProfile() } }.awaitAll()

        assertEquals(1, ProfileRepository.state.value.profiles.size)
        assertEquals(results[0], results[1])
        assertNoClientRequested()
    }

    @Test
    fun `a guest who already has a profile keeps it`() = runBlocking {
        AuthRepository.signInAnonymously()
        val first = ProfileRepository.ensureGuestDefaultProfile()
        ProfileRepository.clearInMemory()

        assertEquals(first, ProfileRepository.ensureGuestDefaultProfile(), "the saved profile is loaded, not doubled")
        assertEquals(1, ProfileRepository.state.value.profiles.size)
    }

    @Test
    fun `a signed-out or account user gets no default profile`() = runBlocking {
        assertNull(ProfileRepository.ensureGuestDefaultProfile())
        assertNoClientRequested()

        authState().value = AuthState.Authenticated(userId = "account-user", email = "a@example.test", isAnonymous = false)

        assertNull(ProfileRepository.ensureGuestDefaultProfile())
        assertTrue(ProfileRepository.state.value.profiles.isEmpty())
    }

    /** Through the real gate, frame by frame: the guest never sees "Who's watching?" on the way to Home. */
    @Test
    fun `continue without account goes straight to Home`() = FoldWindow(compose, publisher, FoldDevice.FoldCover).use {
        initializeAppPlatforms()
        it.show { App() }
        it.advance(GATE_SETTLE_MS)
        compose.onAllNodesWithText(CONTINUE)[0].performClick()

        it.advanceUntil { compose.onAllNodesWithText(START_WITH_NUVIO).fetchSemanticsNodes().isNotEmpty() }
        it.advance(1_500)
        compose.onAllNodesWithText(START_WITH_NUVIO)[0].performClick()

        var frames = 0
        while (compose.onAllNodesWithContentDescription(LIBRARY_TAB).fetchSemanticsNodes().isEmpty()) {
            assertTrue(compose.onAllNodesWithText(WHO_IS_WATCHING).fetchSemanticsNodes().isEmpty(), "\"$WHO_IS_WATCHING\" at frame $frames")
            assertTrue(frames++ < MAX_FRAMES, "Home did not open")
            it.advance(FRAME_MS)
        }
        assertEquals(listOf("Me"), ProfileRepository.state.value.profiles.map { profile -> profile.name })
        assertNoClientRequested()
    }

    private fun assertNoClientRequested() =
        assertEquals(clientRequestsBefore, SupabaseProvider.clientRequestCount, "an account client was asked for")

    /** The auth state, so a test can stand in for an account sign-in this build cannot make. */
    @Suppress("UNCHECKED_CAST")
    private fun authState(): MutableStateFlow<AuthState> =
        AuthRepository::class.java.getDeclaredField("_state").apply { isAccessible = true }
            .get(AuthRepository) as MutableStateFlow<AuthState>

    private companion object {
        const val CONTINUE = "Continue without account"
        const val START_WITH_NUVIO = "Start with Nuvio"
        const val WHO_IS_WATCHING = "Who's watching?"
        const val LIBRARY_TAB = "Library"
        const val GATE_SETTLE_MS = 5_000L
        const val FRAME_MS = 16L
        const val MAX_FRAMES = 600
    }
}
