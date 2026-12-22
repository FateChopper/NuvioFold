package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class FoldNavigationRailTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun unfoldingToTheInnerScreenKeepsTheTabAndMovesItToTheRail() = FoldWindow(compose, publisher, FoldDevice.FoldInnerFlat).use {
        AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
        var width by mutableStateOf(360.dp)
        it.show { Box(Modifier.fillMaxHeight().width(width)) { App(bypassAppGate = true) } }
        it.advance(SETTLE_MS)
        it.tap(SEARCH)
        it.advance(SETTLE_MS)
        val search = compose.onNodeWithContentDescription(SEARCH)
        search.assertIsSelected()
        assertTrue(search.getBoundsInRoot().top > 500.dp, "Compact width keeps the bottom bar")

        width = 840.dp
        it.advance(SETTLE_MS)

        search.assertIsSelected()
        val rail = search.getBoundsInRoot()
        assertTrue(rail.right <= 88.dp && rail.top < 200.dp, "Expanded width shows the tab on the start rail, was $rail")
    }

    private companion object {
        const val SEARCH = "Search"
        const val SETTLE_MS = 2_000L
    }
}
