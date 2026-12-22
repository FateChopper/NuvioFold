package com.nuvio.app.foldable

import android.app.Application
import androidx.startup.AppInitializer
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerCapabilities
import com.nuvio.app.core.network.ServerConfiguration
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.sync.SyncClientIdentityStorage
import com.nuvio.app.features.addons.AddAddonResult
import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.library.LibraryStorage
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.ProfileStorage
import com.nuvio.app.features.watched.WatchedStorage
import com.nuvio.app.features.watchprogress.WatchProgressPlaybackSession
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import com.russhwolf.settings.SettingsInitializer
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assume.assumeFalse
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A build with no account backend (the host default): everything local works and no backend client is made. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GuestModeTest {
    private var clientRequestsBefore = 0

    @BeforeTest
    fun startAsGuest() {
        val context = RuntimeEnvironment.getApplication()
        AppInitializer.getInstance(context).initializeComponent(SettingsInitializer::class.java)
        AuthStorage.initialize(context)
        ServerConfigurationStorage.initialize(context)
        ProfileStorage.initialize(context)
        LibraryStorage.initialize(context)
        WatchedStorage.initialize(context)
        WatchProgressStorage.initialize(context)
        AddonStorage.initialize(context)
        AddonHttpClientProvider.initialize(context)
        SyncClientIdentityStorage.initialize(context)
        ServerConfigurationRepository.useOfficial()
        assumeFalse(officialAccountsConfigured)
        runBlocking { SupabaseProvider.reset() }
        AuthStorage.clearAnonymousUserId()
        clientRequestsBefore = SupabaseProvider.clientRequestCount
    }

    @AfterTest
    fun leaveGuestMode() {
        AuthStorage.clearAnonymousUserId()
        AuthRepository.reinitialize()
        ProfileRepository.clearInMemory()
        LibraryRepository.clearLocalState()
        WatchProgressRepository.clearLocalState()
        AddonRepository.clearLocalState()
        ServerConfigurationRepository.useOfficial()
    }

    @Test
    fun `without a saved guest the app starts signed out, then continues without an account`() {
        AuthRepository.reinitialize()
        assertEquals(AuthState.Unauthenticated, AuthRepository.state.value)

        AuthRepository.signInAnonymously()

        val state = AuthRepository.state.value
        assertTrue(state is AuthState.Authenticated && state.isAnonymous, "Guest state: $state")
        AuthRepository.reinitialize()
        assertEquals(state, AuthRepository.state.value, "A saved guest is restored")
        assertNoClientRequested()
    }

    @Test
    fun `a guest keeps a local profile, library and continue watching`() = runBlocking {
        val guest = signInAsGuest()
        ProfileRepository.ensureLoaded(guest.userId)
        ProfileRepository.pullProfiles()
        assertTrue(ProfileRepository.state.value.isLoaded)

        LibraryRepository.save(LibraryItem(id = "tt-guest", type = "movie", name = "Guest Movie", savedAtEpochMs = 0L))
        LibraryRepository.clearLocalState()
        assertTrue(LibraryRepository.isSaved("tt-guest", "movie"), "Saved item survives a reload")
        LibraryRepository.pullFromServer(ProfileRepository.activeProfileId)
        LibraryRepository.remove("tt-guest")
        LibraryRepository.clearLocalState()
        assertFalse(LibraryRepository.isSaved("tt-guest", "movie"), "Removal survives a reload")

        WatchProgressRepository.upsertPlaybackProgress(
            session = WatchProgressPlaybackSession(
                profileId = ProfileRepository.activeProfileId,
                contentType = "movie",
                parentMetaId = "tt-progress",
                parentMetaType = "movie",
                videoId = "tt-progress",
                title = "Half Watched",
            ),
            snapshot = PlayerPlaybackSnapshot(isLoading = false, positionMs = 600_000L, durationMs = 3_600_000L),
        )
        assertTrue(WatchProgressRepository.continueWatching().any { it.parentMetaId == "tt-progress" })
        assertNoClientRequested()
    }

    @Test
    fun `a guest's addon stays installed across a reload`() = runBlocking {
        signInAsGuest()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    MockResponse().setHeader("Content-Type", "application/json").setBody(Manifest)
            }
            server.start()
            val url = server.url("/manifest.json").toString()
            AddonRepository.initialize()

            assertTrue(AddonRepository.addAddon(url) is AddAddonResult.Success)
            AddonRepository.clearLocalState()
            AddonRepository.initialize()

            assertTrue(AddonRepository.uiState.value.addons.any { it.manifestUrl == url })
            AddonRepository.removeAddon(url)
        }
        assertNoClientRequested()
    }

    @Test
    fun `email sign-in fails with the localized reason and makes no client`() = runBlocking {
        AuthRepository.reinitialize()

        val result = AuthRepository.signInWithEmail("guest@example.test", "password")

        assertEquals(AccountUnavailableMessage, result.exceptionOrNull()?.message)
        assertEquals(AccountUnavailableMessage, AuthRepository.error.value)
        assertNoClientRequested()
    }

    @Test
    fun `asking for the account client without a server is counted`() {
        assertFails { SupabaseProvider.client }

        assertEquals(clientRequestsBefore + 1, SupabaseProvider.clientRequestCount)
        assertFalse(SupabaseProvider.isClientCreated)
    }

    @Test
    fun `a guest cannot set a profile PIN and no client is asked for`() = runBlocking {
        signInAsGuest()

        assertFalse(ProfileRepository.setPin(profileIndex = 1, pin = "1234").unlocked)
        assertFalse(ProfileRepository.clearPin(profileIndex = 1).unlocked)
        assertNoClientRequested()
    }

    @Test
    fun `watch party is only available with an account server`() {
        assertFalse(PartyRepository.available.value, "available without a server")

        assertTrue(ServerConfigurationRepository.saveCustom(PartyServer))
        try {
            assertTrue(awaitValue(PartyRepository.available, true), "unavailable on a server with watch parties")
        } finally {
            ServerConfigurationRepository.useOfficial()
        }
        assertTrue(awaitValue(PartyRepository.available, false), "still available after leaving the server")
    }

    private fun assertNoClientRequested() =
        assertEquals(clientRequestsBefore, SupabaseProvider.clientRequestCount, "an account client was asked for")

    private fun <T> awaitValue(flow: StateFlow<T>, expected: T): Boolean = runBlocking {
        withTimeoutOrNull(AWAIT_MS) { flow.first { it == expected } } != null
    }

    private fun signInAsGuest(): AuthState.Authenticated {
        AuthRepository.reinitialize()
        AuthRepository.signInAnonymously()
        return AuthRepository.state.value as AuthState.Authenticated
    }

    private companion object {
        const val AWAIT_MS = 2_000L
        val PartyServer = ServerConfiguration(
            backendUrl = "https://nuvio.example.test",
            publishableKey = "k",
            capabilities = ServerCapabilities(emailPasswordAuth = true, tvLogin = false, watchParty = true),
            isCustom = true,
        )
        const val AccountUnavailableMessage =
            "This build has no Nuvio account server. Connect your own server to sign in."
        const val Manifest = """{"id":"org.nuviofold.guest","version":"1.0.0","name":"Guest Addon",
            "resources":["meta"],"types":["movie"],"catalogs":[]}"""
    }
}
