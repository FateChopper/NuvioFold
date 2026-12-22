package com.nuvio.app.foldable.screens

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
import com.nuvio.app.features.player.AudioTrack
import com.nuvio.app.features.player.AudioTrackModal
import com.nuvio.app.features.player.BookPostureSplit
import com.nuvio.app.features.player.EpisodeStreamsPanelState
import com.nuvio.app.features.player.PlayerEpisodesPanelBody
import com.nuvio.app.features.player.PlayerMovieDetails
import com.nuvio.app.features.player.PlayerControlsShell
import com.nuvio.app.features.player.PlayerLayoutMetrics
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerResizeMode
import com.nuvio.app.features.player.SleepTimer
import com.nuvio.app.features.player.SleepTimerChoice
import com.nuvio.app.features.player.SleepTimerHost
import com.nuvio.app.features.player.SleepTimerSheet
import com.nuvio.app.features.player.TabletopPostureSplit
import com.nuvio.app.features.player.sleepTimerLabel
import com.nuvio.app.features.profiles.PROFILE_COLORS
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.ProfileSelectionScreen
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
     * The player's audio panel over S1E8 (r008 T4: an in-app sheet in book posture). It opens over the whole window,
     * side pane included, below the hinge in tabletop, as RenderPlayerModals places it.
     */
    @Test
    fun playerAudio() {
        assumeTrue("$device is not in book or tabletop posture", device.posture in BENDABLE)
        onDevice(device.playerWindow) {
            show { AppEnvironment { SeriesPlayer(fixtures.episodes(SERIES_ID), modals = { FixtureAudioPanel() }) } }
            advance(1_000)
            capture("player-audio")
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

    private fun player(
        screen: String,
        window: DeviceWindow,
        movie: Boolean = false,
        sleepTimer: SleepTimer? = null,
    ) = onDevice(window) {
        show {
            AppEnvironment {
                if (movie) {
                    MoviePlayer(fixtures.details(MOVIE_ID))
                } else {
                    SeriesPlayer(fixtures.episodes(SERIES_ID), sleepTimer)
                }
            }
        }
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
        private const val SLEEP_TIMER = "Sleep timer"
        private val SLEEP_MENU_WINDOWS = setOf(FoldDevice.FoldCover, FoldDevice.FoldInnerFlat, FoldDevice.FoldInnerTabletop)
        private val SLEEP_FADE_WINDOWS = setOf(FoldDevice.FoldCover, FoldDevice.FoldInnerTabletop)
        private const val FADE_REMAINING_MS = 5_000L
        private const val PLAYBACK_POSITION = "Playback position"
        private const val SCRUB_START_FRACTION = 0.3f
        private const val SCRUB_FRACTION = 0.6f
        private val SCRUB_WINDOWS = setOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldInnerTabletop, FoldDevice.FoldCover)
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
private fun SeriesPlayer(
    episodes: List<MetaVideo>,
    sleepTimer: SleepTimer? = null,
    modals: @Composable () -> Unit = {},
) = PlayerFrame(
    title = "The Tabletop Society",
    streamTitle = "The.Tabletop.Society.S01E08.2160p.WEB-DL",
    episode = PLAYING_EPISODE,
    sleepTimer = sleepTimer,
    modals = modals,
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
 *
 * With a [sleepTimer], the top bar gets its button and the frame runs it as RenderPlayerControls does: the button
 * opens [SleepTimerSheet], and [SleepTimerHost] dims the frame in the last 10 s (it never pauses: the timer's clock is
 * the test's). [modals] open where RenderPlayerModals puts them: over the window, below a tabletop hinge.
 */
@Composable
private fun PlayerFrame(
    title: String,
    streamTitle: String,
    episode: Int?,
    sleepTimer: SleepTimer? = null,
    modals: @Composable () -> Unit = {},
    sidePanel: @Composable () -> Unit,
) {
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
                durationMs = EPISODE_DURATION_MS,
                positionMs = PLAYING_POSITION_MS,
                bufferedPositionMs = 23 * 60_000L,
                videoWidth = 3840,
                videoHeight = 2160,
            ),
            displayedPositionMs = displayedPositionMs,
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
            onScrubChange = { displayedPositionMs = it },
            onScrubFinished = {},
            horizontalSafePadding = 0.dp,
            foldLayout = controlsFolded,
            modifier = if (controlsFolded) tabletopSplit.controlsModifier else Modifier.fillMaxSize(),
            sleepTimerLabel = sleepTimer?.let { sleepTimerLabel(it) },
            onSleepTimerClick = sleepTimer?.let { { sleepSheetOpen = true } },
        )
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
    split.SidePane(sidePanel)
    Box(if (fold != null) Modifier.fillMaxSize().padding(top = fold.bottom) else Modifier.fillMaxSize()) { modals() }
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
