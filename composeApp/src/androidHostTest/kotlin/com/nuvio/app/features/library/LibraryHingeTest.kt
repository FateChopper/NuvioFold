package com.nuvio.app.features.library

import android.app.Application
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.screens.FixtureAddon
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/** The saved library on a Z Fold inner screen: book (vertical hinge at x = 420 dp) and tabletop (y = 420 dp). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class LibraryHingeTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun `a flung library row comes to rest with no poster on the hinge`() = library(
        device = FoldDevice.FoldInnerBook,
        layout = LibraryLayoutMode.HORIZONTAL,
    ) { titles ->
        val shown = titles.first { postersOf(it).isNotEmpty() }
        compose.onAllNodesWithContentDescription(shown)[0]
            .performTouchInput { swipeLeft(startX = right, endX = left, durationMillis = 120) }
        advance(SETTLE_MS)

        val onHinge = titles.flatMap(::postersOf).filter { it.left < HINGE && it.right > HINGE }
        assertTrue(onHinge.isEmpty(), "Posters on the hinge: $onHinge")
    }

    @Test
    fun `in tabletop the first grid row starts below the hinge`() = library(
        device = FoldDevice.FoldInnerTabletop,
        layout = LibraryLayoutMode.VERTICAL,
    ) { titles ->
        val firstRowTop = titles.flatMap(::postersOf).minOf { it.top }
        assertTrue(firstRowTop >= HINGE, "The first grid row must start below the hinge, was at $firstRowTop")
    }

    private fun postersOf(title: String): List<DpRect> {
        val nodes = compose.onAllNodesWithContentDescription(title)
        return List(nodes.fetchSemanticsNodes().size) { nodes[it].getBoundsInRoot() }
    }

    /** Opens the Library tab on [device] with the fixture titles saved in [layout], then runs [check]. */
    private fun library(device: FoldDevice, layout: LibraryLayoutMode, check: FoldWindow.(titles: List<String>) -> Unit) =
        FixtureAddon().use { fixtures ->
            val saved = fixtures.libraryItems()
            saved.forEach(LibraryRepository::save)
            LibraryDisplaySettingsRepository.setLayoutMode(layout)
            try {
                FoldWindow(compose, publisher, device).use {
                    AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
                    it.show { App(bypassAppGate = true) }
                    it.advance(SETTLE_MS)
                    it.tap(LIBRARY)
                    it.advance(SETTLE_MS)
                    it.check(saved.map(LibraryItem::name))
                }
            } finally {
                LibraryDisplaySettingsRepository.setLayoutMode(LibraryLayoutMode.HORIZONTAL)
                saved.forEach { LibraryRepository.remove(it.id) }
            }
        }

    private companion object {
        val HINGE = 420.dp
        const val LIBRARY = "Library"
        const val SETTLE_MS = 3_000L
    }
}
