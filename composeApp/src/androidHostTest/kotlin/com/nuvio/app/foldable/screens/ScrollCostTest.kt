package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionCatalogSource
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.library.LibraryLayoutMode
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.FolderDetailRoute
import com.nuvio.app.navigation.TabsRoute
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertTrue

/**
 * Which of the app's composables run while a finger scrolls each page, [Steps] frames long. Rows that come into view have
 * to run; the page and the shell around them must not run at every frame. Appends the counts to `scroll-cost.txt`.
 */
@OptIn(InternalComposeTracingApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScrollCostTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun home() = scroll("home")

    @Test
    fun search() = scroll("search", tab = "Search")

    @Test
    fun library() = withSavedLibrary(LibraryLayoutMode.VERTICAL) { scroll("library", tab = "Library") }

    @Test
    fun liveTv() {
        val liveTv = FixtureLiveTv()
        initializeAppPlatforms()
        liveTv.start()
        try {
            liveTv.addPlaylist()
            scroll("live-tv", tab = "Live TV")
        } finally {
            liveTv.stop()
        }
    }

    /** The folder's cover folds away under the finger before its titles scroll. */
    @Test
    fun folder() {
        val source = CollectionCatalogSource(addonId = "fixture", type = "movie", catalogId = "popular")
        val cover = fixtures.libraryItems(1).single().banner
        val folder = CollectionFolder(id = "f1", title = "Weekend", coverImageUrl = cover, catalogSources = listOf(source))
        CollectionRepository.setCollections(listOf(Collection(id = "c1", title = "Weekend", folders = listOf(folder))))
        try {
            scroll("folder", route = FolderDetailRoute("c1", "f1", "Weekend"))
        } finally {
            CollectionRepository.setCollections(emptyList())
        }
    }

    private fun scroll(page: String, route: AppRoute = TabsRoute, tab: String? = null) =
        FoldWindow(compose, publisher, FoldDevice.FoldCover).use { window ->
            window.showApp(route = route, tab = tab)
            window.settleImages()
            window.advance(1_000)
            val list = compose.onAllNodes(hasScrollToNodeAction())[0]
            val runs = mutableMapOf<String, Int>()
            list.performTouchInput { down(center + Offset(0f, height / 4f)) }
            list.performTouchInput { moveBy(Offset(0f, -60f)) }
            compose.mainClock.advanceTimeByFrame()
            Composer.setTracer(object : CompositionTracer {
                override fun isTraceInProgress() = true
                override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                    if (info.startsWith("com.nuvio.app")) runs.merge(info.removePrefix("com.nuvio.app."), 1, Int::plus)
                }
                override fun traceEventEnd() = Unit
            })
            try {
                repeat(Steps) {
                    list.performTouchInput { moveBy(Offset(0f, -8f)) }
                    compose.mainClock.advanceTimeByFrame()
                }
            } finally {
                Composer.setTracer(null)
                list.performTouchInput { up() }
            }
            val most = runs.entries.sortedByDescending { it.value }
            val report = "$page: ${runs.values.sum()} runs in $Steps frames\n" + most.take(12).joinToString("") { "  ${it.value} ${it.key}\n" }
            FoldWindow.outputDir.mkdirs()
            File(FoldWindow.outputDir, "scroll-cost.txt").appendText(report)
            val everyFrame = most.filter { it.value >= Steps / 2 && "Screen" in it.key.substringBefore(" (") }
            assertTrue(everyFrame.isEmpty() && runs.values.sum() < Steps * 3, "The page runs again as it scrolls\n$report")
        }

    private companion object {
        const val Steps = 40
    }
}
