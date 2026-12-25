package com.nuvio.app.features.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.AppTheme
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.TrackingListPickerDialog
import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.TrackingAddonConsentDialog
import com.nuvio.app.features.p2p.P2pConsentDialog
import com.nuvio.app.features.usenet.UsenetNoticeDialog
import com.nuvio.app.features.player.NightModeSchedule
import com.nuvio.app.features.player.PlayerSettingsUiState
import com.nuvio.app.foldable.HingeClearance
import com.nuvio.app.foldable.ProvideFoldPosture
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Settings dialogs keep to one pane while the fold is bent, as the PIN dialog does: every `DialogSurface` by default,
 * and the bare `BasicAlertDialog`s that pass the same placement. Checked on a Z Fold inner screen at 1x density with a
 * 20 px half-opened hinge: x = 410–430 dp in book (840 × 900 dp), y = 410–430 dp in tabletop (900 × 840 dp).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SettingsDialogFoldTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = BookQualifiers)
    fun `book opens every audio dialog in the end pane, clear of the hinge`() {
        show(Orientation.VERTICAL) { AudioPage() }
        AudioRows.forEach { row ->
            assertInEndPane(row, openDialog(row))
            closeDialog()
        }
    }

    @Test
    @Config(qualifiers = TabletopQualifiers)
    fun `tabletop opens every audio dialog in the top pane, clear of the hinge`() {
        show(Orientation.HORIZONTAL) { AudioPage() }
        AudioRows.forEach { row ->
            assertInTopPane(row, openDialog(row))
            closeDialog()
        }
    }

    @Test
    @Config(qualifiers = BookQualifiers)
    fun `book opens the app language picker as a dialog in the end pane`() {
        show(Orientation.VERTICAL) { AppearancePage() }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(AppLanguageRow))
        assertInEndPane(AppLanguageRow, openDialog(AppLanguageRow, title = AppLanguageTitle))
    }

    @Test
    @Config(qualifiers = TabletopQualifiers)
    fun `tabletop opens the app language picker as a dialog in the top pane`() {
        show(Orientation.HORIZONTAL) { AppearancePage() }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(AppLanguageRow))
        assertInTopPane(AppLanguageRow, openDialog(AppLanguageRow, title = AppLanguageTitle))
    }

    @Test
    @Config(qualifiers = BookQualifiers)
    fun `flat keeps the app language sheet`() {
        show(orientation = null) { AppearancePage() }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(AppLanguageRow))
        compose.onNodeWithText(AppLanguageRow).performClick()
        settle()
        compose.onNodeWithText(AppLanguageTitle).assertExists()
        assertTrue(compose.onAllNodes(hasText("Done")).fetchSemanticsNodes().isEmpty(), "flat, the picker is the sheet")
    }

    @Test
    @Config(qualifiers = BookQualifiers)
    fun `book places a plain dialog in the end pane`() {
        show(Orientation.VERTICAL) { StatusModal() }
        assertInEndPane("status", dialogTexts("status", required = listOf(StatusTitle, "OK")))
    }

    @Test
    @Config(qualifiers = TabletopQualifiers)
    fun `tabletop places a plain dialog in the top pane`() {
        show(Orientation.HORIZONTAL) { StatusModal() }
        assertInTopPane("status", dialogTexts("status", required = listOf(StatusTitle, "OK")))
    }

    @Test
    @Config(qualifiers = BookQualifiers)
    fun `book places a bare alert dialog in the end pane`() {
        show(Orientation.VERTICAL) { SimklRewatchUpgradeDialog(onDismiss = {}) }
        assertInEndPane("simkl", dialogTexts("simkl", required = listOf(SimklNotNow)))
    }

    @Test
    @Config(qualifiers = TabletopQualifiers)
    fun `tabletop places a bare alert dialog in the top pane`() {
        show(Orientation.HORIZONTAL) { SimklRewatchUpgradeDialog(onDismiss = {}) }
        assertInTopPane("simkl", dialogTexts("simkl", required = listOf(SimklNotNow)))
    }

    @Test
    @Config(qualifiers = TabletopQualifiers, fontScale = LargestFontScale)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `tabletop keeps the P2P consent's Enable button in the top pane`() {
        assertButtonInTopPane("Enable P2P") { P2pConsentDialog(onEnableP2p = {}, onDismiss = {}) }
    }

    @Test
    @Config(qualifiers = TabletopQualifiers, fontScale = LargestFontScale)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `tabletop keeps the Usenet notice's Turn on button in the top pane`() {
        assertButtonInTopPane("Turn on") { UsenetNoticeDialog(onTurnOn = {}, onDismiss = {}) }
    }

    @Test
    @Config(qualifiers = TabletopQualifiers, fontScale = LargestFontScale)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `tabletop keeps the tracking addon consent's Install button in the top pane`() {
        val manifest = AddonManifest(
            id = "tracker", name = "Tracker", description = "", version = "1", resources = emptyList(), types = emptyList(),
            transportUrl = "https://example.invalid/manifest.json",
        )
        assertButtonInTopPane("Install Addon") { TrackingAddonConsentDialog(manifest = manifest, onInstall = {}, onDismiss = {}) }
    }

    @Test
    @Config(qualifiers = TabletopQualifiers, fontScale = LargestFontScale)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `tabletop keeps the tracking list picker's Save button in the top pane`() {
        assertButtonInTopPane("Save") {
            TrackingListPickerDialog(
                visible = true, title = "Lists", tabs = emptyList(), membership = emptyMap(), isPending = true,
                errorMessage = null, onToggle = {}, onSave = {}, onDismiss = {},
            )
        }
    }

    @Test
    @Config(qualifiers = TabletopQualifiers, fontScale = LargestFontScale)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `tabletop keeps the Simkl sync info's Close button in the top pane`() {
        assertButtonInTopPane("Close") { SimklSyncInfoDialog(onDismiss = {}) }
    }

    @Composable
    private fun AudioPage() {
        val schedule = NightModeSchedule(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60)
        PlaybackAudioSettings(isTablet = true, settings = PlayerSettingsUiState(nightModeSchedule = schedule))
    }

    @Composable
    private fun AppearancePage() {
        LazyColumn {
            appearanceSettingsContent(
                isTablet = true,
                selectedTheme = AppTheme.entries.first(),
                onThemeSelected = {},
                amoledEnabled = false,
                onAmoledToggle = {},
                appIconState = AppIconSettingsState(),
                onAppIconSelected = {},
                onAppIconFailureDismissed = {},
                selectedAppLanguage = AppLanguage.DEVICE,
                onAppLanguageSelected = {},
            )
        }
    }

    @Composable
    private fun StatusModal() {
        NuvioStatusModal(title = StatusTitle, message = "Message", isVisible = true, confirmText = "OK", onConfirm = {})
    }

    /** Shows [content] with a half-opened hinge of [orientation], or none. */
    private fun show(orientation: Orientation?, content: @Composable () -> Unit) {
        compose.setContent { NuvioTheme(darkTheme = true) { ProvideFoldPosture { content() } } }
        val features = listOfNotNull(
            orientation?.let { FoldingFeature(compose.activity, size = 20, state = State.HALF_OPENED, orientation = it) },
        )
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(features))
        settle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
    }

    /** Opens the dialog behind the row titled [row] and returns its texts, see [dialogTexts]. */
    private fun openDialog(row: String, title: String = row): Map<String, Rect> {
        compose.onNodeWithText(row).performClick()
        settle()
        return dialogTexts(row, required = listOf(title, "Done")).also {
            assertTrue(it.size >= 4, "$row: the dialog shows its options, had ${it.keys}")
        }
    }

    /**
     * The bounds of every text in the one dialog window, clipped to what is in view, in the activity's coordinates
     * (px = dp at 1x): the dialog is a window of its own.
     */
    private fun dialogTexts(context: String, required: List<String>): Map<String, Rect> {
        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        assertEquals(2, roots.size, "$context: one dialog window over the activity")
        val (activity, dialog) = roots
        val offset = dialog.positionOnScreen - activity.positionOnScreen
        val texts = mutableMapOf<String, Rect>()
        fun collect(node: SemanticsNode) {
            val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString()
            val bounds = node.boundsInRoot
            if (text != null && bounds.width > 0f && bounds.height > 0f) texts[text] = bounds.translate(offset)
            node.children.forEach(::collect)
        }
        collect(dialog)
        assertTrue(texts.keys.containsAll(required), "$context: the dialog shows $required, had ${texts.keys}")
        return texts
    }

    private fun assertInEndPane(context: String, texts: Map<String, Rect>) = texts.forEach { (label, bounds) ->
        assertTrue(bounds.left >= HingeEnd + HingeClearance.value, "$context: $label starts at ${bounds.left}, inside the hinge clearance")
        assertTrue(bounds.right <= BookWidth - HingeClearance.value, "$context: $label ends at ${bounds.right}, past the screen edge")
    }

    private fun assertInTopPane(context: String, texts: Map<String, Rect>) = texts.forEach { (label, bounds) ->
        assertTrue(bounds.bottom <= HingeStart - HingeClearance.value, "$context: $label ends at ${bounds.bottom}, inside the hinge clearance")
    }

    /** Shows [dialog] in tabletop: every text stays in the top pane, and the whole [button] shows clear of the body. */
    private fun assertButtonInTopPane(button: String, dialog: @Composable () -> Unit) {
        show(Orientation.HORIZONTAL, dialog)
        val texts = dialogTexts(button, required = listOf(button))
        assertInTopPane(button, texts)
        val bounds = texts.getValue(button)
        assertTrue(bounds.top >= 0f && bounds.height >= NuvioTokens.Space.s48.value, "$button is cut to $bounds")
        texts.filterKeys { it != button }.forEach { (label, other) ->
            assertFalse(other.overlaps(bounds), "$button at $bounds covers \"$label\" at $other")
        }
    }

    private fun closeDialog() {
        compose.onNode(hasText("Done")).performClick()
        settle()
        assertEquals(1, compose.onAllNodes(isRoot()).fetchSemanticsNodes().size, "the dialog closed")
    }

    private companion object {
        const val BookQualifiers = "w840dp-h900dp-mdpi"
        const val TabletopQualifiers = "w900dp-h840dp-mdpi"

        /** Android 14's largest font size: with real text metrics the tall dialogs then outgrow the top pane. */
        const val LargestFontScale = 2f

        /**
         * The N8 start, end and level rows and the Night Mode row open a `SettingsChoiceDialog`; the two audio
         * language rows open a `LanguageSelectionDialog` titled as the row.
         */
        val AudioRows = listOf(
            "Starts at", "Ends at", "Night level", "Night Mode", "Preferred Audio Language", "Secondary Audio Language",
        )
        const val AppLanguageRow = "App Language"
        const val AppLanguageTitle = "Choose Language"
        const val StatusTitle = "Status title"
        const val SimklNotNow = "Not now"
        const val HingeStart = 410f
        const val HingeEnd = 430f
        const val BookWidth = 840f
    }
}
