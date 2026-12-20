package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.AppEnvironment
import com.nuvio.app.LaunchScreen
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.library.LibraryLayoutMode
import com.nuvio.app.features.player.BookPostureSplit
import com.nuvio.app.features.player.EpisodeStreamsPanelState
import com.nuvio.app.features.player.PlayerEpisodesPanelBody
import com.nuvio.app.features.player.PlayerMovieDetails
import com.nuvio.app.features.player.PlayerControlsShell
import com.nuvio.app.features.player.PlayerLayoutMetrics
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerResizeMode
import com.nuvio.app.features.player.TabletopPostureSplit
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.buildPlaybackVideoId
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.DetailRoute
import com.nuvio.app.navigation.TabsRoute
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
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

    @Test
    fun details() = app(screen = "details", route = DetailRoute(type = "series", id = SERIES_ID))

    /** fx-s1's episode navigator after "Jump to episode" → 9 → Go. */
    @Test
    fun detailsEpisodeNavigator() {
        assumeTrue("$device is not a page-shot window", device in PAGE_WINDOWS)
        onDevice {
            showApp(route = DetailRoute(type = "series", id = SERIES_ID))
            scrollTo(hasContentDescription(JUMP_TO_EPISODE))
            tap(JUMP_TO_EPISODE)
            advance(500)
            compose.onNode(hasSetTextAction()).performTextInput(JUMP_TARGET)
            tap(GO_TO_EPISODE)
            advance(1_000)
            capture("details-episode-navigator")
        }
    }

    @Test
    fun search() = app(screen = "search", tab = "Search")

    /** Saved titles in the default layout: a row per list. */
    @Test
    fun library() = withSavedLibrary(LibraryLayoutMode.HORIZONTAL) { app(screen = "library", tab = "Library") }

    /** Saved titles in the grid layout, which FoldGrid splits at the hinge. */
    @Test
    fun libraryGrid() = withSavedLibrary(LibraryLayoutMode.VERTICAL) { app(screen = "library-grid", tab = "Library") }

    @Test
    fun settings() = app(screen = "settings", tab = "Profile")

    /** Settings → Playback → Player interface, scrolled to the per-gesture switches under "Touch gestures". */
    @Test
    fun settingsPlayback() = onDevice {
        openSettingsPage(MEDIA_CATEGORY, PLAYBACK_PAGE)
        tapText(PLAYER_INTERFACE_PAGE)
        scrollTo(HOLD_SPEED_SETTING)
        capture("settings-playback")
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

    /** A series episode; in book posture the episode list fills the side pane. */
    @Test
    fun player() = player(screen = "player", window = device.playerWindow)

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

    /** Opens Settings at [page]; wide windows list the pages under their [category] first. */
    private fun FoldWindow.openSettingsPage(category: String, page: String) {
        showApp(tab = "Profile")
        if (!hasText(page)) tapText(category)
        tapText(page)
    }

    private fun player(screen: String, window: DeviceWindow, movie: Boolean = false) = onDevice(window) {
        show { AppEnvironment { if (movie) MoviePlayer(fixtures.details(MOVIE_ID)) else SeriesPlayer(fixtures.episodes(SERIES_ID)) } }
        advance(1_000)
        capture(screen)
    }

    private fun onDevice(window: DeviceWindow = device.window, block: FoldWindow.() -> Unit) =
        FoldWindow(compose, publisher, device, window).use(block)

    companion object {
        private const val SEARCH_QUERY = "fold"
        private const val MEDIA_CATEGORY = "Media"
        private const val PLAYBACK_PAGE = "Playback"
        private const val PLAYER_INTERFACE_PAGE = "Player interface"
        private const val JUMP_TO_EPISODE = "Jump to episode"
        private const val GO_TO_EPISODE = "Go to episode"
        private const val JUMP_TARGET = "9"
        private const val YOU_CATEGORY = "You"
        private const val ACCOUNT_PAGE = "Account"
        private const val SERVICES_CATEGORY = "Services"
        private const val TRACKING_PAGE = "Tracking"
        private const val TRAKT_UNAVAILABLE = "Not available in this build"
        private const val INTEGRATIONS_PAGE = "Integrations"
        /** Windows for the single-page shots: the inner screen flat and in book posture, and the cover screen. */
        private val PAGE_WINDOWS = setOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldInnerBook, FoldDevice.FoldCover)
        private const val HOLD_SPEED_SETTING = "Hold Speed" // the last row of the gesture group
        private const val TRANSITION_MIDPOINT_MS = 150L
        private val BENDABLE = setOf(Posture.Book, Posture.Tabletop)

        @JvmStatic
        @Parameters(name = "{0}")
        fun devices(): List<FoldDevice> = FoldDevice.entries
    }
}

/** The cold-start screen while the unfold intro plays. */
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
    lastPositionMs = 17 * 60_000L,
    durationMs = 48 * 60_000L,
    lastUpdatedEpochMs = 0L,
)

/** Episode 8 of "The Tabletop Society", with the season's episodes in the book-posture side pane. */
@Composable
private fun SeriesPlayer(episodes: List<MetaVideo>) = PlayerFrame(
    title = "The Tabletop Society",
    streamTitle = "The.Tabletop.Society.S01E08.2160p.WEB-DL",
    episode = PLAYING_EPISODE,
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
            modifier = Modifier.background(MaterialTheme.nuvio.colors.surfaceElevated),
        )
    },
)

/** "Hinge of Dawn" with its details loaded, as the book-posture side pane shows it. */
@Composable
private fun MoviePlayer(meta: MetaDetails) = PlayerFrame(
    title = meta.name,
    streamTitle = "Hinge.of.Dawn.2024.2160p.WEB-DL",
    episode = null,
    sidePanel = {
        PlayerMovieDetails(
            meta = meta,
            modifier = Modifier.fillMaxSize().background(MaterialTheme.nuvio.colors.surfaceElevated),
        )
    },
)

/**
 * The player as PlayerScreenRuntimeUi lays it out, with a placeholder frame instead of a decoder: video above the
 * hinge and fold controls below it when tabletop (moved there by [TabletopPostureSplit]), video and controls beside
 * [sidePanel] in book posture, a full-screen overlay otherwise.
 */
@Composable
private fun PlayerFrame(title: String, streamTitle: String, episode: Int?, sidePanel: @Composable () -> Unit) {
    val fold = LocalFold.current
    val split = remember { BookPostureSplit() }
    val tabletopSplit = remember { TabletopPostureSplit() }
    tabletopSplit.Follow(fold)
    val controlsFolded = tabletopSplit.controlsShown(tabletop = fold != null)
    BoxWithConstraints(Modifier.fillMaxSize().then(split.playerModifier).background(Color.Black)) {
        Box(
            tabletopSplit.videoModifier
                .background(Brush.linearGradient(listOf(Color(0xFF34506B), Color(0xFF11161C)))),
        )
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
                durationMs = 48 * 60_000L,
                positionMs = 17 * 60_000L,
                bufferedPositionMs = 23 * 60_000L,
                videoWidth = 3840,
                videoHeight = 2160,
            ),
            displayedPositionMs = 17 * 60_000L,
            metrics = PlayerLayoutMetrics.fromWidth(maxWidth),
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
            onScrubChange = {},
            onScrubFinished = {},
            horizontalSafePadding = 0.dp,
            foldLayout = controlsFolded,
            modifier = if (controlsFolded) tabletopSplit.controlsModifier else Modifier.fillMaxSize(),
        )
    }
    split.SidePane(sidePanel)
}
