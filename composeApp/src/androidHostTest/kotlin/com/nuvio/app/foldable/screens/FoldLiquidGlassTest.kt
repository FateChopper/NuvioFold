package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.FoldOptions
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.settings.NavBarStyle
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.foldable.MiniPlayerSession
import com.nuvio.app.foldable.dock.FoldDockSide
import com.nuvio.app.foldable.glass.FoldGlassPreference
import com.nuvio.app.foldable.glass.FoldGlassSettings
import com.nuvio.app.foldable.glass.FoldGlassShaderCache
import com.nuvio.app.foldable.glass.FoldGlassTier
import com.nuvio.app.foldable.glass.FoldGlassTierKey
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.DetailRoute
import com.nuvio.app.navigation.TabsRoute
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The app with the real Liquid lens: Robolectric's sdk 36 runtime draws AGSL, the matrix's 32 stops at Frosted. Writes
 * `liquid-<screen>_<device>.png` beside the matrix and fails if a live surface fell back from Liquid.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldLiquidGlassTest {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun drawInHardware() {
        System.setProperty(RenderMode, "hardware")
        FoldGlassShaderCache.resetForTest()
        MiniPlayerSession.forgetAccount()
        MiniPlayerSession.show(fixtureMiniPlayerItem())
    }

    @After
    fun reset() {
        System.clearProperty(RenderMode)
        MiniPlayerSession.dismiss()
    }

    @Test
    fun homeInner() = shoot("liquid-home", FoldDevice.FoldInnerFlat, tab = null)

    @Test
    fun homeCover() = shoot("liquid-home", FoldDevice.FoldCover, tab = null)

    @Test
    fun settingsInner() = shoot("liquid-settings", FoldDevice.FoldInnerFlat, tab = "Profile")

    @Test
    fun settingsCover() = shoot("liquid-settings", FoldDevice.FoldCover, tab = "Profile")

    @Test
    fun homeLeftHanded() = withDockOptions {
        FoldOptions.chooseDockSide(FoldDockSide.Left)
        shoot("liquid-home-left", FoldDevice.FoldInnerFlat, tab = null)
    }

    @Test
    fun homeTabletop() = shoot("liquid-home", FoldDevice.FoldInnerTabletop, tab = null)

    @Test
    fun homeBook() = shoot("liquid-home", FoldDevice.FoldInnerBook, tab = null)

    @Test
    fun homeFlipTabletop() = shoot("liquid-home", FoldDevice.FlipTabletop, tab = null)

    /** The brightest art there is behind the hero's text and buttons. */
    @Test
    fun homeBrightArt() = shoot("liquid-home-bright", FoldDevice.FoldInnerFlat, tab = null, hero = "Glass Orchard")

    @Test
    fun homeBrightArtCover() = shoot("liquid-home-bright", FoldDevice.FoldCover, tab = null, hero = "The Quiet Crease")

    /** The shelves lit by the hero's art after it has scrolled away. */
    @Test
    fun homeScrolled() = shoot("liquid-home-scrolled", FoldDevice.FoldInnerFlat, tab = null) {
        compose.onAllNodes(hasScrollToNodeAction())[0].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_100f) }
        advance(1_000)
    }

    @Test
    fun homeAmoled() = withAmoled { shoot("liquid-home-amoled", FoldDevice.FoldInnerFlat, tab = null) }

    @Test
    fun homeSolid() = withSolidGlass { shoot("liquid-home-solid", FoldDevice.FoldInnerFlat, tab = null) }

    @Test
    fun homeSolidCover() = withSolidGlass { shoot("liquid-home-solid", FoldDevice.FoldCover, tab = null) }

    @Test
    fun homeBottomDock() = withDockOptions {
        FoldOptions.chooseDockSide(FoldDockSide.Bottom)
        shoot("liquid-home-bottom", FoldDevice.FoldInnerFlat, tab = null)
    }

    @Test
    fun homeClassicBar() = shootClassic(FoldDevice.FoldCover)

    @Test
    fun homeClassicRail() = shootClassic(FoldDevice.FoldInnerFlat)

    /** Home beside, or above, the classic navigation bar. */
    private fun shootClassic(device: FoldDevice) = try {
        shoot("liquid-home-classic", device, solidDock = true) {
            ThemeSettingsRepository.setNavBarStyle(NavBarStyle.CLASSIC)
            advance(1_000)
        }
    } finally {
        ThemeSettingsRepository.setNavBarStyle(NavBarStyle.ADAPTIVE)
    }

    @Test
    fun homeWithoutHero() = withoutHero { shoot("liquid-home-no-hero", FoldDevice.FoldInnerFlat, tab = null, hero = null) }

    @Test
    fun homeWithoutHeroCover() = withoutHero { shoot("liquid-home-no-hero", FoldDevice.FoldCover, tab = null, hero = null) }

    @Test
    fun seriesInner() = shootSeries(FoldDevice.FoldInnerFlat)

    @Test
    fun seriesBook() = shootSeries(FoldDevice.FoldInnerBook)

    @Test
    fun seriesTabletop() = shootSeries(FoldDevice.FoldInnerTabletop)

    @Test
    fun seriesCover() = shootSeries(FoldDevice.FoldCover)

    @Test
    fun seriesFlipTabletop() = shootSeries(FoldDevice.FlipTabletop)

    @Test
    fun movieInner() = shoot("liquid-movie", FoldDevice.FoldInnerFlat, route = MoviePage)

    @Test
    fun movieBook() = shoot("liquid-movie", FoldDevice.FoldInnerBook, route = MoviePage)

    @Test
    fun movieCover() = shoot("liquid-movie", FoldDevice.FoldCover, route = MoviePage)

    /** The season bar and the episodes, over the light of the art that has scrolled away. */
    @Test
    fun seriesScrolledCover() = shootSeries(FoldDevice.FoldCover, "liquid-series-scrolled") { scrollPage() }

    /** The cast, the details and the titles like it. */
    @Test
    fun movieScrolledCover() = shoot("liquid-movie-scrolled", FoldDevice.FoldCover, route = MoviePage) { scrollPage() }

    @Test
    fun seriesSolid() = withSolidGlass { shootSeries(FoldDevice.FoldInnerBook, "liquid-series-solid") }

    @Test
    fun seriesAmoled() = withAmoled { shootSeries(FoldDevice.FoldInnerBook, "liquid-series-amoled") }

    @Test
    fun sheetSolid() = withSolidGlass { shootSettings("liquid-sheet-solid", FoldDevice.FoldCover) }

    private fun shootSeries(device: FoldDevice, screen: String = "liquid-series", before: FoldWindow.() -> Unit = {}) =
        shoot(screen, device, route = SeriesPage, before = before)

    private fun FoldWindow.scrollPage() {
        compose.onAllNodes(hasScrollToNodeAction() or SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))[0]
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_500f) }
        advance(1_000)
        settleImages()
    }

    @Test
    fun libraryBook() = shoot("liquid-library", FoldDevice.FoldInnerBook, tab = "Library")

    /** The menu of a poster held on its shelf. */
    @Test
    fun posterMenuInner() = shootPosterMenu(FoldDevice.FoldInnerFlat)

    @Test
    fun posterMenuCover() = shootPosterMenu(FoldDevice.FoldCover)

    @Test
    fun posterMenuTabletop() = shootPosterMenu(FoldDevice.FoldInnerTabletop)

    private fun shootPosterMenu(device: FoldDevice) = shoot("liquid-poster-menu", device, tab = null) {
        compose.onAllNodes(isRoot())[0].captureToImage() // a card can be lifted once it has been drawn
        compose.onAllNodes(hasContentDescription(ShelfTitle)).onLast().performTouchInput { longClick() }
        advance(1_500)
    }

    @Test
    fun sheet() = shootSettings("liquid-sheet", FoldDevice.FoldCover)

    @Test
    fun dialog() = shootSettings("liquid-dialog", FoldDevice.FoldInnerFlat)

    @Test
    fun dialogBook() = shootSettings("liquid-dialog", FoldDevice.FoldInnerBook)

    /** The language picker: a sheet on the cover, a dialog on the inner screen. */
    private fun shootSettings(screen: String, device: FoldDevice) = shoot(screen, device, tab = "Profile") {
        tapSettingsPage("Look", "Appearance")
        tapText("App Language")
        advance(1_000)
    }

    /** What the first unfolding shows on a phone that has not answered yet. */
    @Test
    fun handPrompt() = withDockOptions(asked = false) { shoot("liquid-hand", FoldDevice.FoldInnerFlat, tab = null, hero = null) }

    /** Runs [block] with the options of a phone, and puts the test default back: right-handed and already asked. */
    private fun withDockOptions(asked: Boolean = true, block: () -> Unit) {
        FoldOptions.attach(read = { key, initial -> if (key == "dockChosen") asked else initial }, write = { _, _ -> })
        try {
            block()
        } finally {
            FoldOptions.attach(read = { key, initial -> if (key == "dockChosen") true else initial }, write = { _, _ -> })
        }
    }

    private fun withAmoled(block: () -> Unit) {
        ThemeSettingsRepository.setAmoled(true)
        try {
            block()
        } finally {
            ThemeSettingsRepository.setAmoled(false)
        }
    }

    private fun withSolidGlass(block: () -> Unit) {
        FoldGlassSettings.setPreference(FoldGlassPreference.Solid)
        try {
            block()
        } finally {
            FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
        }
    }

    private fun withoutHero(block: () -> Unit) {
        HomeCatalogSettingsRepository.setHeroEnabled(false)
        try {
            block()
        } finally {
            HomeCatalogSettingsRepository.setHeroEnabled(true)
        }
    }

    /** With [tab] and [route] left out, the page is Home, turned to [hero]. */
    private fun shoot(
        screen: String,
        device: FoldDevice,
        tab: String? = null,
        route: AppRoute = TabsRoute,
        hero: String? = "Undertow Signal",
        solidDock: Boolean = false,
        before: FoldWindow.() -> Unit = {},
    ) = FoldWindow(compose, publisher, device).use { window ->
        window.warmUpGraphics()
        window.showApp(route = route, tab = tab)
        if (route == TabsRoute && tab == null && hero != null) window.turnTo(hero)
        window.before()
        val tiers = compose.onAllNodes(SemanticsMatcher.keyIsDefined(FoldGlassTierKey)).fetchSemanticsNodes().map { it.config[FoldGlassTierKey] }
        window.capture(screen)
        val expected = when {
            FoldGlassSettings.preference.value == FoldGlassPreference.Solid -> setOf(FoldGlassTier.Solid)
            solidDock -> setOf(FoldGlassTier.Liquid, FoldGlassTier.Solid)
            else -> setOf(FoldGlassTier.Liquid)
        }
        assertTrue(expected.containsAll(tiers), "$screen on $device: $tiers")
    }

    private fun FoldWindow.turnTo(hero: String) {
        repeat(8) {
            if (compose.onAllNodesWithText(hero).fetchSemanticsNodes().isNotEmpty()) {
                settleImages() // the art, then the light made from it
                settleImages()
                advance(700)
                return
            }
            compose.onAllNodes(hasContentDescription("Next featured title", substring = true))[0].performClick()
            advance(1_200)
        }
        error("$hero is not among the featured titles")
    }

    private companion object {
        const val ShelfTitle = "Hinge of Dawn"
        val SeriesPage = DetailRoute(type = "series", id = "fx-s1")
        val MoviePage = DetailRoute(type = "movie", id = "fx-m1")
        const val RenderMode = "robolectric.pixelCopyRenderMode"
    }
}
