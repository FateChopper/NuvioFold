package com.nuvio.app.foldable

import android.app.Application
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.features.tracking.TrackingRefreshIntent
import com.nuvio.app.features.trakt.FakeTraktSyncRemote
import com.nuvio.app.features.trakt.MemoryTraktSyncStore
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktConnectionMode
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

/** A failed Trakt sync must not outlive the keys, the connection or the profile it failed for (r013 R1-3, T-5). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TraktSyncErrorTest {
    private val remote = FakeTraktSyncRemote()
    private lateinit var store: MemoryTraktSyncStore

    @Before
    fun failASync() = runBlocking {
        store = resetTraktSyncRepository(remote)
        store.seed(syncedSnapshot(shows = listOf(truthBeTold)))
        reloadTraktSyncRepository()
        remote.fail = true
        TraktSyncRepository.refresh(TrackingRefreshIntent.USER_INITIATED)
        assertEquals("offline", TraktSyncRepository.state.value.errorMessage)
    }

    @After
    fun reset() {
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

        runBlocking { disconnectTraktAndAwait() }

        assertNoSyncError()
    }

    /** Already covered on main: `TraktSyncRepository.onProfileChanged()` resets the state. */
    @Test
    fun `a profile change clears the sync error`() = runBlocking {
        store.profile = 2

        TrackingProviderRegistry.onProfileChanged()
        TraktSyncRepository.awaitLoaded()

        assertNoSyncError()
    }

    private fun assertNoSyncError() {
        val state = TraktSyncRepository.state.value
        assertNull(state.errorMessage)
        assertNull(state.failedAtEpochMs)
    }
}
