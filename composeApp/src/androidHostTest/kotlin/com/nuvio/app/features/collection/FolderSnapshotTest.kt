package com.nuvio.app.features.collection

import android.app.Application
import android.content.Context
import androidx.startup.AppInitializer
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.auth.isAnonymous
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.storage.PlatformLocalAccountDataCleaner
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.ProfileStorage
import com.russhwolf.settings.SettingsInitializer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * N7: a folder opened again shows its last posters at once, from memory or from disk after a restart, then refreshes
 * them in place. One add-on catalog from a MockWebServer feeds the folder.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FolderSnapshotTest {
    private val catalog = TestCatalog()

    @BeforeTest
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        listOf("nuvio_addons", "nuvio_collections", "nuvio_collection_mobile_settings").forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        AddonStorage.initialize(context)
        CollectionStorage.initialize(context)
        CollectionMobileSettingsStorage.initialize(context)
        AddonRepository.clearLocalState()
        CollectionMobileSettingsRepository.clearLocalState()
        CollectionRepository.clearLocalState()
        FolderDetailRepository.clear()
        FolderDetailRepository.forgetSnapshotsInMemory()
    }

    @AfterTest
    fun reset() {
        FolderDetailRepository.clear()
        FolderDetailRepository.forgetSnapshotsInMemory()
        CollectionRepository.clearLocalState()
        AddonRepository.clearLocalState()
    }

    @Test
    fun `a folder opened again shows its last posters at once, then refreshes them`() = withFolder {
        open()
        awaitItems(listOf("A", "B"))
        FolderDetailRepository.clear() // leaving the folder

        catalog.names = listOf("A", "B", "C")
        catalog.delayMs = 1_500
        reopen()
        val shown = FolderDetailRepository.uiState.value
        assertEquals(listOf("A", "B"), shown.selectedTab?.items?.map { it.name }, "the saved posters show before any request")
        assertFalse(shown.selectedTab!!.isLoading, "a restored tab is not a loading skeleton")
        assertFalse(shown.isLoading)

        awaitItems(listOf("A", "B", "C"))
    }

    @Test
    fun `after a restart the snapshot comes from disk`() = withFolder {
        open()
        awaitItems(listOf("A", "B"))
        FolderDetailRepository.clear()
        FolderDetailRepository.forgetSnapshotsInMemory()

        catalog.delayMs = 1_500
        reopen()
        assertEquals(listOf("A", "B"), FolderDetailRepository.uiState.value.selectedTab?.items?.map { it.name })
        val saved = RuntimeEnvironment.getApplication()
            .getSharedPreferences("nuvio_collections", Context.MODE_PRIVATE)
            .getString("folder_snapshot_${ProfileRepository.activeProfileId}", null)
        assertTrue(saved != null && "\"A\"" in saved, "the snapshot is kept under the active profile: $saved")
    }

    @Test
    fun `a failed refresh keeps the saved posters without an error`() = withFolder {
        open()
        awaitItems(listOf("A", "B"))
        FolderDetailRepository.clear()

        catalog.fail = true
        reopen()
        withTimeout(5_000) { while (catalog.failures == 0) kotlinx.coroutines.delay(20) }
        kotlinx.coroutines.delay(200)
        val tab = FolderDetailRepository.uiState.value.selectedTab!!
        assertEquals(listOf("A", "B"), tab.items.map { it.name })
        assertNull(tab.error)
    }

    @Test
    fun `only the folder opened last is restored, and an empty folder is never saved`() = withFolder {
        open()
        awaitItems(listOf("A", "B"))
        FolderDetailRepository.clear()
        catalog.delayMs = 1_500
        FolderDetailRepository.initialize(COLLECTION, OTHER_FOLDER)
        assertTrue(FolderDetailRepository.uiState.value.selectedTab?.items.isNullOrEmpty(), "another folder starts empty")
        FolderDetailRepository.clear() // left before anything loaded: the first folder's snapshot stays

        reopen()
        assertEquals(listOf("A", "B"), FolderDetailRepository.uiState.value.selectedTab?.items?.map { it.name })
    }

    @Test
    fun `a snapshot round-trips the tab keys, the selected tab and the poster fields`() {
        val folder = CollectionFolder(id = FOLDER, title = "Movies")
        val tab = FolderTab(label = "Top", sourceKey = "addon:test:movie:top", isLoading = false, items = listOf(
            com.nuvio.app.features.home.MetaPreview(id = "tt1", type = "movie", name = "A", poster = "https://img/a.jpg",
                posterShape = com.nuvio.app.features.home.PosterShape.Landscape, releaseInfo = "2024", imdbRating = "7.1"),
        ))
        val all = FolderTab(label = "All", isAllTab = true, isLoading = false, items = tab.items)
        val state = FolderDetailUiState(folder = folder, tabs = listOf(all, tab), selectedTabIndex = 1)
        val snapshot = state.toSnapshot(COLLECTION)!!
        assertEquals(listOf("all", "addon:test:movie:top"), snapshot.tabs.map { it.key })

        val fresh = listOf(all.copy(items = emptyList(), isLoading = true), tab.copy(items = emptyList(), isLoading = true))
        val restored = fresh.restoredFrom(snapshot)
        assertEquals(tab.items, restored[1].items)
        assertFalse(restored[1].isLoading)
        assertEquals(1, snapshot.selectedTabIndex)
        assertNull(FolderDetailUiState(folder = folder, tabs = fresh).toSnapshot(COLLECTION), "no posters, no snapshot")
    }

    @Test
    fun `two profiles never see each other's folder snapshot`() = withFolder {
        open()
        awaitItems(listOf("A", "B"))
        FolderDetailRepository.clear()
        assertTrue(FolderDetailRepository.hasSnapshotInMemory(1))
        try {
            switchTo(2)
            catalog.delayMs = 1_500
            FolderDetailRepository.initialize(COLLECTION, FOLDER)
            assertEquals(FOLDER, FolderDetailRepository.uiState.value.folder?.id, "profile 2 opens the same folder")
            val shown = FolderDetailRepository.uiState.value.tabs.flatMap { tab -> tab.items.map { it.name } }
            assertTrue(shown.isEmpty(), "profile 2 is not shown profile 1's posters: $shown")
            assertFalse(FolderDetailRepository.hasSnapshotInMemory(2))
            assertNull(savedSnapshot(2))
            FolderDetailRepository.clear()
            switchTo(1)
            reopen()
            assertEquals(listOf("A", "B"), FolderDetailRepository.uiState.value.selectedTab?.items?.map { it.name })
        } finally {
            ProfileRepository.selectProfile(1)
        }
    }

    @Test
    fun `deleting a profile removes its folder snapshot from memory and disk, and keeps the others'`() = withFolder {
        open()
        awaitItems(listOf("A", "B"))
        FolderDetailRepository.clear()
        // Profile 2 opened the same folder earlier: the same posters, under its own key.
        snapshotPreferences().edit().putString("folder_snapshot_2", savedSnapshot(1)).commit()
        val context = RuntimeEnvironment.getApplication()
        AppInitializer.getInstance(context).initializeComponent(SettingsInitializer::class.java)
        AuthStorage.initialize(context)
        ServerConfigurationStorage.initialize(context)
        ProfileStorage.initialize(context)
        AuthStorage.clearAnonymousUserId()
        AuthRepository.signInAnonymously()
        try {
            switchTo(2)
            catalog.delayMs = 1_500
            reopen()
            assertEquals(listOf("A", "B"), FolderDetailRepository.uiState.value.selectedTab?.items?.map { it.name })
            FolderDetailRepository.clear()
            assertTrue(FolderDetailRepository.hasSnapshotInMemory(2), "profile 2's snapshot was read into memory")
            switchTo(1)
            assertTrue(AuthRepository.state.value.isAnonymous, "a local profile, deleted on this device only")

            ProfileRepository.deleteProfile(2)

            assertFalse(FolderDetailRepository.hasSnapshotInMemory(2), "gone from memory")
            assertNull(savedSnapshot(2), "gone from disk")
            assertTrue(FolderDetailRepository.hasSnapshotInMemory(1), "profile 1 keeps its snapshot")
            assertTrue(savedSnapshot(1) != null)
        } finally {
            AuthStorage.clearAnonymousUserId()
            AuthRepository.reinitialize()
            ProfileRepository.clearInMemory()
            ProfileRepository.selectProfile(1)
        }
    }

    @Test
    fun `sign-out empties the in-memory snapshots without saving the open folder again, and the wipe removes disk`() =
        withFolder {
            PlatformLocalAccountDataCleaner.initialize(RuntimeEnvironment.getApplication())
            open()
            awaitItems(listOf("A", "B"))
            FolderDetailRepository.clear()
            open() // a folder is still open when the account signs out
            assertTrue(FolderDetailRepository.hasSnapshotInMemory(1))

            // LocalAccountDataCleaner.wipe(): the platform wipe first, then the in-memory state.
            PlatformLocalAccountDataCleaner.wipe()
            FolderDetailRepository.clearLocalState()

            assertFalse(FolderDetailRepository.hasSnapshotInMemory(1), "memory map emptied")
            assertNull(savedSnapshot(1), "disk copy wiped, and not saved again by closing the folder")
            assertNull(FolderDetailRepository.uiState.value.folder)

            catalog.delayMs = 1_500
            FolderDetailRepository.initialize(COLLECTION, FOLDER)
            assertTrue(
                FolderDetailRepository.uiState.value.selectedTab?.items.isNullOrEmpty(),
                "the next account in the same slot is not shown the last one's posters",
            )
        }

    private fun snapshotPreferences() =
        RuntimeEnvironment.getApplication().getSharedPreferences("nuvio_collections", Context.MODE_PRIVATE)

    private fun savedSnapshot(profileId: Int): String? =
        snapshotPreferences().getString("folder_snapshot_$profileId", null)

    private suspend fun open() {
        FolderDetailRepository.initialize(COLLECTION, FOLDER)
    }

    /**
     * Opens [FOLDER] again, expecting its snapshot back. The add-on and the profile are process-wide, so a leftover
     * scope of an earlier class can change them; this puts the add-on back and names a changed precondition instead
     * of failing on an empty folder.
     */
    private suspend fun reopen() {
        val profile = ProfileRepository.activeProfileId
        installFolder()
        assertEquals(profile, ProfileRepository.activeProfileId, "the active profile changed under the test")
        assertNotNull(savedSnapshot(profile), "no snapshot on disk for profile $profile")
        FolderDetailRepository.initialize(COLLECTION, FOLDER)
    }

    private suspend fun awaitItems(names: List<String>) {
        withTimeout(5_000) {
            FolderDetailRepository.uiState.first { state ->
                !state.isLoading && state.selectedTab?.items?.map { it.name } == names
            }
        }
    }

    private fun withFolder(test: suspend () -> Unit): Unit = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = catalog
            server.start()
            manifestUrl = server.url("/manifest.json").toString()
            installFolder()
            test()
        }
    }

    private var manifestUrl = ""

    /** The add-on and the collection, for the active profile. */
    private suspend fun installFolder() {
        AddonStorage.saveInstalledAddonUrls(ProfileRepository.activeProfileId, listOf(manifestUrl))
        AddonRepository.initialize()
        withTimeout(5_000) { AddonRepository.uiState.first { state -> state.addons.any { it.manifest?.id == "test" } } }
        val source = CollectionSource(addonId = "test", type = "movie", catalogId = "top")
        CollectionRepository.setCollections(listOf(Collection(
            id = COLLECTION,
            title = "Picks",
            showAllTab = false,
            folders = listOf(
                CollectionFolder(id = FOLDER, title = "Movies", sources = listOf(source)),
                CollectionFolder(id = OTHER_FOLDER, title = "More", sources = listOf(source)),
            ),
        )))
    }

    /** Switches to [profileIndex] with the same add-on and folder installed, so only the snapshot differs. */
    private suspend fun switchTo(profileIndex: Int) {
        AddonStorage.saveInstalledAddonUrls(profileIndex, listOf(manifestUrl))
        ProfileRepository.selectProfile(profileIndex)
        installFolder()
    }

    /** The add-on: a manifest with one catalog, whose posters, delay and failure the test sets. */
    private class TestCatalog : Dispatcher() {
        @Volatile var names = listOf("A", "B")
        @Volatile var delayMs = 0L
        @Volatile var fail = false
        @Volatile var failures = 0

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.requestUrl?.encodedPath.orEmpty()
            return when {
                path.endsWith("/manifest.json") -> json("""
                    {"id":"test","name":"Catalogs","description":"","version":"1","resources":["catalog"],
                     "types":["movie"],"catalogs":[{"type":"movie","id":"top","name":"Top"}]}
                """.trimIndent())
                path.startsWith("/catalog/movie/top") -> if (fail) {
                    failures++
                    MockResponse().setResponseCode(500).setHeader("Cache-Control", "no-store")
                } else {
                    val metas = names.joinToString(",") { """{"id":"id-$it","type":"movie","name":"$it"}""" }
                    json("""{"metas":[$metas]}""").setBodyDelay(delayMs, TimeUnit.MILLISECONDS)
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        private fun json(body: String) = MockResponse()
            .setHeader("Content-Type", "application/json")
            .setHeader("Cache-Control", "no-store")
            .setBody(body)
    }

    private companion object {
        const val COLLECTION = "picks"
        const val FOLDER = "movies"
        const val OTHER_FOLDER = "more"
    }
}
