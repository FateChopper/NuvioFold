package com.nuvio.app.features.search

import android.app.Application
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.screens.FixtureAddon
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/** A Z Fold inner screen in tabletop (900 × 840 dp): the half-opened horizontal hinge sits at y = 420 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class TabletopSearchTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun filtersSitAboveTheHingeAndTheGridBelowIt() = FixtureAddon().use { fixtures ->
        runBlocking { AddonRepository.addAddon(fixtures.manifestUrl) }
        try {
            FoldWindow(compose, publisher, FoldDevice.FoldInnerTabletop).use {
                AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
                it.show { App(bypassAppGate = true) }
                it.advance(SETTLE_MS)
                it.tap(SEARCH)
                it.advance(SETTLE_MS)

                val chips = compose.onAllNodesWithText(MOVIES)[0].getBoundsInRoot()
                val firstPoster = compose.onAllNodesWithContentDescription(FIRST_TITLE)[0].getBoundsInRoot()
                assertTrue(chips.bottom <= HINGE, "Filter chips must end above the hinge, were $chips")
                assertTrue(firstPoster.top >= HINGE, "The first grid row must start below the hinge, was $firstPoster")
            }
        } finally {
            AddonRepository.removeAddon(fixtures.manifestUrl)
        }
    }

    private companion object {
        val HINGE = 420.dp
        const val SEARCH = "Search"
        const val MOVIES = "Movies"
        const val FIRST_TITLE = "Hinge of Dawn"
        const val SETTLE_MS = 3_000L
    }
}
