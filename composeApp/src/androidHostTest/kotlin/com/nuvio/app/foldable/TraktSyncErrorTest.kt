package com.nuvio.app.foldable

import android.app.Application
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.features.tracking.TrackingRefreshIntent
import com.nuvio.app.features.trakt.FakeTraktSyncRemote
import com.nuvio.app.features.trakt.MemoryTraktSyncStore
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktConnectionMode
import com.nuvio.app.features.trakt.TraktLibraryPayloadStore
import com.nuvio.app.features.trakt.TraktLibraryRepository
import com.nuvio.app.features.trakt.TraktSyncRepository
import com.nuvio.app.features.trakt.reloadTraktSyncRepository
import com.nuvio.app.features.trakt.resetTraktSyncRepository
import com.nuvio.app.features.trakt.syncedSnapshot
import com.nuvio.app.features.trakt.truthBeTold
import com.nuvio.app.foldable.screens.FixtureCipher
import com.nuvio.app.foldable.screens.connectTraktWithFakeToken
import com.nuvio.app.foldable.screens.withTraktKeyStorage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A failed Trakt sync must not outlive the keys, the connection or the profile it failed for (r013 R1-3, T-5). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TraktSyncErrorTest {
    private val remote = FakeTraktSyncRemote()
    private lateinit var store: MemoryTraktSyncStore
    private var callsAfterFailure = 0

    @Before
    fun failASync() = runBlocking {
        TraktSyncRepository.cancelAsyncRefreshes()
        store = resetTraktSyncRepository(remote)
        store.seed(syncedSnapshot(shows = listOf(truthBeTold)))
        reloadTraktSyncRepository()
        remote.fail = true
        TraktSyncRepository.refresh(TrackingRefreshIntent.USER_INITIATED)
        assertEquals("offline", TraktSyncRepository.state.value.errorMessage)
        callsAfterFailure = remote.activitiesCalls
        // From here on, as in production: a refresh after the disconnect is gated off instead of failing again.
        TraktSyncRepository.isAuthenticated = { TraktAuthRepository.isAuthenticated.value }
    }

    @After
    fun reset() {
        runBlocking { TraktSyncRepository.cancelAsyncRefreshes() }
        resetTraktSyncRepository(authenticated = false)
    }

    /** Only the error goes: the synced snapshot stays. */
    @Test
    fun `a key change clears the sync error and keeps the snapshot`() {
        TraktAuthRepository.onUserKeysChanged()

        assertNoSyncError()
        assertEquals(listOf(truthBeTold), TraktSyncRepository.state.value.snapshot.watchedShows)
    }

    /** Already covered on main: the disconnect's `TraktSyncRepository.clearCurrentProfile()` resets the state. */
    @Test
    fun `a disconnect clears the sync error`() = withTraktKeyStorage(FixtureCipher()) {
        connectTraktWithFakeToken()
        // No keys, so the disconnect sends no revoke request.
        assertFalse(TraktAuthRepository.hasRequiredCredentials())
        assertEquals(TraktConnectionMode.CONNECTED, TraktAuthRepository.uiState.value.mode)

        val before = remote.activitiesCalls
        runBlocking {
            disconnectTraktAndAwait()
            TraktSyncRepository.cancelAsyncRefreshes()
        }

        assertNoSyncError(before)
    }

    /**
     * A refresh that lands after the disconnect (what a stray `refreshAsync` runs, awaited here so the test is
     * deterministic) is gated off by the real auth state instead of failing against the remote again (r015 flake).
     */
    @Test
    fun `a refresh after the disconnect does not bring the sync error back`() = withTraktKeyStorage(FixtureCipher()) {
        connectTraktWithFakeToken()
        runBlocking { disconnectTraktAndAwait() }
        val before = remote.activitiesCalls

        runBlocking { TraktSyncRepository.refresh(TrackingRefreshIntent.INVALIDATED) }

        assertNoSyncError(before)
    }

    /**
     * A refresh that lands inside the disconnect, after `TraktSyncRepository.clearCurrentProfile()` and before the
     * repository publishes its new state, must be gated off too (r016 finding 1). The library store's reset write sits
     * in exactly that window, so the refresh runs from there, synchronously.
     */
    @Test
    fun `a refresh during the disconnect does not bring the sync error back`() = withTraktKeyStorage(FixtureCipher()) {
        connectTraktWithFakeToken()
        val before = remote.activitiesCalls
        val libraryStorage = TraktLibraryRepository.storage
        var refreshedInWindow = false
        TraktLibraryRepository.storage = object : TraktLibraryPayloadStore {
            override fun load(): String? = libraryStorage.load()
            override fun save(payload: String) {
                libraryStorage.save(payload)
                if (payload.isEmpty() && !refreshedInWindow) {
                    refreshedInWindow = true
                    runBlocking { TraktSyncRepository.refresh(TrackingRefreshIntent.INVALIDATED) }
                }
            }
        }
        try {
            runBlocking { disconnectTraktAndAwait() }
        } finally {
            TraktLibraryRepository.storage = libraryStorage
        }

        assertTrue(refreshedInWindow, "the disconnect never reset the library store")
        assertNoSyncError(before)
    }

    /** Already covered on main: `TraktSyncRepository.onProfileChanged()` resets the state. */
    @Test
    fun `a profile change clears the sync error`() = runBlocking {
        store.profile = 2

        TrackingProviderRegistry.onProfileChanged()
        TraktSyncRepository.awaitLoaded()

        assertNoSyncError()
    }

    /** The message counts the sync attempts since [callsBefore]: with 0, the error was never cleared. */
    private fun assertNoSyncError(callsBefore: Int = callsAfterFailure) {
        val state = TraktSyncRepository.state.value
        val stray = "sync error after ${remote.activitiesCalls - callsBefore} more sync attempt(s)"
        assertNull(state.errorMessage, stray)
        assertNull(state.failedAtEpochMs, stray)
    }
}
