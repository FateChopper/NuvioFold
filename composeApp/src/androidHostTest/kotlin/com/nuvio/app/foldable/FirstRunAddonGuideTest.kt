package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import com.nuvio.app.foldable.screens.clearInstalledAddons
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Home's "No content sources" state with the first-run addon guide: in book standalone, on the cover and at 640×360 in the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstRunAddonGuideTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private var opened = 0

    @Test
    fun `in book the card keeps to the start pane and the guide to the end pane, 16 dp off the hinge`() =
        show(FoldDevice.FoldInnerBook) { window ->
            window.capture("home-first-run-guide")
            val hinge = checkNotNull(window.bentHinge) { "no bent hinge on ${window.device}" }
            val gap = 16 * density
            val card = surfaceOf(TITLE)
            val guide = surfaceOf(GUIDE_TITLE)
            assertTrue(card.right <= hinge.left - gap, "the card ends at ${card.right} px, the hinge starts at ${hinge.left} px")
            assertTrue(guide.left >= hinge.right + gap, "the guide starts at ${guide.left} px, the hinge ends at ${hinge.right} px")
        }

    @Test
    fun `on the cover the guide sits below the card with Open Addons whole at scroll 0`() =
        assertGuideBelowCard(FoldDevice.FoldCover)

    @Test
    fun `at 640 x 360 the guide sits below the card with Open Addons whole at scroll 0`() =
        assertGuideBelowCard(FoldDevice.PhoneLandscape)

    @Test
    fun `on the flat inner screen the guide stacks below the card instead of splitting at the crease`() =
        show(FoldDevice.FoldInnerFlat) {
            val card = surfaceOf(TITLE)
            val guide = surfaceOf(GUIDE_TITLE)
            assertTrue(guide.top >= card.bottom, "the guide starts at ${guide.top} px, the card ends at ${card.bottom} px")
        }

    @Test
    fun `Open Addons calls back`() = show(FoldDevice.FoldCover) {
        compose.onNodeWithText(OPEN_ADDONS).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `without a callback only the card shows`() = show(FoldDevice.FoldInnerBook, onOpenAddons = null) {
        compose.onNodeWithText(TITLE).assertExists()
        compose.onNodeWithText(OPEN_ADDONS).assertDoesNotExist()
        compose.onNodeWithText(GUIDE_TITLE).assertDoesNotExist()
    }

    /** Home as a first run shows it, with no addons: the guide under the card, its button whole without scrolling. */
    private fun assertGuideBelowCard(device: FoldDevice) = FoldWindow(compose, publisher, device).use { window ->
        AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
        clearInstalledAddons() // a first run has none; another test of this JVM may have installed the fixture
        window.show { App(bypassAppGate = true) }
        window.advance(SETTLE_MS)
        window.capture("home-first-run-guide")

        val card = surfaceOf(TITLE)
        val guide = surfaceOf(GUIDE_TITLE)
        assertTrue(guide.top >= card.bottom, "the guide starts at ${guide.top} px, the card ends at ${card.bottom} px")
        val button = compose.onNodeWithText(OPEN_ADDONS).fetchSemanticsNode()
        val windowBottom = compose.onRoot().fetchSemanticsNode().size.height
        assertTrue(button.boundsInRoot.bottom <= windowBottom, "Open Addons ends at ${button.boundsInRoot.bottom} px, the window at $windowBottom px")
        assertEquals(button.size.height.toFloat(), button.boundsInRoot.height, "Open Addons is cut")
    }

    /** The bounds of the card showing [text]: its surface is the text's nearest semantics ancestor. */
    private fun surfaceOf(text: String) = checkNotNull(compose.onNodeWithText(text).fetchSemanticsNode().parent).boundsInRoot

    private val density get() = RuntimeEnvironment.getApplication().resources.displayMetrics.density

    /** Shows the empty state as Home lays it out: 16 dp side padding, in a scrolling column. */
    private fun show(device: FoldDevice, onOpenAddons: (() -> Unit)? = { opened++ }, block: (FoldWindow) -> Unit) =
        FoldWindow(compose, publisher, device).use { window ->
            window.show {
                NuvioTheme(darkTheme = true) {
                    FoldNoSourcesEmptyState(
                        title = TITLE,
                        message = "Install an addon to see content.",
                        onOpenAddons = onOpenAddons,
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    )
                }
            }
            window.advance(500)
            block(window)
        }

    private companion object {
        const val TITLE = "No content sources"
        const val GUIDE_TITLE = "What are addons?"
        const val OPEN_ADDONS = "Open Addons"
        const val SETTLE_MS = 3_000L
    }
}
