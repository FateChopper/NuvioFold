package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText as showsText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.FoldOptions
import com.nuvio.app.features.livetv.LiveTvFiles
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerScreenRuntime
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.foldable.FoldProfileStorage
import com.nuvio.app.navigation.DetailRoute
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.IdentityHashMap
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The ways into the player, into Home and onto the other screen, as `arrive-<way>-<ms>_<device>.png`. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArrivalFilmstripTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun engine() {
        PlayerSettingsRepository.ensureLoaded()
        PlayerSettingsRepository.setAndroidPlaybackEngine(AndroidPlaybackEngine.ExoPlayer) // libmpv is not here
        PlayerSettingsRepository.setAutoSwitchPlaybackEngineOnError(false)
    }

    @Before
    fun motion() = FoldOptions.attach(read = { key, initial -> if (key == "dockChosen" || key == "stillHome") true else initial }, write = { _, _ -> })

    @Test
    fun titleToPlayerAndBack() = onDevice {
        showApp(route = DetailRoute(type = "series", id = "fx-s1"), posture = flat)
        capture("arrive-title-0")
        compose.onAllNodes(showsText("Play", substring = true) and hasClickAction())[0].performClick()
        film("arrive-title-1-streams")
        compose.onAllNodes(showsText("Fixture", substring = true) and hasClickAction()).onLast().performClick()
        film("arrive-title-2-player")
        showFirstFrame()
        film("arrive-title-3-video", listOf(64, 96, 96, 400))
        startBack()
        film("arrive-title-4-back")
    }

    @Test
    fun liveTvToPlayerAndBack() = MockWebServer().use { server ->
        val context = RuntimeEnvironment.getApplication()
        FoldProfileStorage.initialize(context)
        LiveTvFiles.wipe(context)
        LiveTvRepository.forgetProfile(ProfileRepository.activeProfileId)
        LiveTvRepository.clearLocalState()
        LiveTvRepository.activate(ProfileRepository.activeProfileId)
        val logo = fixtures.details("fx-m2").poster
        server.enqueue(
            MockResponse().setBody(
                listOf("Harbour News", "Northlight One", "Kite Kids").joinToString("\n", "#EXTM3U\n") {
                    "#EXTINF:-1 tvg-logo=\"$logo\" group-title=\"All\",$it\n${server.url("/live/$it.ts")}"
                },
            ),
        )
        runBlocking { check(LiveTvRepository.add(server.url("/list.m3u").toString(), "Home channels", "") == null) }
        try {
            onDevice {
                showApp(tab = "Live TV", posture = flat)
                capture("arrive-live-0")
                compose.onAllNodes(showsText("Northlight One"))[0].performClick()
                film("arrive-live-1-player")
                showFirstFrame()
                film("arrive-live-2-video", listOf(64, 96, 96, 400))
                startBack()
                film("arrive-live-3-back")
            }
        } finally {
            LiveTvRepository.forgetProfile(ProfileRepository.activeProfileId)
            LiveTvRepository.clearLocalState()
        }
    }

    @Test
    fun profileToHome() = asGuest {
        runBlocking {
            listOf("Alex" to "#1E88E5", "Sam" to "#E53935", "Jordan" to "#43A047").forEach { (name, color) ->
                ProfileRepository.createProfile(name = name, avatarColorHex = color)
            }
        }
        initializeAppPlatforms()
        installFixtureAddon()
        pickTheme()
        onDevice {
            show(posture = flat) { App() }
            advanceUntil { hasText("Who's watching?") }
            advance(1_500)
            capture("arrive-profile-0")
            compose.onAllNodes(showsText("Alex"))[0].performClick()
            film("arrive-profile-1-chosen", listOf(48, 48, 64, 96, 160, 200))
            var time = 0
            while (hasText("Who's watching?") && time < 300) {
                advance(32)
                time++
            }
            film("arrive-profile-2-home", listOf(32, 32, 32, 48, 64, 96, 400))
        }
    }

    @Test
    fun unfoldHome() = unfold("home") { showApp(posture = flat) }

    @Test
    fun unfoldTitle() = unfold("page") { showApp(route = DetailRoute(type = "series", id = "fx-s1"), posture = flat) }

    private fun unfold(page: String, show: FoldWindow.() -> Unit) {
        org.junit.Assume.assumeTrue(device == FoldDevice.FoldInnerFlat)
        onDevice {
            show()
            toCover()
            advance(2_000)
            capture("arrive-unfold-$page-0")
            toInner()
            film("arrive-unfold-$page-1", listOf(16, 48, 64, 80, 96, 128, 600))
            toCover()
            film("arrive-unfold-$page-2-shut", listOf(16, 48, 64, 80, 96, 400))
        }
    }

    private val flat get() = State.FLAT.takeIf { device.hinge != null }

    private fun FoldWindow.film(name: String, steps: List<Long> = Steps) {
        var time = 0L
        steps.forEach { step ->
            advance(step)
            time += step
            capture("$name-${time.toString().padStart(4, '0')}")
        }
    }

    /** What an engine reports as it shows its first frame: none runs here, so the video itself is black. */
    private fun showFirstFrame() = compose.runOnUiThread {
        val runtime = playerRuntime()
        assertFalse(runtime.initialLoadCompleted)
        runtime.playbackSnapshot = PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, videoWidth = 1920, videoHeight = 1080)
        runtime.initialLoadCompleted = true
        assertTrue(runtime.initialLoadCompleted)
    }

    /** The open player's state, which its buttons refer to. */
    private fun playerRuntime(): PlayerScreenRuntime {
        val seen = IdentityHashMap<Any, Unit>()
        val queue = ArrayDeque<Any>()
        fun nodes(node: SemanticsNode) {
            node.config.getOrNull(SemanticsActions.OnClick)?.action?.let(queue::add)
            node.children.forEach(::nodes)
        }
        compose.onAllNodes(isRoot()).fetchSemanticsNodes().forEach(::nodes)
        while (queue.isNotEmpty() && seen.size < 200_000) {
            val next = queue.removeFirst()
            if (next is PlayerScreenRuntime) return next
            if (seen.put(next, Unit) != null) continue
            generateSequence<Class<*>>(next.javaClass) { it.superclass }.flatMap { it.declaredFields.toList() }
                .filter { !it.type.isPrimitive && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
                .forEach { field -> runCatching { field.isAccessible = true; field.get(next) }.getOrNull()?.let(queue::add) }
        }
        error("no player is open")
    }

    private fun onDevice(block: FoldWindow.() -> Unit) = FoldWindow(compose, publisher, device).use {
        it.warmUpGraphics()
        it.block()
    }

    companion object {
        private val Steps = listOf<Long>(32, 32, 32, 48, 64, 96, 160, 800)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun devices() = listOf(FoldDevice.FoldInnerFlat, FoldDevice.FoldCover)
    }
}
