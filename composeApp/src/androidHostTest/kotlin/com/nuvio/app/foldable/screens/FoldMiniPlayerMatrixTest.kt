package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
        private val SWITCH_PROFILES = listOf("Alex", "Sam")
        private val PROFILE_SWITCH_WINDOWS = setOf(FoldDevice.FoldCover, FoldDevice.FoldInnerBook, FoldDevice.PhoneLandscape)

        @JvmStatic
        @Parameters(name = "{0}")
        fun devices(): List<FoldDevice> = FoldDevice.entries
    }
}
