package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.features.addons.AddonRepository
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

/** Home and Library with nothing to show, on the Z Fold inner screen in book posture: the empty-state cards keep off the hinge. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeEmptyStateFoldTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun `in book the No content sources card keeps to the start pane and the addon guide to the end pane`() =
        FoldWindow(compose, publisher, FoldDevice.FoldInnerBook).use { window ->
            AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
            // A first run has no addons; another test of this JVM may have installed the fixture addon.
            AddonRepository.uiState.value.addons.forEach { AddonRepository.removeAddon(it.manifestUrl) }
            window.show { App(bypassAppGate = true) }
            window.advance(SETTLE_MS)
            window.capture("home-empty-state")

            assertEndsBeforeHinge(window, NO_CONTENT_SOURCES)
            val hinge = checkNotNull(window.bentHinge)
            val guide = surfaceOf(ADDON_GUIDE)
            assertTrue(guide.left >= hinge.right + gap, "the guide starts at ${guide.left} px, the hinge ends at ${hinge.right} px")
        }

    @Test
    fun `in book the Your library is empty card ends 16 dp before the hinge`() =
        FoldWindow(compose, publisher, FoldDevice.FoldInnerBook).use { window ->
            window.showApp(tab = "Library")
            window.capture("library-empty")
            assertEndsBeforeHinge(window, LIBRARY_EMPTY)
        }

    /** Cloud shows "Cloud library is off" or, once on, "No cloud account connected": both keep to the start pane. */
    @Test
    fun `in book the Cloud library card ends 16 dp before the hinge`() =
        FoldWindow(compose, publisher, FoldDevice.FoldInnerBook).use { window ->
            window.showApp(tab = "Library")
            window.tapText(CLOUD)
            val title = CLOUD_CARDS.single { window.hasText(it) }
            assertEndsBeforeHinge(window, title)
        }

    /** The card showing [title] ends 16 dp (endBeforeVerticalHinge's gap) before [window]'s bent hinge. */
    private fun assertEndsBeforeHinge(window: FoldWindow, title: String) {
        val hinge = checkNotNull(window.bentHinge) { "no bent hinge on ${window.device}" }
        val card = surfaceOf(title)
        assertTrue(card.right <= hinge.left - gap, "the \"$title\" card ends at ${card.right} px, the hinge starts at ${hinge.left} px")
    }

    /** The card showing [text]: its surface is the text's nearest semantics ancestor. */
    private fun surfaceOf(text: String) = checkNotNull(compose.onNodeWithText(text).fetchSemanticsNode().parent).boundsInRoot

    private val gap get() = 16 * RuntimeEnvironment.getApplication().resources.displayMetrics.density

    private companion object {
        const val NO_CONTENT_SOURCES = "No content sources"
        const val LIBRARY_EMPTY = "Your library is empty"
        const val ADDON_GUIDE = "What are addons?"
        const val CLOUD = "Cloud"
        val CLOUD_CARDS = listOf("Cloud library is off", "No cloud account connected")
        const val SETTLE_MS = 3_000L
    }
}
