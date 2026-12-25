package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.AppEnvironment
import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LibraryLayoutMode
import com.nuvio.app.features.themestore.SkinChoice
import com.nuvio.app.features.themestore.SkinFolders
import com.nuvio.app.features.themestore.SkinHome
import com.nuvio.app.features.themestore.SkinHomeScroll
import com.nuvio.app.features.themestore.SkinHomeState
import com.nuvio.app.features.themestore.SkinRepository
import com.nuvio.app.features.themestore.SkinTitles
import com.nuvio.app.features.themestore.Skins
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.foldable.FoldProfileStorage
import com.nuvio.app.navigation.DetailRoute
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The app's own pages in every version of every theme, and a Home with everything a user can have on it. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkinPagesTest(private val stored: String, private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private val choice: SkinChoice = Skins.decode(stored)
    private val name = stored.replace('/', '-').lowercase()

    @Before
    fun storage() = FoldProfileStorage.initialize(RuntimeEnvironment.getApplication())

    @After
    fun backToNuvio() = SkinRepository.apply(Skins.decode(null))

    @Test
    fun details() = inSkin {
        it.showApp(route = DetailRoute(type = "series", id = "fx-s1"))
        it.capture("skin-details-$name")
    }

    /** What a search finds, then the menu of one title. */
    @Test
    fun searchAndMenu() = inSkin {
        it.showApp(tab = "Search")
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("the")
        it.advance(2_500)
        it.settleImages()
        it.capture("skin-search-$name")
        compose.onAllNodes(isRoot())[0].captureToImage() // a card can be lifted once it has been drawn
        compose.onAllNodes(hasContentDescription("The Quiet Crease")).onLast().performTouchInput { longClick() }
        it.advance(1_500)
        it.capture("skin-menu-$name")
    }

    @Test
    fun savedLibrary() = withSavedLibrary(LibraryLayoutMode.VERTICAL) {
        inSkin {
            it.showApp(tab = "Library")
            it.capture("skin-saved-$name")
        }
    }

    /** Titles to resume, what comes next, a collection's folders and a catalog with more behind it. */
    @Test
    fun fullHome() = inSkin { window ->
        window.show {
            AppEnvironment {
                val list = rememberLazyListState()
                Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                    SkinHome(fullState(), remember(list) { SkinHomeScroll(list) })
                }
            }
        }
        window.advance(2_000)
        window.settleImages()
        window.capture("skin-full-$name")
    }

    /** The launch logo and the first page are white on dark, so a light theme starts on its dark version. */
    @Test
    fun firstRun() {
        assumeTrue("only light themes differ", choice.palette?.light == true)
        try {
            inSkin {
                freshInstall()
                SkinRepository.apply(choice)
                initializeAppPlatforms()
                it.show { App() }
                it.advance(5_000)
                it.capture("skin-first-run-$name")
                assertTrue(it.hasText("Continue without account"))
            }
        } finally {
            freshInstall()
        }
    }

    private fun inSkin(test: (FoldWindow) -> Unit) = FoldWindow(compose, publisher, device).use {
        it.warmUpGraphics()
        SkinRepository.apply(choice)
        test(it)
    }

    private fun fullState(): SkinHomeState {
        val saved = fixtures.libraryItems()
        val titles = saved.map { it.preview() }
        val section = HomeCatalogSection(
            key = "popular",
            title = "Popular films",
            subtitle = "",
            addonName = "Fixture",
            target = CatalogTarget.Addon(fixtures.manifestUrl, "movie", "popular"),
            items = titles,
            hasMore = true,
        )
        val folders = Collection(
            id = "c1",
            title = "Moods",
            folders = saved.take(4).zip(listOf("Weekend", "Rainy day", "With friends", "Short ones")) { item, title ->
                CollectionFolder(id = title, title = title, coverImageUrl = item.poster)
            } + CollectionFolder(id = "bare", title = "No picture yet"),
        )
        return SkinHomeState(
            heroes = titles.take(4),
            resume = saved.take(5).mapIndexed { i, item -> item.resume(0.2f + i * 0.15f) },
            upcoming = saved.takeLast(2).map { it.resume(0f, isNextUp = true) },
            shelves = listOf(SkinFolders("moods", folders), SkinTitles("popular", section, titles, opensAll = true)),
            showRatings = true,
            watchedKeys = setOf("movie:fx-m2"),
            onTitle = {},
            onTitleMenu = {},
            onResume = {},
            onResumeMenu = {},
            onFolder = { _, _ -> },
            onShelf = {},
        )
    }

    private fun LibraryItem.preview() = MetaPreview(
        id = id,
        type = type,
        name = name,
        poster = poster,
        banner = banner,
        description = description,
        releaseInfo = releaseInfo,
        imdbRating = imdbRating,
        genres = genres,
    )

    private fun LibraryItem.resume(progress: Float, isNextUp: Boolean = false) = ContinueWatchingItem(
        parentMetaId = id,
        parentMetaType = type,
        videoId = "$id:1:4",
        title = name,
        subtitle = "S1 E4 · The one with the long name",
        imageUrl = banner,
        poster = poster,
        background = banner,
        seasonNumber = 1,
        episodeNumber = 4,
        isNextUp = isNextUp,
        resumePositionMs = 600_000,
        durationMs = 3_000_000,
        progressFraction = progress,
    )

    companion object {
        @JvmStatic
        @Parameters(name = "{0} {1}")
        fun cases(): List<Array<Any>> = Skins.all.filter { it != Skins.Nuvio }
            .flatMap { skin -> skin.palettes.map { Skins.encode(SkinChoice(skin, it)) } }
            .flatMap { stored -> listOf(FoldDevice.FoldCover, FoldDevice.FoldInnerFlat).map { arrayOf(stored, it) } }
    }
}
