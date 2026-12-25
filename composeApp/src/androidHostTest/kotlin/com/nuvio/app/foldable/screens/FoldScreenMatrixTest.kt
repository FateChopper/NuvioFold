package com.nuvio.app.foldable.screens

import kotlin.test.assertEquals
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.nuvio.app.FoldOptions
import com.nuvio.app.features.player.PlayerPlaybackOverlays
import com.nuvio.app.features.player.PlayerSidePane
import com.nuvio.app.features.player.skip.NextEpisodeInfo
import com.nuvio.app.features.player.skip.SkipInterval
import com.nuvio.app.foldable.dock.FoldDockSide
import com.nuvio.app.foldable.glass.FoldGlassPreference
import com.nuvio.app.foldable.glass.FoldGlassSettings
import com.nuvio.app.foldable.player.FoldPlayerBarHeight
import com.nuvio.app.foldable.player.FoldPlayerLight
import com.nuvio.app.foldable.player.foldPlayerHand
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.text.AnnotatedString
import com.nuvio.app.features.player.StyledSubtitleBlock
import com.nuvio.app.features.player.StyledSubtitleCues
import com.nuvio.app.features.player.StyledSubtitleOverlay
import com.nuvio.app.features.player.FoldStyledSubtitleOverlay
import com.nuvio.app.features.player.applySubtitleStyle
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.text.Cue
import androidx.media3.ui.PlayerView
import java.util.Locale
import com.nuvio.app.foldable.TraktUserKeys
import com.nuvio.app.foldable.HingeClearance
import com.nuvio.app.foldable.MiniPlayerItem
import com.nuvio.app.foldable.MiniPlayerSession
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.foldable.disconnectTraktAndAwait
import com.nuvio.app.foldable.subtitleWindowScale
import com.nuvio.app.foldable.SubtitleSizeByClass
import com.nuvio.app.foldable.SubtitleSizeClass
import com.nuvio.app.foldable.SubtitleSizeControl
import com.nuvio.app.foldable.SubtitleSizeControlTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction
import com.nuvio.app.foldable.ScrollEndFadeLength
import com.nuvio.app.foldable.ScrollEndFadeTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.AppEnvironment
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.LaunchScreen
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.library.LibraryLayoutMode
import com.nuvio.app.features.player.AddonSubtitle
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.AudioTrack
import com.nuvio.app.features.player.AudioTrackModal
import com.nuvio.app.features.player.BookPostureSplit
import com.nuvio.app.features.player.EpisodeStreamsPanelState
import com.nuvio.app.features.player.FoldMomentsStore
import com.nuvio.app.features.player.PlayerEpisodesPanelBody
import com.nuvio.app.features.player.PlayerMovieDetails
import com.nuvio.app.features.player.PlayerControlsShell
import com.nuvio.app.features.player.PlayerLayoutMetrics
import com.nuvio.app.features.player.PlayerMediaInfo
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerResizeMode
import com.nuvio.app.features.player.NightModeSchedule
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.features.player.SleepTimer
import com.nuvio.app.features.player.SleepTimerChoice
import com.nuvio.app.features.player.SleepTimerHost
import com.nuvio.app.features.player.SleepTimerSheet
import com.nuvio.app.features.player.SubtitleAutoSyncUiState
import com.nuvio.app.features.player.SubtitleModal
import com.nuvio.app.features.player.SubtitleStyleState
import com.nuvio.app.features.player.StreamInfoOverlay
import com.nuvio.app.features.player.SubtitleTrack
import com.nuvio.app.features.player.TabletopPostureSplit
import com.nuvio.app.features.player.bookPostureOrNull
import com.nuvio.app.features.player.foldMomentsKey
import com.nuvio.app.features.player.selectionKey
import com.nuvio.app.features.player.subtitleFromFile
import com.nuvio.app.features.player.sleepTimerLabel
import com.nuvio.app.features.profiles.LocalProfileBiometricPromptOverride
import com.nuvio.app.features.profiles.PROFILE_COLORS
import com.nuvio.app.features.profiles.ProfileBiometricPrompt
import com.nuvio.app.features.profiles.ProfileBiometricResult
import com.nuvio.app.features.profiles.ProfilePinCacheStorage
import com.nuvio.app.features.profiles.PinEntryDialog
import com.nuvio.app.features.profiles.PinVerifyResult
import com.nuvio.app.features.profiles.ProfileEditScreen
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.ProfileSelectionScreen
import com.nuvio.app.features.profiles.ProfileStorage
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.buildPlaybackVideoId
import com.nuvio.app.foldable.LocalSeekPreviewFrames
import com.nuvio.app.foldable.SeekPreviewFrames
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.DetailRoute
import com.nuvio.app.navigation.TabsRoute
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The testers' "VMs": renders the app's key screens on every window of the foldable device matrix and saves
 * PNGs to [FoldWindow.outputDir] for visual review. Screens run against [FixtureAddon], never the network.
 * A test fails only if a screen throws while rendering; layout quality is judged from the screenshots.
 *
 * Runs on API 32: Robolectric's Skia cannot compile the API 33+ AGSL glass shader of the navigation bar, so the
 * bar draws its pre-Tiramisu fallback here.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldScreenMatrixTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun launch() = onDevice {
        show { AppEnvironment { LaunchIntro() } }
        advance(500)
        capture("launch-unfold")
        advance(1_500)
        capture("launch-done")
    }

    @Test
    fun home() = app(screen = "home")

    /**
     * `home-first-run-guide-app` (r016 U2, review minor 4): Home on a first run, with no addon, shows "No content
     * sources" and the addon guide. Fails if one of their texts lies across a bent hinge (book splits them across it,
     * tabletop stacks them), if "Open Addons" is not whole on screen without scrolling, or if any text shows a URL.
     * Logs `first-run-guide:` with the card, guide and hinge bounds. On [GUIDE_OPEN_WINDOWS] "Open Addons" is then
     * tapped and the Addons page must open (`home-first-run-guide-open`).
     */
    @Test
    fun homeFirstRunGuide() = onDevice {
        showApp(withAddon = false)
        capture("home-first-run-guide-app")
        assertClearOfHinge(NO_SOURCES_TITLE, GUIDE_TITLE, GUIDE_MESSAGE, OPEN_ADDONS)
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithText(OPEN_ADDONS).fetchSemanticsNode()
        val card = surfaceOf(NO_SOURCES_TITLE)
        val guide = surfaceOf(GUIDE_TITLE)
        println("first-run-guide: $device card=$card guide=$guide button=${button.boundsInRoot} hinge=$bentHinge window=$root")
        check(button.boundsInRoot.bottom <= root.bottom && button.boundsInRoot.height == button.size.height.toFloat()) {
            "Open Addons at ${button.boundsInRoot} is not whole in the window $root at scroll 0 on $device"
        }
        val urls = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text] }.map { it.text }
            .filter { "http" in it || "://" in it }
        check(urls.isEmpty()) { "Home's first run shows URLs on $device: $urls" }
        if (device in GUIDE_OPEN_WINDOWS) {
            compose.onNodeWithText(OPEN_ADDONS).performClick()
            advance(2_000)
            capture("home-first-run-guide-open")
            check(hasText(ADDON_URL_FIELD)) { "Open Addons did not open the Addons page on $device" }
        }
    }

    /** The bounds of the card showing [text]: its surface is the text's nearest semantics ancestor. */
    private fun surfaceOf(text: String) = checkNotNull(compose.onNodeWithText(text).fetchSemanticsNode().parent).boundsInRoot

    /**
     * Home with the mini player's resume card (r013 U3) for S1E8 at 17 of 48 min. Logs `mini-player:` with the card's
     * bounds and the hinge, and fails if the card lies across a bent hinge or within HingeClearance of it.
     */
    @Test
    fun homeMiniPlayer() {
        MiniPlayerSession.show(fixtureMiniPlayerItem())
        try {
            onDevice {
                showApp()
                capture("home-mini-player")
                val card = compose.onNodeWithContentDescription(MINI_PLAYER_RESUME).fetchSemanticsNode()
                    .let { generateSequence(it) { node -> node.parent }.last { n -> n.boundsInRoot.width <= MINI_PLAYER_MAX_PX * density } }
                val bounds = card.boundsInWindow
                val crease = bentHinge
                val clearance = HingeClearance.value * density
                val gap = crease?.let {
                    if (it.width() < it.height()) minOf(kotlin.math.abs(bounds.left - it.right), kotlin.math.abs(it.left - bounds.right))
                    else minOf(kotlin.math.abs(bounds.top - it.bottom), kotlin.math.abs(it.top - bounds.bottom))
                }
                println("mini-player: $device card=$bounds hinge=$crease gapPx=$gap clearancePx=$clearance")
                crease?.let {
                    val across = bounds.left < it.right && bounds.right > it.left && bounds.top < it.bottom && bounds.bottom > it.top
                    check(!across) { "mini player $bounds lies across the hinge $it on $device" }
                    check(gap!! >= clearance - 1) { "mini player $bounds is only $gap px from the hinge $it on $device" }
                }
                assertClearOfHinge("The Tabletop Society")
            }
        } finally {
            MiniPlayerSession.dismiss()
        }
    }

    @Test
    fun details() = onDevice {
        showApp(route = DetailRoute(type = "series", id = SERIES_ID))
        capture("details")
        if (device == FoldDevice.PhoneLandscape) {
            val title = compose.onAllNodesWithText("The Tabletop Society")[0].fetchSemanticsNode().boundsInRoot
            val play = compose.onNode(androidx.compose.ui.test.hasText("Play S1 E1") and hasClickAction()).fetchSemanticsNode().boundsInRoot
            assertEquals(title.left, play.left, "Play starts under the title")
        }
    }

    /** The episode finder (Alpha 7's, which replaced fx-s1's "Jump to episode") searching for episode 9. */
    @Test
    fun detailsEpisodeNavigator() {
        assumeTrue("$device is not a page-shot window", device in PAGE_WINDOWS)
        onDevice {
            showApp(route = DetailRoute(type = "series", id = SERIES_ID))
            scrollTo(hasContentDescription(FIND_EPISODES))
            tap(FIND_EPISODES)
            advance(500)
            compose.onNode(hasSetTextAction()).performTextInput(JUMP_TARGET)
            advance(1_000)
            capture("details-episode-navigator")
            assertClearOfHinge(hasSetTextAction())
        }
    }

    @Test
    fun search() = app(screen = "search", tab = "Search")

    /** Saved titles in the default layout: a row per list. */
    @Test
    fun library() = withSavedLibrary(LibraryLayoutMode.HORIZONTAL) { app(screen = "library", tab = "Library") }

    /**
     * Nothing saved, in book posture: the "Your library is empty" card, like Home's empty card (r015 U2), must keep to
     * the left pane. Logs `library-empty:` with the card's bounds and fails if it reaches the bent hinge.
     */
    @Test
    fun libraryEmpty() {
        assumeTrue("$device is not the book window", device == FoldDevice.FoldInnerBook)
        onDevice {
            showApp(tab = "Library")
            capture("library-empty")
            val card = emptyCardBounds()
            val crease = checkNotNull(bentHinge) { "no bent hinge on $device" }
            println("library-empty: $device card=$card hinge=$crease")
            check(card.right <= crease.left) { "the empty card $card reaches the hinge $crease on $device" }
        }
    }

    /** The empty card: the smallest node holding both its title and its message. */
    private fun emptyCardBounds(): androidx.compose.ui.geometry.Rect {
        val message = compose.onAllNodesWithText(LIBRARY_EMPTY_MESSAGE)[0].fetchSemanticsNode()
        val messageAncestors = generateSequence(message) { it.parent }.map { it.id }.toSet()
        val title = compose.onAllNodesWithText(LIBRARY_EMPTY_TITLE)[0].fetchSemanticsNode()
        return generateSequence(title) { it.parent }.first { it.id in messageAncestors }.boundsInWindow
    }

    /** Saved titles in the grid layout, which FoldGrid splits at the hinge. */
    @Test
    fun libraryGrid() = withSavedLibrary(LibraryLayoutMode.VERTICAL) { app(screen = "library-grid", tab = "Library") }

    /**
     * The grid's two chip rows (r011 E1): at rest, a `chip-rest:` line lists any chip that crosses the start of its
     * row's end fade; then each row that scrolls is moved halfway along, where the chip gaps must stay even.
     */
    @Test
    fun libraryGridChipsScrolled() {
        assumeTrue("$device is not a chip-row window", device in CHIP_ROW_WINDOWS)
        withSavedLibrary(LibraryLayoutMode.VERTICAL) {
            onDevice {
                showApp(tab = "Library")
                println("chip-rest: $device chips across the fade start: ${chipsAcrossFadeStart()}")
                compose.mainClock.autoAdvance = true // scroll actions animate
                val rows = compose.onAllNodes(scrollingChipRow)
                rows.fetchSemanticsNodes().forEachIndexed { index, row ->
                    val range = row.config[SemanticsProperties.HorizontalScrollAxisRange]
                    rows[index].performSemanticsAction(SemanticsActions.ScrollBy) { it(range.maxValue() / 2, 0f) }
                }
                compose.mainClock.autoAdvance = false
                advance(500)
                capture("library-grid-chips-scrolled")
            }
        }
    }

    @Test
    fun settings() = app(screen = "settings", tab = "Profile")

    /**
     * Settings in an 800×360 window (a wide, short split pane), which no matrix device has: the tablet layout's
     * sidebar and end pane at 360 dp tall. Shot once, on the [FoldDevice.PhoneLandscape] run.
     */
    @Test
    fun settingsWideShort() {
        assumeTrue("$device is not the wide-short shot window", device == FoldDevice.PhoneLandscape)
        onDevice(DeviceWindow(WIDE_SHORT_WIDTH, device.heightDp, hinge = null)) {
            showApp(tab = "Profile")
            capture("settings-800x360")
        }
    }

    /** Settings → Playback → Player interface, scrolled to the per-gesture switches under "Touch gestures". */
    @Test
    fun settingsPlayback() = onDevice {
        openSettingsPage(MEDIA_CATEGORY, PLAYBACK_PAGE)
        tapText(PLAYER_INTERFACE_PAGE)
        scrollTo(HOLD_SPEED_SETTING)
        capture("settings-playback")
    }

    /**
     * Settings → Playback → Audio with the night schedule on, 22:00–07:00 (r020 T3), then its "Starts at" dialog and
     * the older Night Mode dialog (T1): each keeps to one pane of a bent hinge. The page's own rows are checked in book
     * posture only.
     */
    @Test
    fun settingsPlaybackAudio() = onDevice {
        openSettingsPage(MEDIA_CATEGORY, PLAYBACK_PAGE)
        tapText(AUDIO_PAGE)
        PlayerSettingsRepository.setNightModeSchedule(NightModeSchedule(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60))
        try {
            advance(1_000)
            scrollTo(NIGHT_LEVEL)
            capture("settings-playback-audio")
            // Book puts the page in the end pane; a tabletop page scrolls its rows over the crease like any list.
            if (device.posture == Posture.Book) assertClearOfHinge(*NIGHT_SCHEDULE_ROWS)
            tapText(NIGHT_START)
            capture("settings-playback-night-start")
            assertClearOfHinge(*NIGHT_START_OPTIONS, DONE) // only the dialog shows these
            compose.onNodeWithText(DONE).performClick()
            advance(1_000)
            tapText(NIGHT_MODE)
            capture("settings-playback-night-mode")
            assertClearOfHinge(NIGHT_MODE_STRONG, DONE)
        } finally {
            PlayerSettingsRepository.setNightModeSchedule(NightModeSchedule())
        }
    }

    /** Settings → Account for a guest: data stays on this device, and no sign-in that can only fail. */
    @Test
    fun settingsAccountGuest() = settingsPage("settings-account-guest", YOU_CATEGORY, ACCOUNT_PAGE, guest = true)

    /** Settings → Tracking: Trakt and Simkl explain why they cannot connect in this build. */
    @Test
    fun settingsTracking() = settingsPage("settings-tracking", SERVICES_CATEGORY, TRACKING_PAGE) {
        tapText(TRAKT_UNAVAILABLE) // the first card's subtitle expands it
        capture("settings-tracking-trakt")
    }

    /** Settings → Integrations: TMDB and MDBList without built-in keys. */
    @Test
    fun settingsIntegrations() = settingsPage("settings-integrations", SERVICES_CATEGORY, INTEGRATIONS_PAGE)

    /**
     * The "Your Trakt app keys" card under the Trakt card (r012 #27), with fake keys only: both typed (masked), then
     * saved. Then, with Trakt connected, Remove asks first, and while the revoke is held Save/Remove are disabled.
     */
    @Test
    fun settingsTraktKeys() {
        assumeTrue("$device is not a page-shot window", device in PAGE_WINDOWS)
        withTraktKeyStorage(FixtureCipher()) {
            onDevice {
                openSettingsPage(SERVICES_CATEGORY, TRACKING_PAGE)
                enterFakeTraktKeys()
                capture("settings-trakt-keys")
                tapText(SAVE_TRAKT_KEYS)
                scrollTo(TRAKT_KEYS_SAVED)
                capture("settings-trakt-keys-saved")
            }
            connectTraktWithFakeToken()
            HeldTraktDisconnect().use { disconnect ->
                onDevice {
                    openSettingsPage(SERVICES_CATEGORY, TRACKING_PAGE, disconnect::disconnectAndAwait)
                    tapText(REMOVE_TRAKT_KEYS)
                    capture("settings-trakt-keys-confirm")
                    compose.onAllNodesWithText(DISCONNECT).onLast().performClick() // the dialog's, not the card's
                    check(disconnect.awaitStarted()) { "The Trakt disconnect never started on $device" }
                    advance(500)
                    compose.onNodeWithText(TRAKT_KEYS_DISCONNECTING).assertExists()
                    capture("settings-trakt-keys-busy")
                    disconnect.release()
                    compose.waitUntil(REVOKE_WAIT_MS) { TraktUserKeys.keys.value == null }
                }
            }
        }
    }

    /** A Keystore that cannot encrypt: Save shows "Couldn't save the keys on this device". */
    @Test
    fun settingsTraktKeysFailed() {
        assumeTrue("$device is not a page-shot window", device in PAGE_WINDOWS)
        withTraktKeyStorage(FixtureCipher(failing = true)) {
            onDevice {
                openSettingsPage(SERVICES_CATEGORY, TRACKING_PAGE)
                enterFakeTraktKeys()
                tapText(SAVE_TRAKT_KEYS)
                scrollTo(SAVE_TRAKT_KEYS)
                capture("settings-trakt-keys-failed")
            }
        }
    }

    /**
     * Types a query with the device flat, then bends the hinge mid-typing. Logs whether the field keeps focus and
     * text (the soft keyboard follows focus), as `search-fold:` lines in the test's stdout.
     */
    @Test
    fun searchWhileFolding() {
        assumeTrue("$device has no hinge to bend", device.posture in BENDABLE)
        onDevice {
            showApp(tab = "Search", posture = State.FLAT)
            compose.onNode(hasSetTextAction()).performClick().performTextInput(SEARCH_QUERY)
            advance(1_000)
            capture("search-typing-flat")
            fold(State.HALF_OPENED)
            advance(1_000)
            capture("search-typing-folded")
            val fields = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
            println(
                "search-fold: $device fields=${fields.size} " + fields.joinToString { field ->
                    "focused=${field.config.getOrNull(SemanticsProperties.Focused)} " +
                        "text='${field.config.getOrNull(SemanticsProperties.EditableText)}'"
                },
            )
        }
    }

    /**
     * A series episode; in book posture the episode list fills the side pane. On tabletop, where the controls below the
     * hinge carry Moments, `player-moments` then shows the opened Moments panel with two saved marks (r018 m3).
     */
    @Test
    fun player() = player(screen = "player", window = device.playerWindow) {
        if (device.posture == Posture.Tabletop) captureMomentsPanel()
    }

    /** Skip Intro and the next-episode card over the controls, on the hand's side of an inner screen. */
    @Test
    fun playerPrompts() = playerShot("player-prompts", prompts = PlayerPrompts(skip = true, nextEpisode = true))

    @Test
    fun playerSkipIntro() = playerShot("player-skip", prompts = PlayerPrompts(skip = true))

    @Test
    fun playerNextEpisode() = playerShot("player-next", prompts = PlayerPrompts(nextEpisode = true))

    /** Every control over a white frame, the brightest there is. */
    @Test
    fun playerWhiteFrame() = playerShot("player-white", whiteFrame = true, prompts = PlayerPrompts(skip = true, nextEpisode = true))

    @Test
    fun playerLeftHand() {
        FoldOptions.chooseDockSide(FoldDockSide.Left)
        try {
            playerShot("player-left", prompts = PlayerPrompts(skip = true, nextEpisode = true))
        } finally {
            FoldOptions.chooseDockSide(FoldDockSide.Right)
        }
    }

    @Test
    fun playerSolid() {
        FoldGlassSettings.setPreference(FoldGlassPreference.Solid)
        try {
            playerShot("player-solid", prompts = PlayerPrompts(skip = true, nextEpisode = true))
        } finally {
            FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
        }
    }

    private fun playerShot(screen: String, whiteFrame: Boolean = false, prompts: PlayerPrompts? = null) = onDevice(device.playerWindow) {
        show { AppEnvironment { SeriesPlayer(fixtures.episodes(SERIES_ID), whiteFrame = whiteFrame, prompts = prompts) } }
        advance(1_000)
        settleImages()
        advance(700)
        capture(screen)
        assertClearOfHinge(*listOfNotNull(SKIP_INTRO.takeIf { prompts?.skip == true }, NEXT_EPISODE.takeIf { prompts?.nextEpisode == true }).toTypedArray())
    }

    private fun FoldWindow.captureMomentsPanel() {
        PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        FoldMomentsStore.Default.setMarks(MOMENTS_KEY, SAVED_MOMENTS_MS)
        try {
            show { AppEnvironment { SeriesPlayer(fixtures.episodes(SERIES_ID)) } }
            advance(1_000)
            scrollTo(hasContentDescription(OPEN_MOMENTS))
            tap(OPEN_MOMENTS)
            advance(1_000)
            capture("player-moments")
        } finally {
            FoldMomentsStore.Default.setMarks(MOMENTS_KEY, emptyList())
        }
    }

    /** A movie in book posture, where the side pane shows what it is about. Other postures match [player]. */
    @Test
    fun playerMovie() {
        assumeTrue("$device is not in book posture", device.posture == Posture.Book)
        player(screen = "player-movie", window = device.playerWindow, movie = true)
    }

    /** Halfway through the flat → book and book → flat transitions: the video resizes and the pane slides. */
    @Test
    fun playerPostureTransition() {
        assumeTrue("$device is not in book posture", device.posture == Posture.Book)
        onDevice(device.playerWindow) {
            show(posture = State.FLAT) { AppEnvironment { SeriesPlayer(fixtures.episodes(SERIES_ID)) } }
            advance(1_000)
            fold(State.HALF_OPENED)
            settleImages() // the side pane's episode thumbnails
            advance(TRANSITION_MIDPOINT_MS)
            capture("player-fold-midway")
            advance(1_000)
            fold(State.FLAT)
            advance(TRANSITION_MIDPOINT_MS)
            capture("player-unfold-midway")
        }
    }

    /** Halfway through flat → tabletop and back: the video shrinks into the top half and the controls slide in. */
    @Test
    fun playerTabletopTransition() {
        assumeTrue("$device is not in tabletop posture", device.posture == Posture.Tabletop)
        onDevice(device.playerWindow) {
            show(posture = State.FLAT) { AppEnvironment { SeriesPlayer(fixtures.episodes(SERIES_ID)) } }
            advance(1_000)
            fold(State.HALF_OPENED)
            advance(TRANSITION_MIDPOINT_MS)
            capture("player-tabletop-midway")
            advance(1_000)
            fold(State.FLAT)
            advance(TRANSITION_MIDPOINT_MS)
            capture("player-untabletop-midway")
        }
    }

    /** Split-screen leaves a portrait window portrait (no landscape lock), so narrow controls still need checking. */
    @Test
    fun playerSplitScreen() {
        assumeTrue("the player is not rotated on $device", device.playerWindow != device.window)
        player(screen = "player-split", window = device.window)
    }

    /**
     * The player in split-screen panes as tall as the inner screen (r012 #26): below 412 dp wide it shows the compact
     * row (⟲10 ⏸ ⟳10, the timeline, an overflow menu); 480 dp keeps the full controls. The 360 dp pane is shot again
     * with the overflow menu open.
     */
    @Test
    fun playerCompact() {
        assumeTrue("$device is not the compact-player device", device == FoldDevice.FoldInnerFlat)
        COMPACT_PANE_WIDTHS.forEach { width ->
            player(screen = "player-compact-$width", window = DeviceWindow(width, device.heightDp, hinge = null))
        }
        onDevice(DeviceWindow(COMPACT_MENU_PANE_WIDTH, device.heightDp, hinge = null)) {
            show(posture = null) { AppEnvironment { SeriesPlayer(fixtures.episodes(SERIES_ID)) } }
            advance(1_000)
            tap(MORE_CONTROLS)
            advance(500)
            capture("player-compact-menu")
        }
    }

    /** The player in a split-screen pane under 200 dp tall (r012 #26): only the title, play/pause and the timeline. */
    @Test
    fun playerStrip() {
        assumeTrue("$device is not a strip-player window", device in STRIP_WINDOWS)
        player(screen = "player-strip", window = DeviceWindow(device.playerWindow.widthDp, STRIP_PANE_HEIGHT, hinge = null))
    }

    /**
     * Subtitles in picture-in-picture (r012 #11): one cue in three PiP-sized frames. First at scale 1 (r011's size),
     * then at the scale the player passes in PiP for a player 360 dp tall (the cover) and 840 dp tall (the inner screen).
     */
    @Test
    fun playerPipSubtitles() {
        assumeTrue("$device is not the PiP-shot window", device == FoldDevice.FoldCover)
        onDevice(device.playerWindow) {
            show { AppEnvironment { PipSubtitleFrames() } }
            advance(500)
            capture("player-pip-subtitles")
        }
    }

    /** The player's sleep timer: its button in the top bar opens the sheet of choices. */
    @Test
    fun playerSleepMenu() {
        assumeTrue("$device is not a sleep-timer window", device in SLEEP_MENU_WINDOWS)
        onDevice(device.playerWindow) {
            show { AppEnvironment { SeriesPlayer(fixtures.episodes(SERIES_ID), sleepTimer = SleepTimer { 0L }) } }
            advance(1_000)
            tap(SLEEP_TIMER)
            advance(1_000)
            capture("player-sleep-menu")
        }
    }

    /** A 30-minute timer just started: the button shows the time left instead of the moon. */
    @Test
    fun playerSleepActive() {
        assumeTrue("$device is not a sleep-timer window", device == FoldDevice.FoldInnerFlat)
        val timer = SleepTimer { 0L }.apply { select(SleepTimerChoice.Minutes(30)) }
        player(screen = "player-sleep-active", window = device.playerWindow, sleepTimer = timer)
    }

    /** 5 s before a 15-minute timer pauses: halfway through the fade, so the video is dimmed to about 40%. */
    @Test
    fun playerSleepFade() {
        assumeTrue("$device is not a sleep-fade window", device in SLEEP_FADE_WINDOWS)
        var nowMs = 0L
        val timer = SleepTimer { nowMs }.apply { select(SleepTimerChoice.Minutes(15)) }
        nowMs = 15 * 60_000L - FADE_REMAINING_MS // the clock stands still from here, so the fade holds
        player(screen = "player-sleep-fade", window = device.playerWindow, sleepTimer = timer)
    }

    /**
     * Mid-scrub with seek previews: a finger held on the timeline at 60% shows the frame bubble. The bubble is a
     * popup window, which [FoldWindow.capture] draws over the screen.
     */
    @Test
    fun playerScrub() {
        assumeTrue("$device is not a seek-preview window", device in SCRUB_WINDOWS)
        onDevice(device.playerWindow) {
            show {
                AppEnvironment {
                    CompositionLocalProvider(LocalSeekPreviewFrames provides FixtureSeekFrames) {
                        SeriesPlayer(fixtures.episodes(SERIES_ID))
                    }
                }
            }
            advance(1_000)
            val timeline = compose.onNodeWithContentDescription(PLAYBACK_POSITION)
            timeline.performTouchInput {
                down(centerLeft + Offset(width * SCRUB_START_FRACTION, 0f))
                moveTo(centerLeft + Offset(width * SCRUB_FRACTION, 0f))
            }
            advance(500)
            capture("player-scrub")
            timeline.performTouchInput { up() }
        }
    }

    /**
     * The player's audio panel over S1E8 (r008 T4, r009 T1). Flat it opens over the whole window; in book posture it
     * replaces the side pane, and in tabletop it stays below the hinge. Fails if a track or section lies across a
     * bent hinge.
     */
    @Test
    fun playerAudio() = playerPanel("player-audio", AUDIO_PANEL_TEXTS) { FixtureAudioPanel() }

    /** The subtitle panel, placed like [playerAudio]. Logs `delay-label:` (line count, cut, bounds) for "Subtitle Delay". */
    @Test
    fun playerSubtitles() = playerPanel("player-subtitles", SUBTITLE_PANEL_TEXTS) {
        FixtureSubtitlePanel()
    }.also { logDelayLabel("en") }

    /**
     * The subtitle panel with a file opened from the device selected: "Movie.srt" under a "From file" badge, beneath
     * Unknown (r018 m3, r019 n2).
     * Opened over the settled player, as a user opens it, so the language list scrolls Unknown into view on a frame.
     */
    @Test
    fun playerSubtitlesFromFile() = onDevice(device.playerWindow) {
        var open by mutableStateOf(false)
        val panel: @Composable () -> Unit = { FixtureSubtitlePanel(openedFile = OPENED_FILE) }
        show { AppEnvironment { SeriesPlayer(fixtures.episodes(SERIES_ID), modals = panel.takeIf { open }) } }
        advance(1_000)
        open = true
        advance(1_000)
        capture("player-subtitles-file")
        assertClearOfHinge(OPENED_FILE.display)
    }

    /**
     * Stream info over S1E8, then with its hidden frame-rate readout shown (r023 goal 4): a long press on the text
     * adds the DISPLAY section, refresh rate and late frames, under the source, video, audio and subtitle sections. It
     * opens in the player's modal pane, as in the app: the screen when flat, below the hinge in tabletop. Robolectric's
     * display runs at 60 Hz and draws no counted frames, so the values are placeholders; the layout is what is shot.
     */
    @Test
    fun playerStreamInfo() = onDevice(device.playerWindow) {
        show { AppEnvironment { SeriesPlayer(fixtures.episodes(SERIES_ID), modals = { FixtureStreamInfo() }) } }
        advance(1_000)
        capture("player-stream-info")
        compose.onNodeWithText(STREAM_INFO_SOURCE, useUnmergedTree = true).performTouchInput { longClick() }
        advance(1_000) // the readout's first sample
        capture("player-stream-info-fps")
        compose.onNodeWithText(STREAM_INFO_DISPLAY, useUnmergedTree = true).assertExists()
        assertClearOfHinge(STREAM_INFO_DISPLAY, STREAM_INFO_REFRESH_RATE, STREAM_INFO_LATE_FRAMES)
    }

    /**
     * The subtitle panel in German on the short windows (r016 U1): the 640×360 phone and the cover's 800×360 player,
     * where "Subtitle Delay" sits under the title. Logs `delay-label:` like [playerSubtitles].
     */
    @Test
    fun playerSubtitlesGerman() {
        assumeTrue("$device has no short player window", device in SHORT_PLAYER_WINDOWS)
        val english = Locale.getDefault()
        Locale.setDefault(Locale.GERMAN)
        try {
            playerPanel("player-subtitles-de", SUBTITLE_PANEL_TEXTS, device.playerWindow.copy(locale = "de")) {
                FixtureSubtitlePanel()
            }.also { logDelayLabel("de") }
        } finally {
            Locale.setDefault(english)
        }
    }

    /** Logs `delay-label:` with each "Subtitle Delay" label's line count, ellipsis and bounds (the panel is closed by now). */
    private var delayLabels = emptyList<String>()

    private fun logDelayLabel(language: String) = println("delay-label: $device $language ${delayLabels.joinToString()}")

    /** Reads the delay labels of the open panel into [delayLabels], for [logDelayLabel]. */
    private fun readDelayLabels() {
        delayLabels = compose.onAllNodesWithText(DELAY_LABEL, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val layout = layouts.singleOrNull()
            "lines=${layout?.lineCount} cut=${layout?.isLineEllipsized(0)} at=${node.boundsInRoot}"
        }
    }

    /**
     * "Size on this screen" (#10, r015 U3 + E2b): one cue drawn by the styled overlay with the window's size as its
     * `userScale`, under the control. On cover-class windows the control's + is pressed twice (COVER = 120 %) and the
     * cue must grow; on the inner screen COVER is set to 120 % first and the cue must stay at INNER's 100 %.
     * Logs `subtitle-size:` with the cue's height before and after.
     */
    @Test
    fun playerSubtitleSize() {
        assumeTrue("$device is not a subtitle-size window", device in SUBTITLE_SIZE_WINDOWS)
        val sizeClass = if (device == FoldDevice.FoldInnerFlat) SubtitleSizeClass.INNER else SubtitleSizeClass.COVER
        if (sizeClass != SubtitleSizeClass.COVER) SubtitleSizeByClass.setScale(SubtitleSizeClass.COVER, SIZE_STEPPED)
        try {
            onDevice(device.playerWindow) {
                show { AppEnvironment { SubtitleSizeFrame() } }
                advance(500)
                val before = cueHeight()
                if (sizeClass == SubtitleSizeClass.COVER) {
                    capture("player-subtitle-size-100")
                    repeat(2) { sizeIncrease().performClick(); advance(300) }
                }
                advance(500)
                capture("player-subtitle-size")
                val after = cueHeight()
                println(
                    "subtitle-size: $device class=$sizeClass scale=${SubtitleSizeByClass.scale(sizeClass)} " +
                        "cover=${SubtitleSizeByClass.scale(SubtitleSizeClass.COVER)} cueHeight before=$before after=$after",
                )
                if (sizeClass == SubtitleSizeClass.COVER) {
                    check(after > before) { "the cue is $after px at 120 %, not larger than $before px at 100 %, on $device" }
                    assertStepperBound(SIZE_MAX, "player-subtitle-size-200", disabled = SIZE_LARGER, enabled = SIZE_SMALLER)
                    assertStepperBound(SIZE_MIN, "player-subtitle-size-50", disabled = SIZE_SMALLER, enabled = SIZE_LARGER)
                } else {
                    check(after == before) { "COVER's 120 % changed the inner cue from $before to $after px on $device" }
                }
            }
        } finally {
            SubtitleSizeClass.entries.forEach { SubtitleSizeByClass.setScale(it, 1f) }
        }
    }

    /** At COVER = [scale] the step button [disabled] is disabled (TalkBack reads it so) and [enabled] is not. */
    private fun FoldWindow.assertStepperBound(scale: Float, screen: String, disabled: String, enabled: String) {
        SubtitleSizeByClass.setScale(SubtitleSizeClass.COVER, scale)
        advance(500)
        capture(screen)
        fun isEnabled(label: String) = SemanticsProperties.Disabled !in compose.onNodeWithContentDescription(label).fetchSemanticsNode().config
        println("subtitle-size-bound: $device scale=$scale '$disabled' enabled=${isEnabled(disabled)} '$enabled' enabled=${isEnabled(enabled)}")
        check(!isEnabled(disabled) && isEnabled(enabled)) { "at ${scale * 100} % '$disabled' should be disabled and '$enabled' enabled on $device" }
    }

    /**
     * Exo's own `SubtitleView` (SRT and other text cues; ASS goes through libass, which the host cannot draw) at the
     * cover's 100 % and 120 %, through the engine's [applySubtitleStyle]: `player-exo-subtitle-size-100` and
     * `player-exo-subtitle-size`. Fails unless the cue's ink grows; logs `exo-subtitle-size:`.
     */
    @Test
    fun playerExoSubtitleSize() {
        assumeTrue("$device is not a cover-class subtitle window", device in EXO_SIZE_WINDOWS)
        onDevice(device.playerWindow) {
            var scale by mutableStateOf(1f)
            show {
                AndroidView(
                    factory = { context ->
                        PlayerView(context).apply {
                            setShutterBackgroundColor(AndroidColor.rgb(0x22, 0x30, 0x40))
                            subtitleView?.setCues(listOf(Cue.Builder().setText(SIZE_CUE_TEXT).build()))
                        }
                    },
                    update = { it.applySubtitleStyle(SubtitleStyleState.DEFAULT, pipVideoHeightPx = null, classScale = scale) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            advance(500)
            capture("player-exo-subtitle-size-100")
            val before = cueInkHeight()
            scale = SIZE_STEPPED
            advance(500)
            capture("player-exo-subtitle-size")
            val after = cueInkHeight()
            println("exo-subtitle-size: $device ink before=$before after=$after ratio=${after.toFloat() / before}")
            check(after > before) { "Exo's cue ink is $after px at 120 %, $before px at 100 %, on $device" }
        }
    }

    /** Rows of the window holding near-white (cue text) pixels, first to last. */
    private fun cueInkHeight(): Int {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val rows = (0 until pixels.height).filter { y ->
            (0 until pixels.width step 2).any { x -> pixels[x, y].let { it.red > 0.9f && it.green > 0.9f && it.blue > 0.9f } }
        }
        check(rows.isNotEmpty()) { "no cue drawn on $device" }
        return rows.last() - rows.first() + 1
    }

    private fun cueHeight(): Float = compose.onAllNodesWithText(SIZE_CUE_TEXT, substring = true)[0].fetchSemanticsNode().boundsInRoot.height

    /** The control's "+": of its clickables (−, +, Reset) the one right of − that is not Reset. */
    private fun sizeIncrease() = compose.onAllNodes(
        hasClickAction() and hasAnyAncestor(hasTestTag(SubtitleSizeControlTag)) and !androidx.compose.ui.test.hasText("Reset"),
    ).let { buttons ->
        val nodes = buttons.fetchSemanticsNodes()
        buttons[nodes.indices.maxBy { nodes[it].boundsInRoot.left }]
    }

    /**
     * The subtitle panel with a release's 14 languages (r011 review #4): stacked in narrow panes, the Languages list
     * should still let the Subtitles rail peek into view. Also shot on the upright window where the player is rotated
     * (a portrait split screen keeps it upright).
     */
    @Test
    fun playerSubtitlesLong() {
        playerPanel("player-subtitles-long", LONG_SUBTITLE_TEXTS) { FixtureSubtitlePanel(LONG_SUBTITLE_TRACKS) }
        if (device.playerWindow != device.window) {
            playerPanel("player-subtitles-long-upright", LONG_SUBTITLE_TEXTS, device.window) {
                FixtureSubtitlePanel(LONG_SUBTITLE_TRACKS)
            }
        }
    }

    /**
     * A signed-in start on a PIN profile opens "Enter PIN" over "Who's watching?". Fails if the title or a key lies
     * across a bent hinge: in book posture the dialog sits in the end pane, in tabletop in the top pane (r011 U3).
     *
     * Then a tap outside the dialog, low on the screen (in the start pane in book posture), is logged as a
     * `pin-dismiss:` line: it should close the dialog in every posture (r010 review #8).
     */
    @Test
    fun profilePin() {
        assumeTrue("$device is not a profile-picker window", device in PROFILE_PICKER_WINDOWS)
        withPinProfile {
            onDevice {
                show {
                    AppEnvironment {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            ProfileSelectionScreen(
                                onProfileSelected = {},
                                onEditProfile = {},
                                onAddProfile = {},
                                onBack = {},
                                startupUnlockProfileIndex = 1,
                            )
                        }
                    }
                }
                advance(2_000)
                capture("profiles-pin")
                assertClearOfHinge(ENTER_PIN, *PIN_KEYS)
                val outsideX = if (device.posture == Posture.Book) START_PANE_X else 0.5f
                tapTopWindowAt(xFraction = outsideX, yFraction = OUTSIDE_PIN_DIALOG_Y)
                println("pin-dismiss: $device a tap outside the dialog closes it=${!hasText(ENTER_PIN)}")
            }
            // N6 (r020 T2): with fingerprint unlock on, the keypad offers "Use fingerprint" under it.
            withFingerprintUnlock {
                onDevice {
                    show {
                        AppEnvironment {
                            CompositionLocalProvider(LocalProfileBiometricPromptOverride provides FixtureBiometricPrompt) {
                                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                                    ProfileSelectionScreen(
                                        onProfileSelected = {},
                                        onEditProfile = {},
                                        onAddProfile = {},
                                        onBack = {},
                                        startupUnlockProfileIndex = 1,
                                    )
                                }
                            }
                        }
                    }
                    advance(2_000)
                    capture("profiles-pin-fingerprint")
                    assertClearOfHinge(ENTER_PIN, USE_FINGERPRINT, *PIN_KEYS)
                }
            }
        }
    }

    /**
     * Edit Profile with its "Remove PIN Lock" dialog open (r011 review #6). Fails if the title or a key lies across a
     * bent hinge. The Security card needs a signed-in account (a guest cannot use a PIN), so the dialog is opened
     * here as ProfileEditScreen opens it.
     */
    @Test
    fun profileEditPin() {
        assumeTrue("$device is not a profile-picker window", device in PROFILE_PICKER_WINDOWS)
        withPinProfile {
            val profile = ProfileRepository.state.value.profiles.first { it.pinEnabled }
            onDevice {
                show {
                    AppEnvironment {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            ProfileEditScreen(profile = profile, onBack = {}, onSaved = {})
                        }
                        PinEntryDialog(
                            profileName = REMOVE_PIN_TITLE,
                            onVerify = { PinVerifyResult(unlocked = false) },
                            onDismiss = {},
                        )
                    }
                }
                advance(2_000)
                capture("profiles-edit-pin")
                assertClearOfHinge(REMOVE_PIN_TITLE, *PIN_KEYS)
            }
            // N6 (r020 T2): signed in, the Security card has the fingerprint switch (on). Turned off and on again,
            // it asks for the PIN first.
            AuthRepository.showSignedInForTest(PIN_USER)
            withFingerprintUnlock {
                onDevice {
                    show {
                        AppEnvironment {
                            CompositionLocalProvider(LocalProfileBiometricPromptOverride provides FixtureBiometricPrompt) {
                                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                                    ProfileEditScreen(profile = profile, onBack = {}, onSaved = {})
                                }
                            }
                        }
                    }
                    advance(2_000)
                    scrollTo(FINGERPRINT_SWITCH_TEXT) // the row's last line, so the whole row is in view
                    capture("profiles-edit-fingerprint")
                    assertClearOfHinge(REMOVE_PIN_LOCK, FINGERPRINT_SWITCH)
                    repeat(2) { // off, then on: turning it on opens the PIN check
                        fingerprintSwitch().performClick()
                        advance(1_000)
                    }
                    check(hasText(FINGERPRINT_PIN_CHECK)) { "Turning fingerprint unlock on did not ask for the PIN on $device" }
                    capture("profiles-edit-fingerprint-pin")
                    assertClearOfHinge(FINGERPRINT_PIN_CHECK, *PIN_KEYS)
                }
            }
        }
    }

    /**
     * "Who's watching?" with four profiles, then in Manage Profiles mode (Done and Add Profile). Fails if a name, the
     * title or a button lies across a bent hinge (r008 T1).
     */
    @Test
    fun profilePicker() {
        assumeTrue("$device is not a profile-picker window", device in PROFILE_PICKER_WINDOWS)
        asGuest {
            runBlocking {
                PICKER_PROFILES.forEachIndexed { index, name ->
                    ProfileRepository.createProfile(name = name, avatarColorHex = PROFILE_COLORS[index % PROFILE_COLORS.size])
                }
            }
            onDevice {
                show {
                    AppEnvironment {
                        // The screen is transparent: the app draws it over its dark backdrop.
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            ProfileSelectionScreen(onProfileSelected = {}, onEditProfile = {}, onAddProfile = {}, onBack = {})
                        }
                    }
                }
                advance(2_000) // the cards' entry animations
                capture("profiles-picker")
                assertClearOfHinge(WHO_IS_WATCHING, MANAGE_PROFILES, *PICKER_PROFILES.toTypedArray())
                tapText(MANAGE_PROFILES)
                capture("profiles-picker-manage")
                assertClearOfHinge(WHO_IS_WATCHING, DONE, ADD_PROFILE, *PICKER_PROFILES.toTypedArray())
            }
        }
    }

    /** A signed-in start whose cached profile "Viewer 1" is PIN-locked, as ProfileSelectionFoldTest sets it up. */
    private fun withPinProfile(block: () -> Unit) = asGuest {
        ProfileStorage.savePayload(PIN_PROFILES_PAYLOAD)
        ProfileRepository.loadCachedProfiles()
        block()
    }

    /** The switch on the "Unlock with fingerprint" row, centred beside its title and text (the screen has others). */
    private fun fingerprintSwitch(): SemanticsNodeInteraction {
        val top = compose.onNodeWithText(FINGERPRINT_SWITCH).fetchSemanticsNode().boundsInRoot.top
        val bottom = compose.onNodeWithText(FINGERPRINT_SWITCH_TEXT).fetchSemanticsNode().boundsInRoot.bottom
        val switches = compose.onAllNodes(isToggleable())
        val index = switches.fetchSemanticsNodes().indexOfFirst { it.boundsInRoot.center.y in top..bottom }
        check(index >= 0) { "No switch beside \"$FINGERPRINT_SWITCH\" on $device" }
        return switches[index]
    }

    /** Fingerprint unlock turned on for "Viewer 1" on this device, as Edit Profile turns it on; off again after. */
    private fun withFingerprintUnlock(block: () -> Unit) {
        ProfilePinCacheStorage.initialize(RuntimeEnvironment.getApplication())
        ProfileRepository.setBiometricUnlock(PIN_PROFILE_INDEX, true)
        try {
            block()
        } finally {
            ProfileRepository.setBiometricUnlock(PIN_PROFILE_INDEX, false)
        }
    }

    private fun app(screen: String, route: AppRoute = TabsRoute, tab: String? = null) = onDevice {
        showApp(route = route, tab = tab)
        capture(screen)
    }

    /** A settings page on the windows the account and integration shots cover. */
    private fun settingsPage(
        screen: String,
        category: String,
        page: String,
        guest: Boolean = false,
        then: FoldWindow.() -> Unit = {},
    ) {
        assumeTrue("$device is not a page-shot window", device in PAGE_WINDOWS)
        val shoot = {
            onDevice {
                openSettingsPage(category, page)
                capture(screen)
                then()
            }
        }
        if (guest) asGuest(shoot) else shoot()
    }

    /** Types the fake keys into the Trakt keys card's two fields. */
    private fun FoldWindow.enterFakeTraktKeys() {
        listOf(TRAKT_CLIENT_ID to FAKE_TRAKT_CLIENT_ID, TRAKT_CLIENT_SECRET to FAKE_TRAKT_CLIENT_SECRET).forEach { (label, key) ->
            val field = hasSetTextAction() and androidx.compose.ui.test.hasText(label) // not FoldWindow.hasText
            scrollTo(field)
            compose.onNode(field).performTextInput(key)
        }
        scrollTo(SAVE_TRAKT_KEYS)
    }

    /** Opens Settings at [page]; wide windows list the pages under their [category] first. */
    private fun FoldWindow.openSettingsPage(
        category: String,
        page: String,
        traktDisconnect: suspend () -> Unit = ::disconnectTraktAndAwait,
    ) {
        showApp(tab = "Profile", traktDisconnect = traktDisconnect)
        tapSettingsPage(category, page)
    }

    /** [panel] open over S1E8 on [window], the player's by default; [texts] are checked against a bent hinge. */
    private fun playerPanel(
        screen: String,
        texts: List<String>,
        window: DeviceWindow = device.playerWindow,
        panel: @Composable () -> Unit,
    ) = onDevice(window) {
            show { AppEnvironment { SeriesPlayer(fixtures.episodes(SERIES_ID), modals = panel) } }
            advance(1_000)
            capture(screen)
            readDelayLabels()
            assertClearOfHinge(*texts.toTypedArray())
        }

    private fun player(
        screen: String,
        window: DeviceWindow,
        movie: Boolean = false,
        sleepTimer: SleepTimer? = null,
        then: FoldWindow.() -> Unit = {},
    ) = onDevice(window) {
        // A split-screen pane (no hinge of its own) has no posture to publish.
        show(posture = window.hinge?.let { device.posture.state }) {
            AppEnvironment {
                if (movie) {
                    MoviePlayer(fixtures.details(MOVIE_ID))
                } else {
                    SeriesPlayer(fixtures.episodes(SERIES_ID), sleepTimer)
                }
            }
        }
        advance(1_000)
        settleImages()
        advance(700)
        capture(screen)
        then()
    }

    /** A chip row whose end fade is showing: it can still scroll forward. */
    private val scrollingChipRow = hasTestTag(ScrollEndFadeTag) and SemanticsMatcher("can scroll forward") { node ->
        val range = node.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
        range != null && range.value() < range.maxValue()
    }

    /** The texts of chips that start before their row's fade band and end inside it, as LibraryChipRowTest checks. */
    private fun chipsAcrossFadeStart(): List<String> {
        val chips = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        return compose.onAllNodes(scrollingChipRow).fetchSemanticsNodes().flatMap { row ->
            val bandStart = row.boundsInRoot.right - ScrollEndFadeLength.value * density
            chips.filter { chip ->
                val bounds = chip.boundsInRoot
                bounds.top >= row.boundsInRoot.top && bounds.bottom <= row.boundsInRoot.bottom &&
                    bounds.left < bandStart && bounds.right > bandStart
            }.map { chip ->
                chip.config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: chip.children.flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty()
                }.joinToString()
            }
        }
    }

    private val density get() = RuntimeEnvironment.getApplication().resources.displayMetrics.density

    private fun onDevice(window: DeviceWindow = device.window, block: FoldWindow.() -> Unit) =
        FoldWindow(compose, publisher, device, window).use(block)

    companion object {
        private const val SEARCH_QUERY = "fold"
        private const val MINI_PLAYER_RESUME = "Resume"
        private const val MINI_PLAYER_MAX_PX = 361 // FoldMiniPlayerMaxWidth (dp) + rounding; the card, not its host
        private const val MEDIA_CATEGORY = "Media"
        private const val PLAYBACK_PAGE = "Playback"
        private const val PLAYER_INTERFACE_PAGE = "Player interface"
        private const val FIND_EPISODES = "Find episodes"
        private const val JUMP_TARGET = "9"
        private const val YOU_CATEGORY = "You"
        private const val ACCOUNT_PAGE = "Account"
        private const val SERVICES_CATEGORY = "Services"
        private const val TRACKING_PAGE = "Tracking"
        private const val TRAKT_UNAVAILABLE = "Not available in this build"
        private const val INTEGRATIONS_PAGE = "Integrations"
        private const val TRAKT_CLIENT_ID = "Client ID"
        private const val TRAKT_CLIENT_SECRET = "Client Secret"
        private const val SAVE_TRAKT_KEYS = "Save keys"
        private const val TRAKT_KEYS_SAVED = "Keys saved on this device"
        private const val REMOVE_TRAKT_KEYS = "Remove keys"
        private const val DISCONNECT = "Disconnect"
        private const val TRAKT_KEYS_DISCONNECTING = "Disconnecting Trakt…"
        private const val REVOKE_WAIT_MS = 10_000L
        private const val MORE_CONTROLS = "More controls"
        private const val STREAM_INFO_SOURCE = "SOURCE"
        private const val STREAM_INFO_DISPLAY = "DISPLAY"
        private const val STREAM_INFO_REFRESH_RATE = "Refresh rate"
        private const val STREAM_INFO_LATE_FRAMES = "Late frames"
        private val COMPACT_PANE_WIDTHS = listOf(280, 360, 480)
        private const val COMPACT_MENU_PANE_WIDTH = 360
        private const val STRIP_PANE_HEIGHT = 180
        /** The inner screen flat (900 dp wide for the player) and the cover (800 dp), each in a short split pane. */
        private const val WIDE_SHORT_WIDTH = 800 // with PhoneLandscape's 360 dp height
        private val STRIP_WINDOWS = setOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldCover)
        /** Windows for the single-page shots: the inner screen flat and in book posture, and the cover screen. */
        private val PAGE_WINDOWS = setOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldInnerBook, FoldDevice.FoldCover)
        private const val AUDIO_PAGE = "Audio"
        private const val NIGHT_MODE = "Night Mode"
        private const val NIGHT_MODE_STRONG = "Strong"
        private val NIGHT_START_OPTIONS = arrayOf("20:00", "20:30", "21:00", "21:30", "23:30")
        private const val NIGHT_START = "Starts at"
        private const val NIGHT_LEVEL = "Night level"
        private val NIGHT_SCHEDULE_ROWS = arrayOf("Night mode schedule", NIGHT_START, "Ends at", NIGHT_LEVEL)
        private const val HOLD_SPEED_SETTING = "Hold Speed" // the last row of the gesture group
        private const val TRANSITION_MIDPOINT_MS = 150L
        private val BENDABLE = setOf(Posture.Book, Posture.Tabletop)
        private const val SLEEP_TIMER = "Sleep timer"
        private val SLEEP_MENU_WINDOWS = setOf(FoldDevice.FoldCover, FoldDevice.FoldInnerFlat, FoldDevice.FoldInnerTabletop)
        private val SLEEP_FADE_WINDOWS = setOf(FoldDevice.FoldCover, FoldDevice.FoldInnerTabletop)
        private const val FADE_REMAINING_MS = 5_000L
        private const val SKIP_INTRO = "Skip Intro"
        private const val NEXT_EPISODE = "Next Episode"
        private const val PLAYBACK_POSITION = "Playback position"
        private const val SCRUB_START_FRACTION = 0.3f
        private const val SCRUB_FRACTION = 0.6f
        private val SCRUB_WINDOWS = setOf(
            FoldDevice.FoldInnerFlat,
            FoldDevice.FoldInnerTabletop,
            FoldDevice.FoldCover,
            FoldDevice.PixelFoldInnerTabletop,
            FoldDevice.FlipTabletop,
        )
        private val AUDIO_PANEL_TEXTS = listOf("English · E-AC3 5.1 Atmos", "Español (Latinoamérica) · AAC 2.0", "Audio Delay")
        private const val LIBRARY_EMPTY_TITLE = "Your library is empty"
        private const val LIBRARY_EMPTY_MESSAGE = "Saved titles will appear here after you tap Save on a details screen."
        /** The cover in landscape (800×360 player), a 640×360 phone (both COVER) and the inner screen (INNER). */
        private val SUBTITLE_SIZE_WINDOWS = setOf(FoldDevice.FoldCover, FoldDevice.PhoneLandscape, FoldDevice.FoldInnerFlat)
        private const val SIZE_STEPPED = 1.2f
        private const val SIZE_MAX = 2f
        private const val SIZE_MIN = 0.5f
        private const val SIZE_LARGER = "Larger subtitles"
        private const val SIZE_SMALLER = "Smaller subtitles"
        private val EXO_SIZE_WINDOWS = setOf(FoldDevice.FoldCover, FoldDevice.PhoneLandscape)
        /** Windows whose player is 360 dp tall: the 640×360 phone and the cover's 800×360 landscape player. */
        private val SHORT_PLAYER_WINDOWS = setOf(FoldDevice.PhoneLandscape, FoldDevice.FoldCover)
        private const val DELAY_LABEL = "Subtitle Delay"
        private const val NO_SOURCES_TITLE = "No content sources"
        private const val GUIDE_TITLE = "What are addons?"
        private const val GUIDE_MESSAGE = "Addons supply the catalogs and streams you see in Nuvio. You choose which ones to add."
        private const val OPEN_ADDONS = "Open Addons"
        private const val ADDON_URL_FIELD = "Addon URL"
        private val GUIDE_OPEN_WINDOWS = setOf(FoldDevice.FoldCover, FoldDevice.FoldInnerBook, FoldDevice.PhoneLandscape)
        private val SUBTITLE_PANEL_TEXTS = listOf("English", "English SDH", "Deutsch")
        private val LONG_SUBTITLE_LANGUAGES = listOf(
            "en", "de", "es", "fr", "it", "pt", "nl", "sv", "da", "fi", "pl", "cs", "ja", "ko",
        )
        private val LONG_SUBTITLE_TRACKS = LONG_SUBTITLE_LANGUAGES.mapIndexed { index, language ->
            SubtitleTrack(index = index, id = "l$index", label = "Track ${index + 1}", language = language, isSelected = index == 0)
        }
        private val LONG_SUBTITLE_TEXTS = listOf("Track 1")
        /** The inner screen in book posture and flat, where the grid's chip rows overflow. */
        private val CHIP_ROW_WINDOWS = setOf(FoldDevice.FoldInnerBook, FoldDevice.FoldInnerFlat)
        private const val ENTER_PIN = "Enter PIN"
        private val PIN_KEYS = arrayOf("1", "3", "7", "0")
        private const val OUTSIDE_PIN_DIALOG_Y = 0.97f // below the keypad on every window, in a tabletop bottom pane
        private const val START_PANE_X = 0.25f // book posture puts the dialog in the end pane
        private const val REMOVE_PIN_TITLE = "Remove PIN for Viewer 1"
        private const val PIN_USER = "pin-user"
        private const val PIN_PROFILE_INDEX = 1
        private const val USE_FINGERPRINT = "Use fingerprint"
        private const val FINGERPRINT_SWITCH = "Unlock with fingerprint"
        private const val FINGERPRINT_SWITCH_TEXT =
            "On this device, your fingerprint can open this profile instead of the PIN. The PIN still works."
        private const val REMOVE_PIN_LOCK = "Remove PIN Lock"
        private const val FINGERPRINT_PIN_CHECK = "Enter the PIN of Viewer 1 to turn on fingerprint unlock"
        private const val PIN_PROFILES_PAYLOAD =
            """{"userId":"pin-user","profiles":[{"profile_index":1,"name":"Viewer 1","pin_enabled":true}]}"""
        private const val WHO_IS_WATCHING = "Who's watching?"
        private const val MANAGE_PROFILES = "Manage Profiles"
        private const val DONE = "Done"
        private const val ADD_PROFILE = "Add Profile"
        private val PICKER_PROFILES = listOf("Alex", "Sam", "Jordan", "Kids")
        private val PROFILE_PICKER_WINDOWS = setOf(
            FoldDevice.FoldInnerBook,
            FoldDevice.FoldInnerTabletop,
            FoldDevice.FoldInnerFlat,
            FoldDevice.FoldCover,
        )

        @JvmStatic
        @Parameters(name = "{0}")
        fun devices(): List<FoldDevice> = FoldDevice.matrix
    }
}

/** The cold-start screen while the unfold intro plays; [onLoading] hears when its animation file is loading. */
@Composable
private fun LaunchIntro() = LaunchScreen(
    profile = null,
    backdropVisible = false,
    showProfiles = false,
    playIntro = true,
    onIntroFinished = {},
    onLoadingShown = {},
    modifier = Modifier.fillMaxSize(),
    profiles = {},
)

private const val SERIES_ID = "fx-s1"
private const val MOVIE_ID = "fx-m1"

/** Late in fx-s1's 12-episode season, so the book-posture episode list has to scroll to it. */
private const val PLAYING_EPISODE = 8

/** S1E8's Moments: empty but in [FoldScreenMatrixTest.player]'s tabletop `player-moments`, which saves two. */
private val MOMENTS_KEY = foldMomentsKey(SERIES_ID, 1, PLAYING_EPISODE)
private val SAVED_MOMENTS_MS = listOf(4 * 60_000L + 12_000L, 17 * 60_000L + 40_000L)
private const val OPEN_MOMENTS = "Open moments"

/** A subtitle file the user opened from the device, as the picker hands it to the player. */
private val OPENED_FILE = subtitleFromFile("file:///cache/opened-subtitles/1.srt", "Movie.srt")

private const val EPISODE_DURATION_MS = 48 * 60_000L
private const val PLAYING_POSITION_MS = 17 * 60_000L

/** Where [SeriesPlayer] is: 17 of 48 minutes into S1E8, so the side pane can show that episode's progress. */
private val PLAYING_EPISODE_PROGRESS = WatchProgressEntry(
    contentType = "series",
    parentMetaId = SERIES_ID,
    parentMetaType = "series",
    videoId = buildPlaybackVideoId(
        parentMetaId = SERIES_ID,
        seasonNumber = 1,
        episodeNumber = PLAYING_EPISODE,
        fallbackVideoId = "$SERIES_ID:1:$PLAYING_EPISODE",
    ),
    title = "The Tabletop Society",
    seasonNumber = 1,
    episodeNumber = PLAYING_EPISODE,
    lastPositionMs = PLAYING_POSITION_MS,
    durationMs = EPISODE_DURATION_MS,
    lastUpdatedEpochMs = 0L,
)

/** Episode 8 of "The Tabletop Society", with the season's episodes in the book-posture side pane. */
@Composable
internal fun SeriesPlayer(
    episodes: List<MetaVideo>,
    sleepTimer: SleepTimer? = null,
    modals: (@Composable () -> Unit)? = null,
    whiteFrame: Boolean = false,
    prompts: PlayerPrompts? = null,
) = PlayerFrame(
    title = "The Tabletop Society",
    streamTitle = "The.Tabletop.Society.S01E08.2160p.WEB-DL",
    episode = PLAYING_EPISODE,
    momentsKey = MOMENTS_KEY,
    sleepTimer = sleepTimer,
    modals = modals,
    art = episodes.first { it.episode == PLAYING_EPISODE }.thumbnail,
    whiteFrame = whiteFrame,
    prompts = prompts,
    sidePanel = {
        PlayerEpisodesPanelBody(
            episodes = episodes,
            parentMetaType = "series",
            parentMetaId = SERIES_ID,
            currentSeason = 1,
            currentEpisode = PLAYING_EPISODE,
            progressByVideoId = mapOf(PLAYING_EPISODE_PROGRESS.videoId to PLAYING_EPISODE_PROGRESS),
            watchedKeys = emptySet(),
            blurUnwatchedEpisodes = false,
            episodeStreamsState = EpisodeStreamsPanelState(),
            onSeasonSelected = {},
            onEpisodeSelected = {},
            onEpisodeStreamFilterSelected = {},
            onEpisodeStreamSelected = { _, _ -> },
            onBackToEpisodes = {},
            onReloadEpisodeStreams = {},
            onDismiss = null,
        )
    },
)

/** "Hinge of Dawn" with its details loaded, as the book-posture side pane shows it. */
@Composable
private fun MoviePlayer(meta: MetaDetails) = PlayerFrame(
    title = meta.name,
    streamTitle = "Hinge.of.Dawn.2024.2160p.WEB-DL",
    episode = null,
    art = meta.background,
    sidePanel = { PlayerMovieDetails(meta = meta, modifier = Modifier.fillMaxSize()) },
)

/**
 * The player as PlayerScreenRuntimeUi lays it out, with a placeholder frame instead of a decoder: video above the
 * hinge and fold controls below it when tabletop (moved there by [TabletopPostureSplit]), video and controls beside
 * [sidePanel] in book posture, a full-screen overlay otherwise.
 *
 * With a [sleepTimer], the top bar gets its button and the frame runs it as RenderPlayerControls does: the button
 * opens [SleepTimerSheet], and [SleepTimerHost] dims the frame in the last 10 s (it never pauses: the timer's clock is
 * the test's). [modals] open in [BookPostureSplit.ModalPane], as RenderPlayerModals does: over the window when flat,
 * over the side pane in book posture, below a tabletop hinge, on an opaque backdrop when bent. [art] stands in for the
 * video and lights the half without one, [whiteFrame] is the brightest frame there is, and [prompts] shows Skip Intro
 * and the next-episode card as PlayerPlaybackOverlays places them.
 */
@Composable
private fun PlayerFrame(
    title: String,
    streamTitle: String,
    episode: Int?,
    momentsKey: String? = null,
    sleepTimer: SleepTimer? = null,
    modals: (@Composable () -> Unit)? = null,
    art: String? = null,
    whiteFrame: Boolean = false,
    prompts: PlayerPrompts? = null,
    sidePanel: @Composable () -> Unit,
) = FoldPlayerLight(art) {
    val fold = LocalFold.current
    val split = remember { BookPostureSplit() }
    val tabletopSplit = remember { TabletopPostureSplit() }
    tabletopSplit.Follow(fold)
    val controlsFolded = tabletopSplit.controlsShown(tabletop = fold != null)
    var sleepSheetOpen by remember { mutableStateOf(false) }
    var displayedPositionMs by remember { mutableStateOf(PLAYING_POSITION_MS) } // follows a scrub, as in the app
    BoxWithConstraints(Modifier.fillMaxSize().then(split.playerModifier).background(Color.Black)) {
        Box(
            tabletopSplit.videoModifier
                .background(if (whiteFrame) SolidColor(Color.White) else Brush.linearGradient(listOf(Color(0xFF34506B), Color(0xFF11161C)))),
        ) {
            if (!whiteFrame) AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        PlayerControlsShell(
            title = title,
            streamTitle = streamTitle,
            providerName = "Fold Fixtures",
            seasonNumber = episode?.let { 1 },
            episodeNumber = episode,
            episodeTitle = episode?.let { "Chapter $it" },
            playbackSnapshot = PlayerPlaybackSnapshot(
                isLoading = false,
                isPlaying = true,
                durationMs = EPISODE_DURATION_MS,
                positionMs = PLAYING_POSITION_MS,
                bufferedPositionMs = 23 * 60_000L,
                videoWidth = 3840,
                videoHeight = 2160,
            ),
            displayedPositionMs = { displayedPositionMs },
            metrics = PlayerLayoutMetrics.fromWidth(maxWidth),
            momentsKey = momentsKey,
            resizeMode = PlayerResizeMode.Fit,
            isLocked = false,
            onLockToggle = {},
            onBack = {},
            onTogglePlayback = {},
            onSeekBack = {},
            onSeekForward = {},
            onResizeModeClick = {},
            onSpeedClick = {},
            onSubtitleClick = {},
            onAudioClick = {},
            onScrubChange = { displayedPositionMs = it },
            onScrubFinished = {},
            horizontalSafePadding = 0.dp,
            foldLayout = controlsFolded,
            modifier = if (controlsFolded) tabletopSplit.controlsModifier else Modifier.fillMaxSize(),
            sleepTimerLabel = sleepTimer?.let { sleepTimerLabel(it) },
            onSleepTimerClick = sleepTimer?.let { { sleepSheetOpen = true } },
            modalOpen = modals != null && bookPostureOrNull() == null,
        )
        if (prompts != null) {
            Box(tabletopSplit.videoModifier) { PlayerPrompts(prompts, art, foldPlayerHand(this@BoxWithConstraints.maxWidth, this@BoxWithConstraints.maxHeight), fold != null) }
        }
        if (sleepTimer != null) {
            SleepTimerHost(
                timer = sleepTimer,
                positionMs = { PLAYING_POSITION_MS },
                durationMs = { EPISODE_DURATION_MS },
                autoPlayStarting = { false },
                volume = null,
                pause = {},
            )
        }
    }
    split.SidePane { PlayerSidePane(sidePanel) }
    val panelModifier = if (fold != null) Modifier.fillMaxSize().padding(top = fold.bottom) else Modifier.fillMaxSize()
    split.ModalPane(modifier = panelModifier, open = modals != null) { modals?.invoke() }
    if (sleepTimer != null && sleepSheetOpen) {
        SleepTimerSheet(
            current = sleepTimer.choice,
            onSelect = { choice ->
                sleepTimer.select(choice)
                sleepSheetOpen = false
            },
            onDismiss = { sleepSheetOpen = false },
        )
    }
}

/** Which of the player's prompts are up. */
internal class PlayerPrompts(val skip: Boolean = false, val nextEpisode: Boolean = false)

@Composable
private fun BoxScope.PlayerPrompts(prompts: PlayerPrompts, art: String?, hand: FoldDockSide, folded: Boolean) = PlayerPlaybackOverlays(
    playerControlsLocked = false,
    useLegacyLayout = false,
    lockedOverlayVisible = false,
    playbackSnapshot = PlayerPlaybackSnapshot(isLoading = false, durationMs = EPISODE_DURATION_MS),
    displayedPositionMs = { PLAYING_POSITION_MS },
    hand = hand,
    metrics = PlayerLayoutMetrics.fromWidth(800.dp),
    horizontalSafePadding = 0.dp,
    onUnlock = {},
    showOpeningOverlay = false,
    backdropArtwork = null,
    logo = null,
    title = "",
    onBackWithProgress = {},
    openingLoadingMessage = null,
    p2pInitialLoadingProgress = null,
    showP2pRebufferStats = false,
    p2pRebufferMessage = null,
    p2pRebufferProgress = null,
    currentGestureFeedback = null,
    renderedGestureFeedback = null,
    initialLoadCompleted = true,
    pausedOverlayVisible = false,
    activeSkipInterval = SkipInterval(startTime = 0.0, endTime = 90.0, type = "intro", provider = "chapters").takeIf { prompts.skip },
    skipsToPostCredits = false,
    skipIntervalDismissed = false,
    controlsVisible = true,
    onSkipInterval = {},
    onDismissSkipInterval = {},
    sliderEdgePadding = 20.dp,
    overlayBottomPadding = if (folded) 0.dp else FoldPlayerBarHeight + 10.dp,
    isSeries = true,
    nextEpisodeInfo = NextEpisodeInfo(
        videoId = "fx-s1:1:9", season = 1, episode = 9, title = "Chapter 9", thumbnail = art, overview = null,
        released = null, hasAired = true, isWatched = false, unairedMessage = null,
    ),
    showNextEpisodeCard = prompts.nextEpisode,
    nextEpisodeAutoPlaySearching = false,
    nextEpisodeAutoPlaySourceName = "Fold Fixtures".takeIf { prompts.nextEpisode },
    nextEpisodeAutoPlayCountdown = if (prompts.nextEpisode) 9 else null,
    blurUnwatchedEpisodes = false,
    onPlayNextEpisode = {},
    onDismissNextEpisode = {},
    stillWatchingCountdown = null,
    onContinueStillWatching = {},
    onExitStillWatching = {},
    errorMessage = null,
    onDismissError = {},
)

/** Stream info for S1E8 as libmpv reports a typical 4K WEB-DL: HEVC at 23.976 fps, E-AC3 5.1, English subtitles. */
@Composable
private fun FixtureStreamInfo() = StreamInfoOverlay(
    visible = true,
    addonName = "Fold Fixtures",
    addonLogo = null,
    streamName = "The.Tabletop.Society.S01E08.2160p.WEB-DL",
    streamDescription = "4K · HDR10 · 6.1 GB",
    playbackEngine = AndroidPlaybackEngine.Libmpv,
    serverPlayback = null,
    mediaInfo = PlayerMediaInfo(
        videoCodec = "HEVC", videoWidth = 3840, videoHeight = 2160, videoFrameRate = 23.976f, videoBitrate = 15_400_000,
        audioCodec = "E-AC3", audioChannels = 6, audioSampleRate = 48_000,
    ),
    audioTrack = AudioTrack(index = 0, id = "a0", label = "English · E-AC3 5.1", language = "en", isSelected = true),
    subtitleTrack = SubtitleTrack(index = 0, id = "s0", label = "English", language = "en", isSelected = true),
    addonSubtitle = null,
    onDismiss = {},
)

/** The audio panel with the tracks of a typical WEB-DL release and its adjustments shown. */
@Composable
private fun FixtureAudioPanel() = AudioTrackModal(
    visible = true,
    audioTracks = listOf(
        AudioTrack(index = 0, id = "a0", label = "English · E-AC3 5.1 Atmos", language = "en", isSelected = true),
        AudioTrack(index = 1, id = "a1", label = "English · AAC 2.0", language = "en"),
        AudioTrack(index = 2, id = "a2", label = "Deutsch · E-AC3 5.1", language = "de"),
        AudioTrack(index = 3, id = "a3", label = "Español (Latinoamérica) · AAC 2.0", language = "es"),
    ),
    selectedIndex = 0,
    onTrackSelected = {},
    onDismiss = {},
    showAudioDelay = true,
    showAudioAmplification = true,
    showNightMode = true,
)

/** Three built-in tracks, English selected, as PlayerModalFoldTest opens the panel. */
private val FIXTURE_SUBTITLE_TRACKS = listOf(
    SubtitleTrack(index = 0, id = "s0", label = "English", language = "en", isSelected = true),
    SubtitleTrack(index = 1, id = "s1", label = "English SDH", language = "en"),
    SubtitleTrack(index = 2, id = "s2", label = "Deutsch", language = "de"),
)

/** The subtitle panel over [tracks], the first selected, or [openedFile] when one is given. */
@Composable
private fun FixtureSubtitlePanel(
    tracks: List<SubtitleTrack> = FIXTURE_SUBTITLE_TRACKS,
    openedFile: AddonSubtitle? = null,
) = SubtitleModal(
    visible = true,
    subtitleTracks = tracks,
    selectedSubtitleIndex = if (openedFile == null) 0 else -1,
    addonSubtitles = listOfNotNull(openedFile),
    selectedAddonSubtitleId = openedFile?.selectionKey,
    isLoadingAddonSubtitles = false,
    preferredSubtitleLanguage = "en",
    secondaryPreferredSubtitleLanguage = null,
    subtitleStyle = SubtitleStyleState.DEFAULT,
    subtitleDelayMs = 0,
    selectedAddonSubtitle = openedFile,
    subtitleAutoSyncState = SubtitleAutoSyncUiState(),
    onBuiltInTrackSelected = {},
    onAddonSubtitleSelected = {},
    onAddonSubtitleLongPress = {},
    onStyleChanged = {},
    onSubtitleDelayChanged = {},
    onSubtitleDelayReset = {},
    onAutoSyncCapture = {},
    onAutoSyncCueSelected = {},
    onAutoSyncReload = {},
    onDismiss = {},
    onOpenFile = {}, // Android always offers Open file (N3)
)

/** Seek previews without a decoder: a 160 × 90 dp landscape whose sun moves left to right through the episode. */
private val FixtureSeekFrames = SeekPreviewFrames { positionMs -> fixtureFrame(positionMs) }

private fun fixtureFrame(positionMs: Long): ImageBitmap {
    val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
    val width = (160 * density).toInt()
    val height = (90 * density).toInt()
    val progress = positionMs.toFloat() / EPISODE_DURATION_MS
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).apply {
        val sky = LinearGradient(0f, 0f, 0f, height.toFloat(), 0xFF5C7FA3.toInt(), 0xFF1B2430.toInt(), Shader.TileMode.CLAMP)
        drawRect(0f, 0f, width.toFloat(), height.toFloat(), Paint().apply { shader = sky })
        drawCircle(width * progress, height * 0.4f, height * 0.18f, Paint().apply { color = 0xFFFFC857.toInt() })
        drawRect(0f, height * 0.75f, width.toFloat(), height.toFloat(), Paint().apply { color = 0xFF2E3A2F.toInt() })
    }
    return bitmap.asImageBitmap()
}

/** A typical PiP window: 16:9, about a third of the cover screen's width. */
private val PIP_FRAME_WIDTH = 240.dp
private val PIP_FRAME_HEIGHT = 135.dp

/** The full-size player heights the PiP frames stand for: the cover's landscape player, the inner screen's. */
private val PIP_FULL_HEIGHTS = listOf(360.dp, 840.dp)

private val PIP_CUE = StyledSubtitleCues(listOf(StyledSubtitleBlock(AnnotatedString("Fold it away, the night is young."))))

private const val SIZE_CUE_TEXT = "Fold it away, the night is young."
private val SIZE_CUE = StyledSubtitleCues(listOf(StyledSubtitleBlock(AnnotatedString(SIZE_CUE_TEXT))))

/** A player-sized frame with [SIZE_CUE] drawn by the engines' [FoldStyledSubtitleOverlay], the size control on top. */
@Composable
private fun SubtitleSizeFrame() {
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF34506B), Color(0xFF11161C))))) {
        FoldStyledSubtitleOverlay(SIZE_CUE, SubtitleStyleState.DEFAULT)
        Column(Modifier.padding(16.dp).background(Color.Black.copy(alpha = 0.6f)).padding(12.dp)) {
            SubtitleSizeControl()
        }
    }
}

/** [PIP_CUE] in PiP-sized frames, at scale 1 and then at [subtitleWindowScale] for each of [PIP_FULL_HEIGHTS]. */
@Composable
private fun PipSubtitleFrames() {
    val scales = listOf(1f) + PIP_FULL_HEIGHTS.map { subtitleWindowScale(PIP_FRAME_HEIGHT.value, it.value) }
    Row(
        Modifier.fillMaxSize().background(Color.Black).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        scales.forEach { scale ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.size(PIP_FRAME_WIDTH, PIP_FRAME_HEIGHT)
                        .background(Brush.linearGradient(listOf(Color(0xFF34506B), Color(0xFF11161C)))),
                ) {
                    StyledSubtitleOverlay(PIP_CUE, SubtitleStyleState.DEFAULT, scale = scale)
                }
                Text("scale ${"%.2f".format(scale)}", color = Color.White)
            }
        }
    }
}

/** The mini player's item after backing out of S1E8 at 17 of 48 min (fake source; nothing is played), for [profileId]. */
internal fun fixtureMiniPlayerItem(profileId: Int = ProfileRepository.activeProfileId) = MiniPlayerItem(
    launch = PlayerLaunch(
        profileId = profileId,
        title = "The Tabletop Society",
        sourceUrl = "http://127.0.0.1/fixture.mkv",
        poster = fixtures.details(SERIES_ID).poster,
        seasonNumber = 1,
        episodeNumber = PLAYING_EPISODE,
        streamTitle = "The.Tabletop.Society.S01E08.2160p.WEB-DL",
        providerName = "Fixture",
        videoId = "$SERIES_ID:1:$PLAYING_EPISODE",
        parentMetaId = SERIES_ID,
        parentMetaType = "series",
    ),
    positionMs = PLAYING_POSITION_MS,
    durationMs = EPISODE_DURATION_MS,
)

/**
 * A device that can prompt, whose key for every profile is valid. It answers nothing: the system prompt is not drawn
 * by the app, only the app's own "Use fingerprint" and switch are.
 */
private object FixtureBiometricPrompt : ProfileBiometricPrompt {
    override fun authenticate(profileIndex: Int, profileName: String, onResult: (ProfileBiometricResult) -> Unit) = Unit
    override fun isKeyValid(profileIndex: Int) = true
    override fun createKey(profileIndex: Int) = true
    override fun deleteKey(profileIndex: Int) = Unit
}
