package com.nuvio.app.foldable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.startup.AppInitializer
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.ProfileStorage
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import com.russhwolf.settings.SettingsInitializer
import com.nuvio.app.navigation.PlayerRoute
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The mini player card placed by [foldMiniPlayerPane] in a window-filling host, at 1x density. Hinges are 20 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FoldMiniPlayerTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** The session outlives a test; another test's account must not count as a switch. */
    @BeforeTest
    fun forgetAccount() = MiniPlayerSession.forgetAccount()

    @AfterTest
    fun clearSession() {
        MiniPlayerSession.dismiss()
        ProfileRepository.clearInMemory()
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `book puts the card bottom-end in the end pane, clear of the hinge`() {
        showCard()
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL)
        val card = cardBounds()
        assertTrue(card.left >= 430.dp + HingeClearance, "the card starts at ${card.left}, the hinge ends at 430 dp")
        assertBottomEnd(card, right = 840, bottom = 900)
    }

    /** A narrower book window, whose end pane (600 − 310 − 12 = 278 dp) is narrower than the card's 360 dp. */
    @Test
    @Config(qualifiers = "w600dp-h900dp-mdpi")
    fun `book narrows the card to the end pane when the pane is narrower than the card`() {
        showCard()
        publishHinge(State.HALF_OPENED, Orientation.VERTICAL)
        val card = cardBounds()
        assertNear(310f + HingeClearance.value, card.left.value, "card left")
        assertBottomEnd(card, right = 600, bottom = 900)
        assertTargetsWhole()
    }

    @Test
    @Config(qualifiers = "w900dp-h840dp-mdpi")
    fun `tabletop keeps the card wholly below the hinge`() {
        showCard()
        publishHinge(State.HALF_OPENED, Orientation.HORIZONTAL)
        val card = cardBounds()
        assertTrue(card.top >= 430.dp + HingeClearance, "the card starts at ${card.top}, the hinge ends at 430 dp")
        assertBottomEnd(card, right = 900, bottom = 840)
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `inner flat keeps the card bottom-end at its full width`() {
        showCard()
        publishHinge(State.FLAT, Orientation.VERTICAL)
        val card = cardBounds()
        assertNear(FoldMiniPlayerMaxWidth.value, card.width.value, "card width")
        assertBottomEnd(card, right = 840, bottom = 900)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the cover keeps the card bottom-end, every target whole and at least 48 dp`() {
        showCard()
        assertBottomEnd(cardBounds(), right = 360, bottom = 800)
        assertTargetsWhole()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `play restores and close dismisses`() {
        var restored = 0
        var dismissed = 0
        showCard(onRestore = { restored++ }, onDismiss = { dismissed++ })
        compose.onNodeWithContentDescription(RESUME).performClick()
        compose.onNodeWithContentDescription(CLOSE).performClick()
        assertEquals(1 to 1, restored to dismissed)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the host shows the session's item unless hidden, and play opens its route and clears it`() {
        MiniPlayerSession.show(Item)
        var hidden by mutableStateOf(true)
        var opened: PlayerRoute? = null
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) { FoldMiniPlayerHost(hidden = hidden, onRestore = { opened = it }) }
            }
        }
        compose.onNodeWithContentDescription(RESUME).assertDoesNotExist()

        hidden = false
        compose.onNodeWithContentDescription(RESUME).performClick()
        compose.waitForIdle()
        assertEquals(Item.launch.title, opened?.title)
        assertNull(MiniPlayerSession.item.value)
        compose.onNodeWithContentDescription(RESUME).assertDoesNotExist()
    }

    /** 640×360 phone landscape shows a nav rail, so there is no bottom bar: the card sits just the gap off the bottom. */
    @Test
    @Config(qualifiers = "w640dp-h360dp-mdpi")
    fun `a rail window docks the card the gap above the window bottom, not lifted for a bar`() {
        val card = showHost(bottomBarHeight = 0.dp)
        assertNear(360f - FoldMiniPlayerGap.value, card.bottom.value, "card bottom")
        // The r013 card floated at 203–288 dp over the hero title; now it keeps to the bottom quarter of the window.
        assertTrue(card.top >= 360.dp * 0.7f, "the card starts at ${card.top} in a 360 dp window")
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun `inner flat with a rail docks the card the gap above the window bottom`() {
        val card = showHost(bottomBarHeight = 0.dp)
        assertNear(900f - FoldMiniPlayerGap.value, card.bottom.value, "card bottom")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the cover keeps the card the gap above its bottom bar`() {
        val card = showHost(bottomBarHeight = 72.dp)
        assertNear(800f - 72f - FoldMiniPlayerGap.value, card.bottom.value, "card bottom")
        assertTrue(FoldMiniPlayerGap >= 8.dp, "gap ${FoldMiniPlayerGap}")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the card eases to a new bottom bar height instead of jumping`() {
        MiniPlayerSession.show(Item)
        var bar by mutableStateOf(72.dp)
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) { FoldMiniPlayerHost(hidden = false, onRestore = {}, bottomBarHeight = bar) }
            }
        }
        compose.waitForIdle()
        val cardBottom = { compose.onNodeWithTag(FoldMiniPlayerTag).getUnclippedBoundsInRoot().bottom.value }
        assertNear(800f - 72f - FoldMiniPlayerGap.value, cardBottom(), "card bottom over the expanded bar")

        compose.mainClock.autoAdvance = false
        bar = 56.dp // the bar collapses on scroll
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100L)
        val midway = cardBottom()
        assertTrue(midway > 800f - 72f - FoldMiniPlayerGap.value + 1f && midway < 800f - 56f - FoldMiniPlayerGap.value - 1f, "midway at $midway")
        compose.mainClock.advanceTimeBy(350L) // the motion budget
        assertNear(800f - 56f - FoldMiniPlayerGap.value, cardBottom(), "card bottom over the collapsed bar")
    }

    @Test
    fun `the bottom padding is the bar or the safe inset, whichever is taller, plus the gap`() {
        assertEquals(FoldMiniPlayerGap, foldMiniPlayerBottomPadding(bottomBarHeight = 0.dp, safeBottomInset = 0.dp))
        assertEquals(24.dp + FoldMiniPlayerGap, foldMiniPlayerBottomPadding(bottomBarHeight = 0.dp, safeBottomInset = 24.dp))
        assertEquals(96.dp + FoldMiniPlayerGap, foldMiniPlayerBottomPadding(bottomBarHeight = 96.dp, safeBottomInset = 24.dp))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the reported bottom bar height reaches the host and resets when the bar leaves`() {
        val height = mutableStateOf(0.dp)
        var barShown by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalFoldBottomBarHeight provides height) {
                if (barShown) ReportFoldBottomBarHeight(80.dp)
            }
        }
        compose.waitForIdle()
        assertEquals(80.dp, height.value)
        barShown = false
        compose.waitForIdle()
        assertEquals(0.dp, height.value)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the content inset is the card's height plus the gap while it shows, and 0 dp without it`() {
        var inset = (-1).dp
        var hidden by mutableStateOf(false)
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                inset = foldMiniPlayerContentInset()
                Box(Modifier.fillMaxSize()) { FoldMiniPlayerHost(hidden = hidden, onRestore = {}) }
            }
        }
        compose.waitForIdle()
        assertEquals(0.dp, inset, "no card")

        MiniPlayerSession.show(Item)
        compose.waitForIdle()
        val card = compose.onNodeWithTag(FoldMiniPlayerTag).getUnclippedBoundsInRoot()
        assertNear(card.height.value + FoldMiniPlayerGap.value, inset.value, "inset with the card")

        hidden = true
        compose.waitForIdle()
        assertEquals(0.dp, inset, "card hidden on a playback route")
        hidden = false
        MiniPlayerSession.dismiss()
        compose.waitForIdle()
        assertEquals(0.dp, inset, "card dismissed")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `switching to another profile dismisses the card, and the same profile keeps it`() {
        AppInitializer.getInstance(compose.activity).initializeComponent(SettingsInitializer::class.java)
        ProfileStorage.initialize(compose.activity)
        selectCachedProfile(1)
        MiniPlayerSession.show(Item) // profile 1
        compose.setContent {
            NuvioTheme(darkTheme = true) { Box(Modifier.fillMaxSize()) { FoldMiniPlayerHost(hidden = false, onRestore = {}) } }
        }
        compose.waitForIdle()
        assertEquals(Item, MiniPlayerSession.item.value, "profile 1 keeps its own card")

        selectCachedProfile(2)
        compose.waitForIdle()
        assertNull(MiniPlayerSession.item.value, "profile 2 must not see profile 1's card")
        compose.onNodeWithContentDescription(RESUME).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `signing in to another account dismisses the card, and the same account keeps it`() {
        AppInitializer.getInstance(compose.activity).initializeComponent(SettingsInitializer::class.java)
        AuthStorage.initialize(compose.activity)
        AuthRepository.signInAnonymously()
        MiniPlayerSession.show(Item)
        compose.setContent {
            NuvioTheme(darkTheme = true) { Box(Modifier.fillMaxSize()) { FoldMiniPlayerHost(hidden = false, onRestore = {}) } }
        }
        try {
            compose.waitForIdle()
            AuthRepository.reinitialize() // a reload through Loading back to the same saved guest
            compose.waitForIdle()
            assertEquals(Item, MiniPlayerSession.item.value, "the same account keeps its card")

            AuthRepository.signInAnonymously() // a new guest id: another account
            compose.waitForIdle()
            assertNull(MiniPlayerSession.item.value, "another account must not see the card")
            compose.onNodeWithContentDescription(RESUME).assertDoesNotExist()
        } finally {
            AuthStorage.clearAnonymousUserId()
            AuthRepository.reinitialize()
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-mdpi")
    fun `the card starts at or after a marked end pane, narrowed to fit`() {
        showCardBesideEndPane(startPaneWidth = 300.dp)
        val card = cardBounds()
        assertTrue(card.left >= 300.dp, "the card starts at ${card.left}, the end pane at 300 dp")
        assertNear(640f, card.right.value, "card right")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-mdpi")
    fun `the card never narrows below 280 dp for an end pane`() {
        showCardBesideEndPane(startPaneWidth = 450.dp)
        assertNear(FoldMiniPlayerMinWidth.value, cardBounds().width.value, "card width")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-mdpi")
    fun `the card takes its full width again once the end pane leaves`() {
        val paneShown = mutableStateOf(true)
        showCardBesideEndPane(startPaneWidth = 300.dp, paneShown = paneShown)
        paneShown.value = false
        compose.waitForIdle()
        assertNear(FoldMiniPlayerMaxWidth.value, cardBounds().width.value, "card width")
    }

    /** The tab host keeps visited tabs composed but unplaced; their end pane must not narrow the card on another tab. */
    @Test
    @Config(qualifiers = "w640dp-h360dp-mdpi")
    fun `an end pane on a tab moved to the background no longer narrows the card`() {
        val screenActive = mutableStateOf(true)
        showCardBesideEndPane(startPaneWidth = 300.dp, screenActive = screenActive)
        screenActive.value = false
        compose.waitForIdle()
        assertNear(FoldMiniPlayerMaxWidth.value, cardBounds().width.value, "card width")
    }

    /** In a page transition a second marked pane arrives before the first leaves; the late leave keeps the second's start. */
    @Test
    @Config(qualifiers = "w640dp-h360dp-mdpi")
    fun `the first end pane leaving after a second arrives keeps the second's start`() {
        val first = mutableStateOf(true)
        val second = mutableStateOf(false)
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) {
                    listOf(first to 300.dp, second to 340.dp).forEach { (shown, start) ->
                        if (shown.value) {
                            Row(Modifier.fillMaxSize()) {
                                Spacer(Modifier.width(start))
                                Box(Modifier.fillMaxSize().foldMiniPlayerEndPane())
                            }
                        }
                    }
                    FoldMiniPlayer(Item, {}, {}, Modifier.foldMiniPlayerPane().testTag(CARD))
                }
            }
        }
        second.value = true
        compose.waitForIdle()
        first.value = false
        compose.waitForIdle()
        val card = cardBounds()
        assertTrue(card.left >= 340.dp, "the card starts at ${card.left}, the second end pane at 340 dp")
    }

    /** A [startPaneWidth] start pane and a [foldMiniPlayerEndPane] beside it, while [paneShown], on a [screenActive] tab. */
    private fun showCardBesideEndPane(
        startPaneWidth: Dp,
        paneShown: MutableState<Boolean> = mutableStateOf(true),
        screenActive: MutableState<Boolean> = mutableStateOf(true),
    ) {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) {
                    if (paneShown.value) {
                        CompositionLocalProvider(LocalScreenActive provides screenActive.value) {
                            Row(Modifier.fillMaxSize()) {
                                Spacer(Modifier.width(startPaneWidth))
                                Box(Modifier.fillMaxSize().foldMiniPlayerEndPane())
                            }
                        }
                    }
                    FoldMiniPlayer(Item, {}, {}, Modifier.foldMiniPlayerPane().testTag(CARD))
                }
            }
        }
        compose.waitForIdle()
    }

    /** Puts the cached profiles 1 and 2 in [ProfileRepository.state] with [active] selected, as a cold start reads them. */
    private fun selectCachedProfile(active: Int) {
        ProfileStorage.savePayload(
            """{"userId":"mini","activeProfileIndex":$active,"profiles":[{"profile_index":1,"name":"A"},{"profile_index":2,"name":"B"}]}""",
        )
        ProfileRepository.loadCachedProfiles()
    }

    private fun showHost(bottomBarHeight: Dp): DpRect {
        MiniPlayerSession.show(Item)
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                ProvideFoldPosture {
                    Box(Modifier.fillMaxSize()) {
                        FoldMiniPlayerHost(hidden = false, onRestore = {}, bottomBarHeight = bottomBarHeight)
                    }
                }
            }
        }
        compose.waitForIdle()
        return compose.onNodeWithTag(FoldMiniPlayerTag).getUnclippedBoundsInRoot()
    }

    private fun showCard(onRestore: () -> Unit = {}, onDismiss: () -> Unit = {}) {
        compose.setContent {
            NuvioTheme(darkTheme = true) {
                ProvideFoldPosture {
                    Box(Modifier.fillMaxSize()) {
                        FoldMiniPlayer(Item, onRestore, onDismiss, Modifier.foldMiniPlayerPane().testTag(CARD))
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun publishHinge(state: State, orientation: Orientation) {
        val feature = FoldingFeature(compose.activity, size = 20, state = state, orientation = orientation)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        compose.waitForIdle()
    }

    private fun cardBounds(): DpRect = compose.onNodeWithTag(CARD).getUnclippedBoundsInRoot()

    private fun assertBottomEnd(card: DpRect, right: Int, bottom: Int) {
        assertNear(right.toFloat(), card.right.value, "card right")
        assertNear(bottom.toFloat(), card.bottom.value, "card bottom")
    }

    /** ▶ and × lie whole inside the card and are at least 48 × 48 dp. */
    private fun assertTargetsWhole() {
        val card = cardBounds()
        listOf(RESUME, CLOSE).forEach { label ->
            val target = compose.onNodeWithContentDescription(label).getUnclippedBoundsInRoot()
            assertTrue(target.width >= 48.dp && target.height >= 48.dp, "$label is ${target.width} × ${target.height}")
            assertTrue(target.left >= card.left && target.right <= card.right, "$label at $target is outside $card")
        }
        assertEquals(2, compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
    }

    private fun assertNear(expected: Float, actual: Float, what: String) =
        assertTrue(abs(expected - actual) <= 1f, "$what: expected $expected ± 1 dp, was $actual")

    private companion object {
        const val CARD = "mini-player"
        const val RESUME = "Resume"
        const val CLOSE = "Close"
    }
}

/** S1E8 of a series, left at 17 of 48 min, for profile 1. */
private val Item = MiniPlayerItem(
    launch = PlayerLaunch(
        profileId = 1,
        title = "The Tabletop Society",
        sourceUrl = "https://example.invalid/video.mkv",
        streamTitle = "1080p",
        providerName = "Example",
        parentMetaId = "tt0000001",
        parentMetaType = "series",
        seasonNumber = 1,
        episodeNumber = 8,
    ),
    positionMs = 17 * 60_000L,
    durationMs = 48 * 60_000L,
)

/**
 * The app's Settings with the card showing, scrolled to the end: every list beside the card ends its last row at or
 * above the card's top. At 2x density, like the screen matrix, through the same app shell.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class FoldMiniPlayerContentInsetTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @BeforeTest
    fun forgetAccount() = MiniPlayerSession.forgetAccount()

    @AfterTest
    fun clearSession() = MiniPlayerSession.dismiss()

    @Test
    fun `on the cover, Settings scrolls its last row clear of the card above the bottom bar`() =
        assertSettingsEndClearOfCard(FoldDevice.FoldCover)

    /** Rail windows lay Settings out as two panes whose list pads 40 dp + the bar, not nuvioSafeBottomPadding. */
    @Test
    fun `at 640 x 360 with the rail, Settings scrolls its last row clear of the card`() =
        assertSettingsEndClearOfCard(FoldDevice.PhoneLandscape)

    @Test
    fun `at 640 x 360 the card starts at or after the Settings end pane`() = FoldWindow(compose, publisher, FoldDevice.PhoneLandscape).use {
        showSettingsWithCard(it)
        val card = compose.onNodeWithTag(FoldMiniPlayerTag).fetchSemanticsNode().boundsInRoot
        val endPane = compose.onAllNodes(VerticalList).fetchSemanticsNodes().maxBy { it.boundsInRoot.left }.boundsInRoot
        assertTrue(card.left >= endPane.left, "the card starts at ${card.left} px, the end pane at ${endPane.left} px")
    }

    private fun showSettingsWithCard(window: FoldWindow) {
        AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
        MiniPlayerSession.show(Item.copy(launch = Item.launch.copy(profileId = ProfileRepository.activeProfileId)))
        window.show { App(bypassAppGate = true) }
        window.advance(SETTLE_MS)
        window.tap("Profile")
        window.advance(SETTLE_MS)
    }

    /** Rows scrolled away can stay in the tree, unplaced, with the bounds they last had. */
    private fun assertSettingsEndClearOfCard(device: FoldDevice) = FoldWindow(compose, publisher, device).use { window ->
        showSettingsWithCard(window)

        val card = compose.onNodeWithTag(FoldMiniPlayerTag).fetchSemanticsNode().boundsInRoot
        val besideCard = { list: SemanticsNode -> list.boundsInRoot.left < card.right && list.boundsInRoot.right > card.left }
        val lists = compose.onAllNodes(VerticalList).fetchSemanticsNodes().withIndex().filter { besideCard(it.value) }
        assertTrue(lists.isNotEmpty(), "no list beside the card at $card")
        lists.forEach { (index, _) ->
            repeat(MAX_SCROLLS) {
                compose.onAllNodes(VerticalList)[index].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
                window.advance(SCROLL_SETTLE_MS)
            }
        }
        compose.onAllNodes(VerticalList).fetchSemanticsNodes().filter(besideCard)
            .forEach { list ->
                val lastRow = list.descendants().filter { it.layoutInfo.isPlaced && SemanticsProperties.Text in it.config }.maxBy { it.boundsInRoot.bottom }
                assertTrue(
                    lastRow.boundsInRoot.bottom <= card.top + 1f,
                    "on $device the last row \"${lastRow.config[SemanticsProperties.Text].joinToString()}\" ends at " +
                        "${lastRow.boundsInRoot.bottom} px, under the card's top at ${card.top} px",
                )
            }
    }

    private fun SemanticsNode.descendants(): List<SemanticsNode> = children.flatMap { listOf(it) + it.descendants() }

    private companion object {
        val VerticalList = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
            SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)
        const val SETTLE_MS = 2_000L
        const val SCROLL_SETTLE_MS = 500L
        const val MAX_SCROLLS = 10
    }
}
