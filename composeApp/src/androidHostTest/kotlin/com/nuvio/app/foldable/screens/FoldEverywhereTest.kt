package com.nuvio.app.foldable.screens

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.AppEnvironment
import com.nuvio.app.CatalogLaunch
import com.nuvio.app.CatalogLaunchStore
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.calendar.CalendarEpisode
import com.nuvio.app.features.calendar.CalendarMonth
import com.nuvio.app.features.calendar.CalendarPhoneLayout
import com.nuvio.app.features.calendar.CalendarSeries
import com.nuvio.app.features.calendar.CalendarViewMode
import com.nuvio.app.features.calendar.CalendarWideLayout
import com.nuvio.app.features.calendar.buildCalendarUiState
import com.nuvio.app.core.time.isoDateFromEpochDay
import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionCatalogSource
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.details.EntityBrowseContent
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.PersonDetail
import com.nuvio.app.features.details.PersonDetailContent
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.downloads.DownloadsStorage
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryLayoutMode
import com.nuvio.app.features.party.ActiveParty
import com.nuvio.app.features.party.PartyContent
import com.nuvio.app.features.party.PartyMedia
import com.nuvio.app.features.party.PartyMember
import com.nuvio.app.features.party.PartyPage
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamLaunch
import com.nuvio.app.features.streams.StreamLaunchStore
import com.nuvio.app.features.tmdb.TmdbEntityBrowseData
import com.nuvio.app.features.tmdb.TmdbEntityHeader
import com.nuvio.app.features.tmdb.TmdbEntityKind
import com.nuvio.app.features.tmdb.TmdbEntityMediaType
import com.nuvio.app.features.tmdb.TmdbEntityRail
import com.nuvio.app.features.tmdb.TmdbEntityRailType
import com.nuvio.app.foldable.MiniPlayerSession
import com.nuvio.app.foldable.glass.FoldGlassLiveBudget
import com.nuvio.app.foldable.glass.FoldGlassLiveSlots
import com.nuvio.app.foldable.glass.FoldGlassPreference
import com.nuvio.app.foldable.glass.FoldGlassSettings
import com.nuvio.app.foldable.glass.FoldGlassShaderCache
import com.nuvio.app.foldable.glass.FoldPageArt
import com.nuvio.app.foldable.glass.FoldPageGlass
import com.nuvio.app.features.settings.NavBarStyle
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.navigation.AddonsSettingsRoute
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.CatalogRoute
import com.nuvio.app.navigation.CollectionEditorRoute
import com.nuvio.app.navigation.CollectionsRoute
import com.nuvio.app.navigation.DownloadsRoute
import com.nuvio.app.navigation.FolderDetailRoute
import com.nuvio.app.navigation.PersonDetailRoute
import com.nuvio.app.navigation.SettingsPageRoute
import com.nuvio.app.navigation.StreamRoute
import com.nuvio.app.navigation.TabsRoute
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

/** The pages that had no glass before round 26, on the real lens. Writes `all-<screen>_<device>.png` beside the matrix. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldEverywhereTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun drawInHardware() {
        System.setProperty(RenderMode, "hardware")
        FoldGlassShaderCache.resetForTest()
        MiniPlayerSession.dismiss()
    }

    @After
    fun reset() {
        System.clearProperty(RenderMode)
        FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
        ThemeSettingsRepository.setAmoled(false)
        ThemeSettingsRepository.setNavBarStyle(NavBarStyle.ADAPTIVE)
    }

    @Test
    fun search() = app("search", tab = "Search")

    @Test
    fun searchResults() = app("search-results", tab = "Search") {
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("the")
        advance(2_500)
        settleImages()
    }

    @Test
    fun library() = withSavedLibrary(LibraryLayoutMode.HORIZONTAL) { app("library", tab = "Library") }

    @Test
    fun libraryGrid() = withSavedLibrary(LibraryLayoutMode.VERTICAL) { app("library-grid", tab = "Library") }

    @Test
    fun librarySolid() = withSavedLibrary(LibraryLayoutMode.VERTICAL) {
        FoldGlassSettings.setPreference(FoldGlassPreference.Solid)
        app("library-solid", tab = "Library")
    }

    @Test
    fun libraryAmoled() = withSavedLibrary(LibraryLayoutMode.VERTICAL) {
        ThemeSettingsRepository.setAmoled(true)
        app("library-amoled", tab = "Library")
    }

    @Test
    fun libraryEmpty() = app("library-empty", tab = "Library")

    @Test
    fun catalog() = app("catalog", CatalogRoute(CatalogLaunchStore.put(CatalogLaunch("Popular", "Movies", CatalogTarget.Addon(fixtures.manifestUrl, "movie", "popular")))))

    @Test
    fun streams() {
        initializeAppPlatforms()
        installFixtureAddon()
        MetaDetailsRepository.load("series", "fx-s1")
        repeat(100) {
            if (MetaDetailsRepository.uiState.value.meta?.id != "fx-s1") Thread.sleep(50).also { shadowOf(Looper.getMainLooper()).idle() }
        }
        app("streams", StreamRoute(StreamLaunchStore.put(episodeLaunch())))
    }

    @Test
    fun streamsEmpty() = app("streams-empty", StreamRoute(StreamLaunchStore.put(episodeLaunch().copy(videoId = "fx-s2:1:1"))))

    private fun episodeLaunch() = fixtures.details("fx-s1").let {
        val episode = fixtures.episodes("fx-s1").first()
        StreamLaunch(
            profileId = ProfileRepository.activeProfileId, type = "series", videoId = episode.id, parentMetaId = it.id,
            parentMetaType = "series", title = it.name, poster = it.poster, background = it.background, seasonNumber = 1,
            episodeNumber = 1, episodeTitle = episode.title, episodeThumbnail = episode.thumbnail, manualSelection = true,
        )
    }

    @Test
    fun downloads() {
        val items = fixtures.libraryItems(3).mapIndexed { index, item ->
            """{"id":"d$index","contentType":"movie","parentMetaId":"${item.id}","parentMetaType":"movie","videoId":"${item.id}",
            "title":"${item.name}","poster":"${item.poster}","background":"${item.banner}","streamTitle":"1080p WEB","providerName":"Fixture",
            "sourceUrl":"http://localhost/$index","localFileUri":"file:///tmp/$index.mp4","fileName":"$index.mp4",
            "status":"${if (index == 0) "Paused" else "Completed"}","downloadedBytes":734003200,"totalBytes":1468006400,
            "createdAtEpochMs":1,"updatedAtEpochMs":1}"""
        }
        initializeAppPlatforms()
        DownloadsStorage.initialize(RuntimeEnvironment.getApplication())
        DownloadsStorage.savePayload("""{"items":[${items.joinToString()}]}""")
        DownloadsRepository.onProfileChanged()
        try {
            app("downloads", DownloadsRoute(), clearOfHinge = true)
        } finally {
            DownloadsStorage.savePayload("")
            DownloadsRepository.onProfileChanged()
        }
    }

    @Test
    fun collections() = withCollection { app("collections", CollectionsRoute("Collections"), clearOfHinge = true) }

    @Test
    fun collectionEditor() = withCollection { app("collection-editor", CollectionEditorRoute("c1", "Weekend"), clearOfHinge = true) }

    @Test
    fun folder() = withCollection { app("folder", FolderDetailRoute("c1", "f1", "Weekend")) }

    private fun withCollection(block: () -> Unit) {
        val source = CollectionCatalogSource(addonId = "fixture", type = "movie", catalogId = "popular")
        val folders = fixtures.libraryItems(2).mapIndexed { index, item ->
            CollectionFolder(id = "f${index + 1}", title = item.name, coverImageUrl = item.banner, catalogSources = listOf(source))
        }
        CollectionRepository.setCollections(listOf(Collection(id = "c1", title = "Weekend", folders = folders)))
        try {
            block()
        } finally {
            CollectionRepository.setCollections(emptyList())
        }
    }

    @Test
    fun addons() = app("addons", AddonsSettingsRoute(), clearOfHinge = true)

    @Test
    fun settingsPlayback() = app("settings-playback", SettingsPageRoute("Playback", "Playback"))

    @Test
    fun settingsAppearance() = app("settings-look", SettingsPageRoute("Appearance", "Appearance"))

    @Test
    fun settings() = app("settings", tab = "Profile")

    @Test
    fun classicBar() = app("classic-bar", tab = "Library") {
        ThemeSettingsRepository.setNavBarStyle(NavBarStyle.CLASSIC)
        advance(700)
    }

    @Test
    fun loadFailed() = app("error", PersonDetailRoute(1, "Mara Ellison"))

    @Test
    fun toast() = app("toast", tab = "Search") {
        NuvioToastController.show("Saved to your library")
        advance(600)
    }

    @Test
    fun calendar() {
        val today = 20_454L
        val series = listOf("fx-s1", "fx-s2").mapIndexed { index, id ->
            val details = fixtures.details(id)
            val episodes = fixtures.episodes(id).take(6).mapIndexed { number, it ->
                CalendarEpisode(it.id, 1, number + 1, it.title, isoDateFromEpochDay(today + number * 5 + index), it.thumbnail)
            }
            CalendarSeries(id, "series", details.name, details.poster, details.background, episodes = episodes, fetchedAt = 0, nextRefreshAt = 0)
        }
        val state = buildCalendarUiState(series, today, isRefreshing = false, hasRefreshed = true)
        page("calendar", art = series[0].background) {
            if (device.widthDp > 600) {
                CalendarWideLayout(state, CalendarViewMode.MONTH, CalendarMonth.of(today), today, 1, {}, {}, {}, {}, {})
            } else {
                CalendarPhoneLayout(state, CalendarViewMode.MONTH, CalendarMonth.of(today), today, 1, {}, {}, {}, {}, {})
            }
        }
    }

    @Test
    fun person() = page("person", art = photo) {
        PersonDetailContent(
            PersonDetail(1, "Mara Ellison", "An actor who began on the stage and moved to the screen.", "1984-04-02", null, "Lisbon", photo, "Acting", titles, titles),
            emptySet(), emptySet(), {}, avatarTransitionKey = "avatar",
        )
    }

    @Test
    fun studio() = page("studio", art = titles[2].poster) {
        EntityBrowseContent(
            TmdbEntityBrowseData(
                TmdbEntityHeader(1, TmdbEntityKind.COMPANY, "Northlight Pictures", null, "PT", "Lisbon", "An independent studio."),
                TmdbEntityRailType.entries.map { TmdbEntityRail(TmdbEntityMediaType.MOVIE, it, titles) },
            ),
            "movie", emptySet(), emptySet(), {},
        )
    }

    @Test
    fun party() = page("party", art = titles[4].banner) {
        val members = listOf("Mara", "Theo").mapIndexed { index, name -> PartyMember(id = "$index", displayName = name) }
        val media = PartyMedia("movie", titles[4].id, "movie", title = titles[4].name, poster = titles[4].poster, background = titles[4].banner)
        PartyPage({}) {
            Box(Modifier.verticalScroll(rememberScrollState())) { PartyContent(ActiveParty("p", "FOLD26", "0", "0", members, emptyMap(), media, 8, true), {}) }
        }
    }

    private val titles get() = fixtures.libraryItems(8).map { MetaPreview(it.id, it.type, it.name, it.poster, it.banner, releaseInfo = it.releaseInfo) }
    private val photo get() = titles[5].poster

    /** A page that needs an account or a service, on its own. */
    private fun page(screen: String, art: String?, content: @Composable () -> Unit) = FoldWindow(compose, publisher, device).use { window ->
        window.warmUpGraphics()
        initializeAppPlatforms()
        window.show {
            AppEnvironment {
                FoldPageGlass {
                    FoldPageArt { art }
                    Box(Modifier.fillMaxSize()) { content() }
                }
            }
        }
        window.advance(1_500)
        window.finish(screen)
    }

    /** With [clearOfHinge], nothing that can be tapped may lie across a bent hinge. */
    private fun app(
        screen: String,
        route: AppRoute = TabsRoute,
        tab: String? = null,
        clearOfHinge: Boolean = false,
        before: FoldWindow.() -> Unit = {},
    ) =
        FoldWindow(compose, publisher, device).use { window ->
            window.warmUpGraphics()
            window.showApp(route = route, tab = tab)
            window.before()
            window.finish(screen)
            if (clearOfHinge) window.assertClearOfHinge(hasClickAction())
        }

    private fun FoldWindow.finish(screen: String) {
        repeat(3) { settleImages() }
        advance(700)
        capture("all-$screen")
        assertTrue(FoldGlassLiveSlots.queued <= FoldGlassLiveBudget, "$screen holds ${FoldGlassLiveSlots.queued} live surfaces")
    }

    companion object {
        private const val RenderMode = "robolectric.pixelCopyRenderMode"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun devices() = listOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldCover, FoldDevice.FoldInnerBook)
    }
}
