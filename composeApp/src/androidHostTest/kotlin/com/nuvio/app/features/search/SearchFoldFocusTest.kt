package com.nuvio.app.features.search

import android.app.Application
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.State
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Typing a search on a Z Fold inner screen: folded into tabletop (hinge at y = 420 dp), and in book (x = 420 dp). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class SearchFoldFocusTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun `folding into tabletop keeps the same focused field and its text`() {
        search(FoldDevice.FoldInnerTabletop, posture = State.FLAT) { window ->
            compose.onNode(hasSetTextAction()).performClick().performTextInput(QUERY)
            window.advance(SETTLE_MS)
            val typed = field()

            window.fold(State.HALF_OPENED)
            window.advance(SETTLE_MS)
            val folded = field()
            assertEquals(typed.id, folded.id, "The field is moved, not recreated")
            assertEquals(true, folded.config.getOrNull(SemanticsProperties.Focused))
            assertEquals(QUERY, folded.config.getOrNull(SemanticsProperties.EditableText)?.text)

            window.fold(State.FLAT)
            window.advance(SETTLE_MS)
            assertEquals(typed.id, field().id, "Unfolding moves the field back")
            assertEquals(true, field().config.getOrNull(SemanticsProperties.Focused))
        }
    }

    @Test
    fun `in book posture the field ends before the hinge`() {
        search(FoldDevice.FoldInnerBook, posture = State.HALF_OPENED) { window ->
            compose.onNode(hasSetTextAction()).performClick().performTextInput(QUERY)
            window.advance(SETTLE_MS)
            val bounds = compose.onNode(hasSetTextAction()).getBoundsInRoot()
            assertTrue(bounds.right <= BOOK_HINGE - 16.dp, "The field must end 16 dp before the hinge, was $bounds")
        }
    }

    /** Opens the Search tab on [device] with the hinge in [posture]. */
    private fun search(device: FoldDevice, posture: State, check: (FoldWindow) -> Unit) =
        FoldWindow(compose, publisher, device).use { window ->
            AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
            window.show(posture) { App(bypassAppGate = true) }
            window.advance(APP_SETTLE_MS)
            window.tap(SEARCH)
            window.advance(SETTLE_MS)
            check(window)
        }

    private fun field(): SemanticsNode = compose.onNode(hasSetTextAction()).fetchSemanticsNode()

    private companion object {
        const val SEARCH = "Search"
        const val QUERY = "fold"
        const val SETTLE_MS = 1_000L
        const val APP_SETTLE_MS = 3_000L
        val BOOK_HINGE = 420.dp
    }
}
