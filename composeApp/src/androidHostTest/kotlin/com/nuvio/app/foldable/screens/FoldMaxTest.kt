package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.AppEnvironment
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.collection.builtin.BuiltInCollectionSource
import com.nuvio.app.features.friends.FriendsContent
import com.nuvio.app.features.friends.FriendsUiState
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.library.LibraryLayoutMode
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.foldable.MiniPlayerSession
import com.nuvio.app.foldable.glass.FoldGlassLiveBudget
import com.nuvio.app.foldable.glass.FoldGlassLiveSlots
import com.nuvio.app.foldable.glass.FoldGlassShaderCache
import com.nuvio.app.foldable.glass.FoldPageGlass
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.CollectionsRoute
import com.nuvio.app.navigation.DetailRoute
import com.nuvio.app.navigation.TabsRoute
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

/** Every kind of page in the normal and the AMOLED look, on the real lens. Writes `max-<screen>[-amoled]_<device>.png`. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldMaxTest(private val device: FoldDevice, private val amoled: Boolean) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun setUp() {
        System.setProperty(RenderMode, "hardware")
        FoldGlassShaderCache.resetForTest()
        MiniPlayerSession.dismiss()
        ThemeSettingsRepository.setAmoled(amoled)
    }

    @After
    fun reset() {
        System.clearProperty(RenderMode)
        ThemeSettingsRepository.setAmoled(false)
    }

    @Test
    fun home() = app("home")

    @Test
    fun search() = app("search", tab = "Search")

    @Test
    fun library() = withSavedLibrary(LibraryLayoutMode.VERTICAL) { app("library", tab = "Library") }

    @Test
    fun settings() = app("settings", tab = "Profile")

    @Test
    fun title() = app("title", DetailRoute(type = "series", id = "fx-s1"))

    @Test
    fun liveTv() {
        val liveTv = FixtureLiveTv()
        initializeAppPlatforms()
        liveTv.start()
        try {
            liveTv.addPlaylist()
            app("live-tv", tab = "Live TV")
        } finally {
            liveTv.stop()
        }
    }

    @Test
    fun friends() = page("friends") {
        FriendsContent(FriendsUiState(1, joined = true, snapshot = FixtureFriends), emptySet(), "", {}, { _, _, _, _ -> }, {})
    }

    @Test
    fun collectionsOnHome() = withBuiltIns {
        app("home-collections") {
            scrollTo("In the mood for")
            advance(800)
        }
    }

    @Test
    fun collections() = withBuiltIns { app("collections", CollectionsRoute("Collections")) }

    private fun withBuiltIns(block: () -> Unit) {
        initializeAppPlatforms()
        installFixtureAddon()
        runBlocking { AddonRepository.addAddon(fixtures.genresManifestUrl) }
        BuiltInCollectionSource.start()
        try {
            block()
        } finally {
            BuiltInCollectionSource.stop()
            CollectionRepository.setCollections(emptyList())
            AddonRepository.removeAddon(fixtures.genresManifestUrl)
            HomeCatalogSettingsRepository.clearLocalState()
        }
    }

    private fun page(screen: String, content: @Composable () -> Unit) = FoldWindow(compose, publisher, device).use { window ->
        window.warmUpGraphics()
        initializeAppPlatforms()
        window.show { AppEnvironment { FoldPageGlass { Box(Modifier.fillMaxSize()) { content() } } } }
        window.advance(1_500)
        window.finish(screen)
    }

    private fun app(screen: String, route: AppRoute = TabsRoute, tab: String? = null, before: FoldWindow.() -> Unit = {}) =
        FoldWindow(compose, publisher, device).use { window ->
            window.warmUpGraphics()
            window.showApp(route = route, tab = tab)
            window.before()
            window.finish(screen)
        }

    private fun FoldWindow.finish(screen: String) {
        repeat(3) { settleImages() }
        advance(700)
        capture(if (amoled) "max-$screen-amoled" else "max-$screen")
        assertTrue(FoldGlassLiveSlots.queued <= FoldGlassLiveBudget, "$screen holds ${FoldGlassLiveSlots.queued} live surfaces")
    }

    companion object {
        private const val RenderMode = "robolectric.pixelCopyRenderMode"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} amoled={1}")
        fun looks(): List<Array<Any>> = listOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldCover).flatMap { listOf(arrayOf(it, false), arrayOf(it, true)) }
    }
}
