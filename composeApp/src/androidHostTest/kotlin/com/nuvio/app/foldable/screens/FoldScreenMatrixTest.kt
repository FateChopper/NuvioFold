package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.AppEnvironment
import com.nuvio.app.LaunchScreen
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.player.PlayerControlsShell
import com.nuvio.app.features.player.PlayerLayoutMetrics
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerResizeMode
import com.nuvio.app.features.settings.NavBarStyle
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.DetailRoute
import com.nuvio.app.navigation.TabsRoute
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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
    fun details() = app(screen = "details", route = DetailRoute(type = "series", id = "fx-s1"))

    @Test
    fun search() = app(screen = "search", tab = "Search")

    @Test
    fun library() = app(screen = "library", tab = "Library")

    @Test
    fun settings() = app(screen = "settings", tab = "Profile")

    /** The classic (opaque) navigation style on windows that show the rail. */
    @Test
    fun homeClassicNav() = classicNav(screen = "home-classic")

    @Test
    fun settingsClassicNav() = classicNav(screen = "settings-classic", tab = "Profile")

    @Test
    fun player() = player(screen = "player", window = device.playerWindow)

    /** Split-screen leaves a portrait window portrait (no landscape lock), so narrow controls still need checking. */
    @Test
    fun playerSplitScreen() {
        assumeTrue("the player is not rotated on $device", device.playerWindow != device.window)
        player(screen = "player-split", window = device.window)
    }

    /**
     * Starts the app shell on Home (or [route]) the way a cold start does, then taps the nav-bar [tab], if any.
     * Repositories outlive a test, so the default [navBarStyle] is put back afterwards.
     */
    private fun app(
        screen: String,
        route: AppRoute = TabsRoute,
        tab: String? = null,
        navBarStyle: NavBarStyle = NavBarStyle.ADAPTIVE,
    ) = onDevice {
        initializeAppPlatforms()
        installFixtureAddon()
        ThemeSettingsRepository.setNavBarStyle(navBarStyle)
        try {
            show { App(initialRoute = route, bypassAppGate = true) }
            advance(APP_SETTLE_MS)
            tab?.let {
                tap(it)
                advance(TAB_SETTLE_MS)
            }
            capture(screen)
        } finally {
            ThemeSettingsRepository.setNavBarStyle(NavBarStyle.ADAPTIVE)
        }
    }

    /**
     * Narrow windows are skipped: the classic bottom bar aborts the test JVM under Robolectric native graphics
     * (JniConstants "Class not found: java/nio/...Buffer"), and it is upstream code that the rail does not change.
     */
    private fun classicNav(screen: String, tab: String? = null) {
        assumeTrue("$device shows the bottom bar, not the rail", device.widthDp >= RAIL_MIN_WIDTH_DP)
        app(screen = screen, tab = tab, navBarStyle = NavBarStyle.CLASSIC)
    }

    private fun player(screen: String, window: DeviceWindow) = onDevice(window) {
        show { AppEnvironment { PlayerFrame() } }
        advance(1_000)
        capture(screen)
    }

    private fun onDevice(window: DeviceWindow = device.window, block: FoldWindow.() -> Unit) =
        FoldWindow(compose, publisher, device, window).use(block)

    companion object {
        private const val APP_SETTLE_MS = 4_000L
        private const val TAB_SETTLE_MS = 2_000L
        private const val RAIL_MIN_WIDTH_DP = 600

        @JvmStatic
        @Parameters(name = "{0}")
        fun devices(): List<FoldDevice> = FoldDevice.entries

        /** One server per test JVM: repositories are process-wide singletons and cache what they loaded. */
        private val fixtures by lazy { FixtureAddon() }

        /** The platform hooks from MainActivity.onCreate that the app shell needs before its first frame. */
        private fun initializeAppPlatforms() {
            val context = RuntimeEnvironment.getApplication()
            AndroidAppUpdaterPlatform.initialize(context)
        }

        private fun installFixtureAddon() {
            if (AddonRepository.uiState.value.addons.none { it.manifestUrl == fixtures.manifestUrl }) {
                runBlocking { AddonRepository.addAddon(fixtures.manifestUrl) }
            }
        }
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

/**
 * The player's video/controls split as PlayerScreenRuntimeUi lays it out, with a placeholder frame instead of a
 * decoder: video above the hinge and fold controls below it when tabletop, full-screen overlay otherwise.
 */
@Composable
private fun PlayerFrame() {
    val fold = LocalFold.current
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        Box(
            (if (fold != null) Modifier.fillMaxWidth().height(fold.top) else Modifier.fillMaxSize())
                .background(Brush.linearGradient(listOf(Color(0xFF34506B), Color(0xFF11161C)))),
        )
        PlayerControlsShell(
            title = "The Tabletop Society",
            streamTitle = "The.Tabletop.Society.S01E03.2160p.WEB-DL",
            providerName = "Fold Fixtures",
            seasonNumber = 1,
            episodeNumber = 3,
            episodeTitle = "Chapter 3",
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
            foldLayout = fold != null,
            modifier = if (fold != null) Modifier.fillMaxSize().padding(top = fold.bottom) else Modifier.fillMaxSize(),
        )
    }
}
