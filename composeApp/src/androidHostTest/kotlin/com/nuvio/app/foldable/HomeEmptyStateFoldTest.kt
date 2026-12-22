package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import com.nuvio.app.foldable.screens.showApp
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertTrue

/** Home with no addons, on the Z Fold inner screen in book posture: the empty-state card keeps to the start pane. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeEmptyStateFoldTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun `in book the No content sources card ends HingeClearance before the hinge`() =
        FoldWindow(compose, publisher, FoldDevice.FoldInnerBook).use { window ->
            AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
            window.show { App(bypassAppGate = true) }
            window.advance(SETTLE_MS)
            window.capture("home-empty-state")

            // The card is the title's surface, its nearest semantics ancestor.
            val card = checkNotNull(compose.onNodeWithText(NO_CONTENT_SOURCES).fetchSemanticsNode().parent).boundsInRoot
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            val hingeLeft = compose.onRoot().fetchSemanticsNode().size.width / 2f // the test crease is 0 px wide, mid-window
            val clearance = HingeClearance.value * density
            assertTrue(card.right <= hingeLeft - clearance, "the card ends at ${card.right} px, the hinge is at $hingeLeft px")
        }

    @Test
    fun `in book the Your library is empty card ends HingeClearance before the hinge`() =
        FoldWindow(compose, publisher, FoldDevice.FoldInnerBook).use { window ->
            window.showApp(tab = "Library")
            window.capture("library-empty")

            val card = checkNotNull(compose.onNodeWithText(LIBRARY_EMPTY).fetchSemanticsNode().parent).boundsInRoot
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            val hingeLeft = compose.onRoot().fetchSemanticsNode().size.width / 2f
            val clearance = HingeClearance.value * density
            assertTrue(card.right <= hingeLeft - clearance, "the card ends at ${card.right} px, the hinge is at $hingeLeft px")
        }

    private companion object {
        const val NO_CONTENT_SOURCES = "No content sources"
        const val LIBRARY_EMPTY = "Your library is empty"
        const val SETTLE_MS = 3_000L
    }
}
