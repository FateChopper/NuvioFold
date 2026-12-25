package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.ui.NuvioContinueWatchingActionSheet
import com.nuvio.app.core.ui.NuvioPosterZoomActionOverlay
import com.nuvio.app.core.ui.PosterZoomAnchor
import com.nuvio.app.core.ui.PosterZoomOverlayAction
import com.nuvio.app.features.p2p.P2pConsentDialog
import com.nuvio.app.features.settings.SimklSyncInfoDialog
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.foldable.AddonHealth
import com.nuvio.app.foldable.AddonTimeout
import com.nuvio.app.foldable.AddonTimeouts
import com.nuvio.app.foldable.FoldProfileStorage
import com.nuvio.app.foldable.SecureDns
import com.nuvio.app.foldable.SecureDnsSettings
import com.nuvio.app.foldable.UpNextHideRepository
import com.nuvio.app.foldable.upNextHideActions
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cw_action_go_to_details
import nuvio.composeapp.generated.resources.cw_action_remove
import nuvio.composeapp.generated.resources.hero_mark_watched
import org.jetbrains.compose.resources.stringResource
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/**
 * Inspection shots of the r021 overlays, which no [FoldScreenMatrixTest] screen opens: the Continue Watching long-press
 * menu (zoom overlay and sheet) with "Hide this episode" and "Drop show" and the undo bar after each, Settings › Addons
 * with a Slow and a Failing addon and its timeout choice, the App Language picker, and the P2P consent and Simkl sync
 * info dialogs; and from r022, Settings › Advanced › Network with the Secure DNS row and its choice. Each runs over
 * the real app shell on [devices]: the Z Fold and Pixel Fold inner screens bent as a book and as a tabletop, the Flip
 * bent as a tabletop, and the cover screen. Like the screen matrix, a shot fails if it throws while rendering or a
 * named text lies across a bent hinge, and a few shots check what they were fixed for; layout quality is judged from
 * the PNGs.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldMenuDialogMatrixTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun initializeFoldStorage() = FoldProfileStorage.initialize(RuntimeEnvironment.getApplication())

    @After
    fun forgetHidesAndHealth() {
        UpNextHideRepository.clearLocalState()
        AddonTimeouts.clearLocalState()
        AddonHealth.clearLocalState()
        SecureDnsSettings.set(SecureDns.Off)
    }

    /** Home's long-press on a next-up card (the zoom overlay), then "Hide this episode" and its undo bar. */
    @Test
    fun continueWatchingZoomMenu() = onDevice {
        val card = nextUpCard()
        showApp(overlay = { ZoomMenu(card) })
        capture("cw-menu-zoom")
        assertClearOfHinge(card.subtitle, HIDE_EPISODE, DROP_SHOW)
        assertClearOfHinge(hasContentDescription(card.title))
        assertPosterShown(card.title)
        if (bentHinge != null) {
            compose.onNodeWithText(REMOVE).assertIsDisplayed()
            assertClearOfTabBar(REMOVE) // the r023 split puts the menu in the pane that holds the tab bar (review 4)
        }
        tapText(HIDE_EPISODE)
        capture("cw-undo-hide")
        assertClearOfHinge(UNDO)
    }

    /** The same menu as the sheet (a card without a zoom anchor), then "Drop show" and its undo bar. */
    @Test
    fun continueWatchingSheet() = onDevice {
        showApp(overlay = { SheetMenu(nextUpCard()) })
        capture("cw-menu-sheet")
        assertClearOfHinge(HIDE_EPISODE, DROP_SHOW)
        assertBelowHinge(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle))
        tapText(DROP_SHOW)
        capture("cw-undo-drop")
        assertClearOfHinge(UNDO)
    }

    /** The fixture addon's card answering in about 8 s with a 10 s limit, then its timeout choice. */
    @Test
    fun addonSlow() = onDevice {
        AddonTimeouts.set(FIXTURE_ADDON_ID, AddonTimeout.Seconds10)
        openAddons()
        recordRequests(seconds = 8, failed = 0)
        capture("addons-slow")
        assertClearOfHinge(TIMEOUT_10S)
        tapText(TIMEOUT_10S)
        capture("addons-timeout-dialog")
        assertClearOfHinge(TIMEOUT_TITLE, DONE)
    }

    /** The fixture addon's card after 4 of its last 5 requests failed. */
    @Test
    fun addonFailing() = onDevice {
        openAddons()
        recordRequests(seconds = 1, failed = 4)
        capture("addons-failing")
    }

    /** Settings › Appearance › App Language: a choice dialog while bent, the sheet on the cover. */
    @Test
    fun appLanguage() = onDevice {
        openSettingsPage(LOOK_CATEGORY, APPEARANCE_PAGE)
        tapText(APP_LANGUAGE)
        capture("app-language")
        assertClearOfHinge(CHOOSE_LANGUAGE)
        if (device.posture == Posture.Tabletop) {
            compose.onNodeWithText(TENTH_LANGUAGE).assertIsDisplayed()
            assertClearOfHinge(TENTH_LANGUAGE)
        }
    }

    /** Settings › Advanced › Network: the Secure DNS row, its choice dialog, and the row after choosing Cloudflare. */
    @Test
    fun secureDns() = onDevice {
        openSettingsPage(SYSTEM_CATEGORY, ADVANCED_PAGE)
        scrollTo(SECURE_DNS)
        capture("settings-network")
        tapText(SECURE_DNS)
        capture("secure-dns-dialog")
        // Not the title: the row behind the dialog shows it too, and the page may lie across the hinge.
        assertClearOfHinge(DNS_OFF_DESCRIPTION, CLOUDFLARE, QUAD9, DONE)
        // All four choices in view without scrolling (r022 finding 1). Partly clipped rows still pass: see the PNGs.
        listOf(CLOUDFLARE, GOOGLE, QUAD9).forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        tapText(CLOUDFLARE)
        compose.onNodeWithText(CLOUDFLARE).assertIsDisplayed() // now the row's description
    }

    @Test
    fun p2pConsent() = onDevice {
        showApp(tab = PROFILE_TAB, overlay = { P2pConsentDialog(onEnableP2p = {}, onDismiss = {}) })
        advance(DIALOG_SETTLE_MS)
        capture("p2p-consent")
        assertClearOfHinge(ENABLE_P2P)
    }

    @Test
    fun simklSyncInfo() = onDevice {
        showApp(tab = PROFILE_TAB, overlay = { SimklSyncInfoDialog(onDismiss = {}) })
        advance(DIALOG_SETTLE_MS)
        capture("simkl-info")
        assertClearOfHinge(CLOSE)
    }

    /** Opens Settings at [page]; wide windows list the pages under their [category] first. */
    private fun FoldWindow.openSettingsPage(category: String, page: String) {
        showApp(tab = PROFILE_TAB)
        tapSettingsPage(category, page)
    }

    /** Settings › Media › Content & Discovery › Addons, with the fixture addon installed. */
    private fun FoldWindow.openAddons() {
        openSettingsPage(MEDIA_CATEGORY, CONTENT_PAGE)
        tapText(ADDONS_PAGE)
    }

    /**
     * Replaces the fixture addon's recent requests (the app's own, from Home) with five that took [seconds] each,
     * the first [failed] of them failing. Durations come from a test clock, so no request really waits.
     */
    private fun FoldWindow.recordRequests(seconds: Int, failed: Int) {
        val clock = TestTimeSource()
        AddonHealth.timeSource = clock
        try {
            runBlocking {
                repeat(RECENT_REQUESTS) { index ->
                    runCatching {
                        AddonHealth.trackAddon(FIXTURE_ADDON_ID) {
                            clock += seconds.seconds
                            if (index < failed) throw IOException("fixture failure") else "{}"
                        }
                    }
                }
            }
        } finally {
            AddonHealth.timeSource = kotlin.time.TimeSource.Monotonic
        }
        advance(DIALOG_SETTLE_MS)
    }

    /**
     * The lifted poster is on screen at a usable size, not a thumbnail. It is the last image of [title]: the overlay
     * comes after the app, whose shelves may show the same poster.
     */
    private fun assertPosterShown(title: String) {
        val width = compose.onAllNodes(hasContentDescription(title)).fetchSemanticsNodes().last().boundsInWindow.width
        val least = with(compose.density) { MIN_POSTER_WIDTH.toPx() }
        check(width >= least) { "the lifted poster is $width px wide, under $least px, on $device" }
    }

    /**
     * The element showing [text] does not overlap a nav-bar tab (here the Library tab, which every bottom bar has).
     * The tab's bounds are its icon's, a little inside the bar's glass, so a row just touching the glass still passes.
     * Logs `tab-bar-gap:` with the space from the row down to the tab, in dp (negative for a rail tab above it).
     */
    private fun assertClearOfTabBar(text: String) {
        val row = compose.onNodeWithText(text).fetchSemanticsNode().boundsInWindow
        compose.onAllNodes(hasContentDescription(LIBRARY_TAB)).fetchSemanticsNodes().forEach { node ->
            val tab = node.boundsInWindow
            println("tab-bar-gap: $device ${(tab.top - row.bottom) / compose.density.density} dp")
            check(!row.overlaps(tab)) { "\"$text\" at $row lies under the tab bar's $tab on $device" }
        }
    }

    private fun onDevice(block: FoldWindow.() -> Unit) = FoldWindow(compose, publisher, device).use(block)

    companion object {
        private const val PROFILE_TAB = "Profile"
        private const val LOOK_CATEGORY = "Look"
        private const val APPEARANCE_PAGE = "Appearance"
        private const val APP_LANGUAGE = "App Language"
        private const val CHOOSE_LANGUAGE = "Choose Language"
        private const val MEDIA_CATEGORY = "Media"
        private const val SYSTEM_CATEGORY = "System"
        private const val ADVANCED_PAGE = "Advanced"
        private const val SECURE_DNS = "Secure DNS"
        private const val DNS_OFF_DESCRIPTION = "The device's DNS, including its Private DNS setting."
        private const val CLOUDFLARE = "Cloudflare"
        private const val GOOGLE = "Google"
        private const val QUAD9 = "Quad9"
        private const val CONTENT_PAGE = "Content & Discovery"
        private const val ADDONS_PAGE = "Addons"
        private const val FIXTURE_ADDON_ID = "org.nuviofold.fixture"
        private const val RECENT_REQUESTS = 5
        private const val TIMEOUT_10S = "Timeout: 10 s"
        private const val TIMEOUT_TITLE = "Wait for this addon"
        private const val DONE = "Done"
        private const val HIDE_EPISODE = "Hide this episode"
        private const val DROP_SHOW = "Drop show"

        /** The zoom menu's last row: in view without scrolling while bent. */
        private const val REMOVE = "Remove"
        private const val UNDO = "Undo"
        private const val ENABLE_P2P = "Enable P2P"
        private const val CLOSE = "Close"
        private const val LIBRARY_TAB = "Library"
        private const val DIALOG_SETTLE_MS = 1_000L

        /** The tenth of the App Language options, in view without scrolling when they sit in two columns. */
        private const val TENTH_LANGUAGE = "German"
        private val MIN_POSTER_WIDTH = 100.dp

        @JvmStatic
        @Parameters(name = "{0}")
        fun devices(): List<FoldDevice> = listOf(
            FoldDevice.FoldCover,
            FoldDevice.FoldInnerBook,
            FoldDevice.FoldInnerTabletop,
            FoldDevice.PixelFoldInnerBook,
            FoldDevice.PixelFoldInnerTabletop,
            FoldDevice.FlipTabletop,
        )
    }
}

/** A next-up card of the fixture series, S1E9, as Home builds one after S1E8 was watched. */
internal fun nextUpCard(): ContinueWatchingItem {
    val series = fixtures.details(FIXTURE_SERIES_ID)
    val episode = fixtures.episodes(FIXTURE_SERIES_ID).first { it.season == 1 && it.episode == 9 }
    return ContinueWatchingItem(
        parentMetaId = series.id, parentMetaType = "series", videoId = episode.id, title = series.name,
        subtitle = "S1 E9 · ${episode.title}", imageUrl = series.poster, poster = series.poster,
        seasonNumber = 1, episodeNumber = 9, episodeTitle = episode.title, isNextUp = true,
        nextUpSeedSeasonNumber = 1, nextUpSeedEpisodeNumber = 8,
        resumePositionMs = 0L, durationMs = 0L, progressFraction = 0f,
    )
}

/**
 * The zoom overlay with the rows MainAppContent gives a next-up card: details, mark watched, the two hides, remove.
 * It lifts from where the first Continue Watching card sits on a 2x window.
 */
@Composable
private fun ZoomMenu(item: ContinueWatchingItem) {
    var open by remember { mutableStateOf(true) }
    if (!open) return
    NuvioPosterZoomActionOverlay(
        imageUrl = item.poster,
        title = item.title,
        subtitle = item.subtitle,
        anchor = PosterZoomAnchor(boundsInRoot = Rect(32f, 360f, 332f, 810f), imageUrl = item.poster, cornerRadius = 12.dp),
        actions = buildList {
            add(PosterZoomOverlayAction(Icons.Default.Info, stringResource(Res.string.cw_action_go_to_details)) {})
            add(PosterZoomOverlayAction(Icons.Default.CheckCircle, stringResource(Res.string.hero_mark_watched)) {})
            addAll(upNextHideActions(item))
            add(PosterZoomOverlayAction(Icons.Default.DeleteOutline, stringResource(Res.string.cw_action_remove), isDestructive = true) {})
        },
        hazeState = rememberHazeState(),
        onDismissed = { open = false },
    )
}

/** The long-press sheet, which the app shows for a card that hands over no zoom anchor. */
@Composable
internal fun SheetMenu(item: ContinueWatchingItem) {
    var shown by remember { mutableStateOf<ContinueWatchingItem?>(item) }
    NuvioContinueWatchingActionSheet(
        item = shown,
        showManualPlayOption = false,
        onDismiss = { shown = null },
        onOpenDetails = {},
        onMarkWatched = {},
        extraActions = upNextHideActions(item),
        onRemove = {},
    )
}

private const val FIXTURE_SERIES_ID = "fx-s1"
