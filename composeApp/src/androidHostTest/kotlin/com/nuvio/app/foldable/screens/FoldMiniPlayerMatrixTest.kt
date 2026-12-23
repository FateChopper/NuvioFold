package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.features.library.LibraryLayoutMode
import com.nuvio.app.features.profiles.PROFILE_COLORS
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.foldable.FoldMiniPlayerTag
import com.nuvio.app.foldable.MiniPlayerSession
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The mini player card (r013 U3, r014 U1) on the tab pages, on every window of the matrix:
 * - `<page>-end-mini-player`: Home, Search, Library and Settings scrolled to the end with the card showing. Logs an
 *   `end-clear:` line per list beside the card: its last on-screen text's bottom, the card's top, and every on-screen
 *   text of the list the card overlaps (`clear=false`). Layout is judged from the PNGs and these lines; only a crash
 *   fails the test.
 * - `home-mini-player-profile-switch`: the card for one profile, then a switch to another profile. Fails if the card
 *   is still there (r014 E2/U1); a re-select of the same profile must keep it.
 * - `home-mini-player-account-switch`: the same for a switch to another account (r015 U1/E1).
 * - `settings-mini-player-transition-*`: the card docked in Settings' end pane across page transitions (r016 review 3).
 * - `settings-sidebar-end-mini-player*`: the sidebar scrolled to System above the card's inset (r016 U3).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldMiniPlayerMatrixTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun homeEnd() = pageEnd("home-end-mini-player", tab = null)

    @Test
    fun searchEnd() = pageEnd("search-end-mini-player", tab = "Search")

    @Test
    fun libraryEnd() = withSavedLibrary(LibraryLayoutMode.HORIZONTAL) { pageEnd("library-end-mini-player", tab = "Library") }

    /** Settings' root list; on rail windows the tablet layout (two panes; its end pane pads by the content inset). */
    @Test
    fun settingsEnd() = pageEnd("settings-end-mini-player", tab = "Profile")

    /**
     * On 640×360 Settings the card docks in the end pane. A tap on another sidebar category, then on a page, swaps that
     * pane with an animation; the outgoing pane may place last and leave (r016 review minor 3). Logs `transition:` with
     * the card's left edge every [TRANSITION_STEP_MS], shoots mid-way and settled, and fails if the settled card is not
     * docked where it was before the tap.
     */
    @Test
    fun settingsPageTransition() {
        assumeTrue("$device is not the 640×360 window", device == FoldDevice.PhoneLandscape)
        withCard {
            FoldWindow(compose, publisher, device).use { window ->
                window.showApp(tab = "Profile")
                val docked = checkNotNull(cardBounds()) { "no card on Settings, $device" }.left
                listOf("category" to MEDIA_CATEGORY, "page" to PLAYBACK_PAGE).forEach { (step, label) ->
                    window.scrollTo(label)
                    leftmost(label).performClick()
                    val lefts = (1..TRANSITION_STEPS).map { frame ->
                        window.advance(TRANSITION_STEP_MS)
                        if (frame == TRANSITION_MID_STEP) window.capture("settings-mini-player-transition-$step-mid")
                        cardBounds()?.left
                    }
                    window.advance(SETTLE_MS)
                    window.capture("settings-mini-player-transition-$step")
                    val settled = cardBounds()?.left
                    println("transition: $device $step '$label' docked=$docked frames=$lefts settled=$settled")
                    check(settled != null && kotlin.math.abs(settled - docked) <= 1f) {
                        "after the $step transition the card starts at $settled px, docked at $docked px, on $device"
                    }
                }
            }
        }
    }

    /**
     * Settings' sidebar on 360 dp tall windows with the card docked: scrolled to its end, "System" must end above the
     * card's top (the card adds its height to the safe bottom inset). 640×360 and the cover's 800×360.
     */
    @Test
    fun settingsSidebarEnd() {
        assumeTrue("$device is not the 640×360 window", device == FoldDevice.PhoneLandscape)
        withCard {
            listOf(device.window to "settings-sidebar-end-mini-player-matrix", DeviceWindow(800, 360, null) to "settings-sidebar-end-mini-player-800x360")
                .forEach { (size, screen) ->
                    FoldWindow(compose, publisher, device, size).use { window ->
                        window.showApp(tab = "Profile")
                        window.scrollTo(SYSTEM)
                        val sidebar = compose.onAllNodes(VerticalList and hasAnyDescendant(hasText(SYSTEM))).fetchSemanticsNodes()
                            .withIndex().minBy { it.value.boundsInRoot.left }.index
                        compose.onAllNodes(VerticalList and hasAnyDescendant(hasText(SYSTEM)))[sidebar]
                            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, SCROLL_PX) }
                        window.advance(SETTLE_MS)
                        window.capture(screen)
                        val system = leftmost(SYSTEM).fetchSemanticsNode().boundsInRoot
                        val card = checkNotNull(cardBounds()) { "no card on $screen" }
                        println("sidebar-end: $screen system=$system card=$card clear=${system.bottom <= card.top}")
                        check(system.top >= 0f && system.bottom <= card.top) { "\"$SYSTEM\" at $system, the card at $card, on $screen" }
                    }
                }
        }
    }

    private fun withCard(block: () -> Unit) {
        MiniPlayerSession.forgetAccount()
        MiniPlayerSession.show(fixtureMiniPlayerItem())
        try {
            block()
        } finally {
            MiniPlayerSession.dismiss()
        }
    }

    /** The leftmost node showing [text]: the sidebar's row rather than the end pane's header. */
    private fun leftmost(text: String) = compose.onAllNodesWithText(text).let { nodes ->
        nodes[nodes.fetchSemanticsNodes().withIndex().minBy { it.value.boundsInRoot.left }.index]
    }

    @Test
    fun profileSwitch() {
        assumeTrue("$device is not a profile-switch window", device in PROFILE_SWITCH_WINDOWS)
        asGuest {
            runBlocking {
                SWITCH_PROFILES.forEachIndexed { index, name ->
                    ProfileRepository.createProfile(name = name, avatarColorHex = PROFILE_COLORS[index % PROFILE_COLORS.size])
                }
            }
            val (first, second) = SWITCH_PROFILES.map { name ->
                ProfileRepository.state.value.profiles.first { it.name == name }.profileIndex
            }
            ProfileRepository.selectProfile(first)
            MiniPlayerSession.forgetAccount()
            MiniPlayerSession.show(fixtureMiniPlayerItem(profileId = first))
            try {
                FoldWindow(compose, publisher, device).use { window ->
                    window.showApp()
                    check(cardBounds() != null) { "no card for profile $first on $device" }
                    ProfileRepository.selectProfile(first) // the same profile again: the card stays
                    window.advance(SETTLE_MS)
                    check(cardBounds() != null) { "re-selecting profile $first dismissed its card on $device" }
                    ProfileRepository.selectProfile(second)
                    window.advance(SETTLE_MS)
                    window.capture("home-mini-player-profile-switch")
                    val card = cardBounds()
                    println("profile-switch: $device $first -> $second card=$card item=${MiniPlayerSession.item.value?.launch?.profileId}")
                    check(card == null) { "profile $second still sees profile $first's card at $card on $device" }
                }
            } finally {
                MiniPlayerSession.dismiss()
            }
        }
    }

    /**
     * `home-mini-player-account-switch` (r015 U1/E1): the card for one guest; a reload of the same account keeps it,
     * a new guest account (another user id) must remove it.
     */
    @Test
    fun accountSwitch() {
        assumeTrue("$device is not a profile-switch window", device in PROFILE_SWITCH_WINDOWS)
        asGuest {
            MiniPlayerSession.forgetAccount()
            MiniPlayerSession.show(fixtureMiniPlayerItem())
            try {
                FoldWindow(compose, publisher, device).use { window ->
                    window.showApp()
                    check(cardBounds() != null) { "no card for the first guest on $device" }
                    AuthRepository.reinitialize() // Loading, then the same saved guest
                    window.advance(SETTLE_MS)
                    check(cardBounds() != null) { "reloading the same account dismissed the card on $device" }
                    AuthRepository.signInAnonymously() // a new guest id: another account
                    window.advance(SETTLE_MS)
                    window.capture("home-mini-player-account-switch")
                    val card = cardBounds()
                    println("account-switch: $device card=$card item=${MiniPlayerSession.item.value?.launch?.title}")
                    check(card == null) { "another account still sees the card at $card on $device" }
                }
            } finally {
                MiniPlayerSession.dismiss()
            }
        }
    }

    /** Shows the app on [tab] (Home when null) with the card, scrolls every list beside it to the end, and shoots. */
    private fun pageEnd(screen: String, tab: String?) {
        MiniPlayerSession.forgetAccount()
        MiniPlayerSession.show(fixtureMiniPlayerItem())
        try {
            FoldWindow(compose, publisher, device).use { window ->
                window.showApp(tab = tab)
                val card = checkNotNull(cardBounds()) { "no mini player card on $screen, $device" }
                repeat(MAX_SCROLLS) {
                    listsBeside(card).forEach { (index, _) ->
                        compose.onAllNodes(VerticalList)[index].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, SCROLL_PX) }
                    }
                    window.advance(SCROLL_SETTLE_MS)
                }
                window.advance(SETTLE_MS)
                window.capture(screen)
                val settled = checkNotNull(cardBounds()) { "the card left $screen while scrolling on $device" }
                listsBeside(settled).forEach { (index, list) ->
                    val view = list.boundsInRoot
                    val texts = list.descendants().filter { SemanticsProperties.Text in it.config }
                        .filter { it.boundsInRoot.top < view.bottom && it.boundsInRoot.bottom > view.top } // on screen
                    val last = texts.maxByOrNull { it.boundsInRoot.bottom }
                    val under = texts.filter { it.boundsInRoot.overlaps(settled) }
                    println(
                        "end-clear: $screen $device list#$index=$view last='${last?.label()}' " +
                            "lastBottom=${last?.boundsInRoot?.bottom} cardTop=${settled.top} " +
                            "clear=${under.isEmpty()} under=${under.map { "'${it.label()}'@${it.boundsInRoot.top.toInt()}..${it.boundsInRoot.bottom.toInt()}" }}",
                    )
                }
            }
        } finally {
            MiniPlayerSession.dismiss()
        }
    }

    private fun cardBounds(): Rect? =
        runCatching { compose.onNodeWithTag(FoldMiniPlayerTag).fetchSemanticsNode().boundsInRoot }.getOrNull()

    /** Vertical lists that overlap the card's column and reach below its top. */
    private fun listsBeside(card: Rect) = compose.onAllNodes(VerticalList).fetchSemanticsNodes().withIndex().filter { (_, list) ->
        val b = list.boundsInRoot
        b.left < card.right && b.right > card.left && b.bottom > card.top
    }

    private fun SemanticsNode.descendants(): List<SemanticsNode> = children.flatMap { listOf(it) + it.descendants() }

    private fun SemanticsNode.label(): String =
        (config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: children.firstOrNull()?.label().orEmpty()).take(40)

    companion object {
        private val VerticalList = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
            SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)
        private const val SCROLL_PX = 100_000f
        private const val MAX_SCROLLS = 6
        private const val SCROLL_SETTLE_MS = 500L
        private const val SETTLE_MS = 1_000L
        private const val TRANSITION_STEP_MS = 50L
        private const val TRANSITION_STEPS = 8
        private const val TRANSITION_MID_STEP = 3
        private const val MEDIA_CATEGORY = "Media"
        private const val PLAYBACK_PAGE = "Playback"
        private const val SYSTEM = "System"
        private val SWITCH_PROFILES = listOf("Alex", "Sam")
        private val PROFILE_SWITCH_WINDOWS = setOf(FoldDevice.FoldCover, FoldDevice.FoldInnerBook, FoldDevice.PhoneLandscape)

        @JvmStatic
        @Parameters(name = "{0}")
        fun devices(): List<FoldDevice> = FoldDevice.entries
    }
}
