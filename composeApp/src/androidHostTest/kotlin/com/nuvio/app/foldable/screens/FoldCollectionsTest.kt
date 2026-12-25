package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.collection.builtin.BuiltInCollectionSource
import com.nuvio.app.features.collection.builtin.BuiltInLabels
import com.nuvio.app.features.collection.builtin.BuiltInMoment
import com.nuvio.app.features.collection.builtin.buildBuiltInCollections
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.CollectionsRoute
import com.nuvio.app.navigation.FolderDetailRoute
import com.nuvio.app.navigation.TabsRoute
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The built-in collections through the real app: Home, a held tile, arranging, a folder and the manager. Writes `col-*.png`. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldCollectionsTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @After
    fun reset() {
        BuiltInCollectionSource.stop()
        CollectionRepository.setCollections(emptyList())
        TmdbSettingsRepository.setApiKey("")
        AddonRepository.removeAddon(fixtures.genresManifestUrl)
        HomeCatalogSettingsRepository.clearLocalState()
    }

    /** With a genre addon and a TMDB key all five rows are there without anyone making them. */
    @Test
    fun home() = app(tmdb = true) {
        mapOf("genres" to "Genres", "moods" to "In the mood for", "decades" to "Through the decades", "studios" to "Studios", "franchises" to "Franchises").forEach { (name, row) ->
            scrollTo(row)
            advance(800)
            settleImages()
            capture("col-home-$name")
        }
    }

    /** Without a key: today's top titles on the tiles, the season under them, and a mark on what is trending. */
    @Test
    fun trending() = app {
        advanceUntil { BuiltInCollectionSource.tiles.value.covers.isNotEmpty() }
        scrollTo("Trending now")
        repeat(3) { settleImages() }
        capture("col-trending")
        scrollTo("Christmas") // fails when it isn't there
        val covers = BuiltInCollectionSource.tiles.value.covers
        assertEquals(setOf("trending-movies", "trending-series", "trending-new-movies"), covers.keys)
        assertEquals(3, covers.values.toSet().size) // never the same title twice
        // Most of the fixture's titles are dramas.
        assertEquals("genre-drama", CollectionRepository.getCollection("nuvio-builtin-genres")!!.folders.first().id)
        scrollTo("In the mood for")
        advance(800)
        capture("col-trending-genres")
    }

    /** Christmas as someone with a TMDB key sees it. TMDB can't be asked here, so its keyword is filled in. */
    @Test
    fun christmas() = app {
        BuiltInCollectionSource.stop()
        val labels = BuiltInLabels("Movies", "Series", { "The best of $it" }) { runBlocking { getString(it) } }
        val moment = BuiltInMoment("2026-12-24", keywords = mapOf("christmas" to 1))
        CollectionRepository.setBuiltIns(buildBuiltInCollections(emptyList(), hasTmdbKey = true, labels, moment))
        advance(1_000)
        scrollTo("Christmas")
        capture("col-christmas")
        assertEquals(7, CollectionRepository.getCollection("nuvio-builtin-season-christmas")!!.folders.size)
    }

    /** The same Home on another day. */
    @Test
    fun halloween() = app(today = "2026-10-20", tmdb = true) {
        scrollTo("Halloween")
        settleImages()
        capture("col-halloween")
        assertFalse(hasText("Christmas"))
    }

    /** Hold a tile: posters, then Surprise me picks one. */
    @Test
    fun peekAndSurprise() = app {
        hold("Action")
        repeat(3) { settleImages() }
        capture("col-peek")
        tapText("Surprise me")
        advance(2_500)
        settleImages()
        capture("col-surprise")
        assertFalse(hasText("Surprise me"), "nothing was picked")
    }

    /** Taking a tile out and Done saves the person's own version; restoring it brings the built-in one back. */
    @Test
    fun arrange() = app {
        hold("Action")
        tapText("Rearrange tiles")
        settleImages()
        capture("col-arrange")
        tap("Remove Action")
        tapText("Done")
        val own = CollectionRepository.ownCollections.value.single()
        assertEquals("nuvio-builtin-genres", own.id)
        assertTrue(own.folders.none { it.id == "genre-action" })
        assertEquals(own.folders.map { it.id }, CollectionRepository.getCollection("nuvio-builtin-genres")!!.folders.map { it.id })
    }

    /** A finger holds a tile and carries it past the next one. */
    @Test
    fun drag() = app {
        hold("Action")
        tapText("Rearrange tiles")
        val tile = { title: String -> compose.onNodeWithContentDescription("Remove $title").onParent() }
        val from = tile("Action").fetchSemanticsNode().boundsInRoot.center
        val to = tile("Comedy").fetchSemanticsNode().boundsInRoot.center
        tile("Action").performTouchInput { down(center) }
        advance(700)
        repeat(12) {
            tile("Action").performTouchInput { moveBy((to - from) / 10f) }
            advance(50)
        }
        capture("col-drag")
        tile("Action").performTouchInput { up() }
        advance(600)
        tapText("Done")
        val order = CollectionRepository.ownCollections.value.single().folders.map { it.id }
        assertEquals(order.indexOf("genre-comedy") + 1, order.indexOf("genre-action"))
    }

    /** A tile leans towards the finger on it. */
    @Test
    fun tilt() = app {
        scrollTo("Genres")
        compose.onAllNodes(hasContentDescription("Comedy"))[0].performTouchInput { down(bottomRight * 0.85f) }
        advance(300)
        capture("col-tilt")
        compose.onAllNodes(hasContentDescription("Comedy"))[0].performTouchInput { cancel() }
    }

    @Test
    fun hide() = app {
        hold("Action")
        tapText("Hide from Home")
        assertFalse(HomeCatalogSettingsRepository.uiState.value.items.first { it.key == "collection_nuvio-builtin-genres" }.enabled)
    }

    @Test
    fun folder() = app(route = FolderDetailRoute("nuvio-builtin-genres", "genre-scifi", "Genres")) {
        repeat(2) { settleImages() }
        capture("col-folder")
        assertTrue(compose.onAllNodes(hasContentDescription("Surprise me")).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun manager() = app(route = CollectionsRoute("Collections")) { capture("col-manager") }

    /** No addon and no key: the guide comes first, and the tiles say what they need. */
    @Test
    fun firstRun() = app(addons = false) {
        capture("col-first-home")
        scrollTo("In the mood for")
        capture("col-first-moods")
        scrollTo("Genres")
        tap("Action")
        advance(1_500)
        capture("col-first-folder")
        assertTrue(hasText("Add a TMDB key"))
    }

    private fun FoldWindow.hold(tile: String) {
        scrollTo("Genres")
        val tileNode = hasContentDescription(tile) and SemanticsMatcher("can be held") { it.config.getOrNull(SemanticsActions.OnLongClick) != null }
        compose.onAllNodes(tileNode)[0].performSemanticsAction(SemanticsActions.OnLongClick)
        advance(1_500)
    }

    private fun app(
        route: AppRoute = TabsRoute,
        tmdb: Boolean = false,
        addons: Boolean = true,
        today: String = "2026-12-24",
        check: FoldWindow.() -> Unit,
    ) = FoldWindow(compose, publisher, device).use { window ->
        initializeAppPlatforms()
        if (addons) {
            installFixtureAddon()
            runBlocking { AddonRepository.addAddon(fixtures.genresManifestUrl) }
        }
        TmdbSettingsRepository.setApiKey(if (tmdb) "not-a-key" else "")
        BuiltInCollectionSource.today = { today }
        BuiltInCollectionSource.start()
        window.advanceUntil { CollectionRepository.collections.value.isNotEmpty() }
        window.showApp(route = route, withAddon = addons)
        window.check()
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun devices() = listOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldCover, FoldDevice.FoldInnerBook)
    }
}
