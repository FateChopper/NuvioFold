package com.nuvio.app

import androidx.compose.ui.semantics.clearAndSetSemantics
import com.nuvio.app.foldable.dock.rememberFoldDockSlidingPadding
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.rounded.LiveTv
import com.nuvio.app.core.ui.floatingNavigationBarPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.nuvioBottomNavigationBarInsets
import com.nuvio.app.core.ui.nuvioPlatformExtraBottomPadding
import com.nuvio.app.core.ui.LocalNuvioNavBarScrollState
import com.nuvio.app.core.ui.LocalVerticalBarPadding
import com.nuvio.app.core.ui.NuvioNavBarScrollState
import com.nuvio.app.core.ui.NuvioClassicNavigationBar
import com.nuvio.app.core.ui.FloatingNavigationBar
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.rememberNuvioNavBarScrollState
import com.nuvio.app.core.ui.collectMappedAsState
import com.nuvio.app.features.livetv.LiveTvFiles
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileSwitcherTab
import com.nuvio.app.features.settings.NavBarStyle
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.features.themestore.LocalSkin
import com.nuvio.app.features.themestore.LocalSkinTopBar
import com.nuvio.app.features.themestore.SkinNavigation
import com.nuvio.app.features.themestore.SkinNavigationPlace
import com.nuvio.app.features.themestore.SkinTopBarHeight
import com.nuvio.app.features.themestore.place
import com.nuvio.app.features.themestore.skinRailWidth
import com.nuvio.app.foldable.FoldWidthClass
import com.nuvio.app.foldable.ReportFoldBottomBarHeight
import com.nuvio.app.foldable.ReportFoldDockInset
import com.nuvio.app.foldable.dock.FoldDock
import com.nuvio.app.foldable.dock.FoldDockSide
import com.nuvio.app.foldable.dock.FoldHandPrompt
import com.nuvio.app.foldable.dock.LocalFoldSideDockShown
import com.nuvio.app.foldable.dock.foldDockContentPadding
import com.nuvio.app.foldable.glass.FoldGlassBackdropHost
import com.nuvio.app.foldable.glass.rememberFoldGlassCalmConnection
import com.nuvio.app.foldable.motion.FoldMotion
import com.nuvio.app.foldable.motion.LocalLaunchCovers
import com.nuvio.app.foldable.motion.arrivesWithFold
import com.nuvio.app.foldable.motion.rememberBackSwipe
import com.nuvio.app.foldable.of
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_nav_home
import nuvio.composeapp.generated.resources.compose_nav_library
import nuvio.composeapp.generated.resources.compose_nav_profile
import nuvio.composeapp.generated.resources.compose_nav_search
import nuvio.composeapp.generated.resources.live_tv_title
import nuvio.composeapp.generated.resources.sidebar_library
import nuvio.composeapp.generated.resources.sidebar_search
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MainTabsDestination(
    selectedTab: AppScreenTab,
    initialHomeReady: Boolean,
    rootRouteActive: Boolean,
    useTabletFloatingTabBar: Boolean,
    useNativeNavigation: Boolean,
    useNativeTabBar: Boolean,
    liquidGlassNativeTabBarSupported: Boolean,
    liquidGlassNativeTabBarEnabled: Boolean,
    requests: AppTabRequests,
    state: AppTabState,
    actions: (isTabletLayout: Boolean) -> AppTabActions,
    onBack: () -> Unit,
    onTabSelected: (AppScreenTab) -> Unit,
    onProfileSelected: (NuvioProfile) -> Unit,
    onAddProfileRequested: () -> Unit,
) {
    val backSwipe = rememberBackSwipe(enabled = rootRouteActive, onBack = onBack, key = selectedTab)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isTabletLayout = useTabletFloatingTabBar || FoldWidthClass.of(maxWidth) != FoldWidthClass.Compact
        val dockSide = FoldOptions.dockSide
        val bottomDock = isTabletLayout && dockSide == FoldDockSide.Bottom
        val solidDock = FoldOptions.opaqueDock
        val tabActions = remember(actions, isTabletLayout) { actions(isTabletLayout) }
        val useNativeBottomTabs = if (useNativeNavigation) {
            useNativeTabBar
        } else {
            liquidGlassNativeTabBarSupported && liquidGlassNativeTabBarEnabled && initialHomeReady
        }
        val skin = LocalSkin.current.skin
        val skinPlace = if (useNativeBottomTabs || useTabletFloatingTabBar) null else skin.navigation.place(isTabletLayout)
        val showSideDock = skinPlace == null && isTabletLayout && !useTabletFloatingTabBar && !useNativeBottomTabs && !bottomDock
        val dockPadding = if (showSideDock) foldDockContentPadding(dockSide) else null
        val slidingPadding = if (showSideDock) rememberFoldDockSlidingPadding(dockSide, FoldOptions.animateTabs) else null
        // What the tabs leave free for a skin's rail or top bar. Home draws under a top bar itself.
        val skinPadding = when (skinPlace) {
            SkinNavigationPlace.Start -> PaddingValues(start = skinRailWidth())
            SkinNavigationPlace.Top -> if (selectedTab == AppScreenTab.Home) PaddingValues() else PaddingValues(top = SkinTopBarHeight)
            else -> PaddingValues()
        }
        val drawsUnderDock = selectedTab == AppScreenTab.Home || selectedTab == AppScreenTab.Library
        val tabsRouteActive = rootRouteActive
        val navBarScrollState = rememberNuvioNavBarScrollState()
        val density = LocalDensity.current
        var floatingBarHeight by remember { mutableStateOf(0.dp) }
        val navBarHazeState = rememberHazeState()
        // The mini player floats above every page. While another one opens or closes over the tabs it moves and has that page
        // behind it, so it gets the tabs as its backdrop only once they are settled on their own.
        val navigationState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        if (!solidDock && rootRouteActive && navigationState.isAtLeast(Lifecycle.State.RESUMED)) FoldGlassBackdropHost(navBarHazeState)
        val navBarStyleSetting by remember { ThemeSettingsRepository.navBarStyle }.collectAsStateWithLifecycle()
        val navBarGlowEnabled by ThemeSettingsRepository.navBarGlowEnabled.collectAsStateWithLifecycle()
        val hasPlaylists by LiveTvRepository.state.collectMappedAsState { it.playlists.isNotEmpty() }
        val showLiveTv = LiveTvFiles.supported && hasPlaylists
        val floatingNavigationItems = listOfNotNull(
            FloatingNavigationItem(
                selected = selectedTab == AppScreenTab.Home,
                onClick = { onTabSelected(AppScreenTab.Home) },
                icon = Icons.Filled.Home,
                label = stringResource(Res.string.compose_nav_home),
            ),
            FloatingNavigationItem(
                selected = selectedTab == AppScreenTab.Search,
                onClick = { onTabSelected(AppScreenTab.Search) },
                drawable = Res.drawable.sidebar_search,
                label = stringResource(Res.string.compose_nav_search),
            ),
            FloatingNavigationItem(
                selected = selectedTab == AppScreenTab.Library,
                onClick = { onTabSelected(AppScreenTab.Library) },
                drawable = Res.drawable.sidebar_library,
                label = stringResource(Res.string.compose_nav_library),
            ),
            if (showLiveTv) FloatingNavigationItem(
                selected = selectedTab == AppScreenTab.LiveTv,
                onClick = { onTabSelected(AppScreenTab.LiveTv) },
                icon = Icons.Rounded.LiveTv,
                label = stringResource(Res.string.live_tv_title),
            ) else null,
            FloatingNavigationItem(
                selected = selectedTab == AppScreenTab.Settings,
                onClick = { onTabSelected(AppScreenTab.Settings) },
                label = stringResource(Res.string.compose_nav_profile),
                content = { onClick ->
                    ProfileSwitcherTab(
                        selected = selectedTab == AppScreenTab.Settings,
                        onClick = onClick,
                        onProfileSelected = onProfileSelected,
                        onAddProfileRequested = onAddProfileRequested,
                        hazeState = navBarHazeState,
                        popupBelowAnchor = if (skinPlace != null) skinPlace == SkinNavigationPlace.Top else isTabletLayout && !bottomDock,
                        popupBesideAnchor = showSideDock || skinPlace == SkinNavigationPlace.Start,
                    )
                },
            ),
        )

        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (initialHomeReady) 1f else 0f),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                if (skinPlace == SkinNavigationPlace.Bottom) {
                    SkinNavigation(skin.navigation, floatingNavigationItems, isTabletLayout, hazeState = null)
                } else if (skinPlace == null && !isTabletLayout && !useNativeBottomTabs && navBarStyleSetting == NavBarStyle.CLASSIC) {
                    NuvioClassicNavigationBar {
                        NavItem(
                            selected = selectedTab == AppScreenTab.Home,
                            onClick = { onTabSelected(AppScreenTab.Home) },
                            icon = Icons.Filled.Home,
                            contentDescription = stringResource(Res.string.compose_nav_home),
                        )
                        NavItem(
                            selected = selectedTab == AppScreenTab.Search,
                            onClick = { onTabSelected(AppScreenTab.Search) },
                            icon = Res.drawable.sidebar_search,
                            contentDescription = stringResource(Res.string.compose_nav_search),
                        )
                        NavItem(
                            selected = selectedTab == AppScreenTab.Library,
                            onClick = { onTabSelected(AppScreenTab.Library) },
                            icon = Res.drawable.sidebar_library,
                            contentDescription = stringResource(Res.string.compose_nav_library),
                        )
                        if (showLiveTv) {
                            NavItem(
                                selected = selectedTab == AppScreenTab.LiveTv,
                                onClick = { onTabSelected(AppScreenTab.LiveTv) },
                                icon = Icons.Rounded.LiveTv,
                                contentDescription = stringResource(Res.string.live_tv_title),
                            )
                        }
                        NavItem(
                            selected = selectedTab == AppScreenTab.Settings,
                            onClick = { onTabSelected(AppScreenTab.Settings) },
                        ) {
                            ProfileSwitcherTab(
                                selected = selectedTab == AppScreenTab.Settings,
                                onClick = { onTabSelected(AppScreenTab.Settings) },
                                onProfileSelected = onProfileSelected,
                                onAddProfileRequested = onAddProfileRequested,
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            val showSkinCapsule = skinPlace == SkinNavigationPlace.FloatingBottom
            val showFloatingBottomBar = skinPlace == null && !isTabletLayout && !useNativeBottomTabs && navBarStyleSetting != NavBarStyle.CLASSIC
            val showBottomDock = skinPlace == null && bottomDock && !useNativeBottomTabs
            val bottomOverlay = if (useNativeBottomTabs) 49.dp else if (showFloatingBottomBar || showBottomDock || showSkinCapsule) 72.dp else 0.dp
            // The bottom bar's reach from the window bottom, for the mini player: the floating bar as measured, the
            // native tabs as overlaid, the classic bar as the Scaffold's (inset included). A side dock or top bar: 0 dp.
            ReportFoldBottomBarHeight(
                when {
                    !rootRouteActive -> 0.dp
                    showFloatingBottomBar || showBottomDock || showSkinCapsule -> floatingBarHeight
                    useNativeBottomTabs -> nuvioBottomNavigationBarInsets().asPaddingValues().calculateBottomPadding()
                        .coerceAtLeast(nuvioPlatformExtraBottomPadding) + bottomOverlay
                    else -> innerPadding.calculateBottomPadding()
                },
            )
            ReportFoldDockInset((dockPadding ?: skinPadding.takeIf { skinPlace == SkinNavigationPlace.Start })?.takeIf { rootRouteActive } ?: PaddingValues())
            val asksForHand = showSideDock && FoldOptions.askForHand && initialHomeReady && rootRouteActive && !LocalLaunchCovers.current()
            // A screen reader must not walk into what the prompt covers.
            val behindPrompt = if (asksForHand) Modifier.clearAndSetSemantics {} else Modifier
            Box(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(
                    LocalNuvioBottomNavigationOverlayPadding provides bottomOverlay,
                    LocalNuvioNavBarScrollState provides navBarScrollState,
                    LocalFoldSideDockShown provides showSideDock,
                    LocalSkinTopBar provides if (skinPlace == SkinNavigationPlace.Top) SkinTopBarHeight else 0.dp,
                    LocalVerticalBarPadding provides (slidingPadding?.takeIf { drawsUnderDock } ?: LocalVerticalBarPadding.current),
                ) {
                    AppTabHost(
                        selectedTab = selectedTab,
                        requests = requests,
                        state = state,
                        actions = tabActions,
                        // Back from Home asks whether to leave; the page stays.
                        backSwipe = backSwipe.takeIf { selectedTab != AppScreenTab.Home },
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (solidDock) Modifier else Modifier.hazeSource(state = navBarHazeState))
                            .nestedScroll(rememberFoldGlassCalmConnection())
                            .then(if (navBarStyleSetting == NavBarStyle.ADAPTIVE) Modifier.nestedScroll(navBarScrollState.nestedScrollConnection) else Modifier)
                            .padding(innerPadding)
                            .then(if (skinPlace != null) Modifier.padding(skinPadding) else Modifier)
                            .then(if (slidingPadding != null && !drawsUnderDock) Modifier.padding(slidingPadding) else Modifier)
                            .then(behindPrompt),
                    )
                }

                if (showSideDock) {
                    FoldDock(
                        items = floatingNavigationItems,
                        side = dockSide,
                        hazeState = navBarHazeState.takeUnless { solidDock },
                        solid = solidDock || navBarStyleSetting == NavBarStyle.CLASSIC,
                        glowEnabled = navBarGlowEnabled,
                        labelsAlways = FoldOptions.fixedLabels,
                        animated = FoldOptions.animateTabs,
                        modifier = behindPrompt.arrivesWithFold(if (dockSide == FoldDockSide.Left) -1 else 1),
                    )
                    val asking = remember { MutableTransitionState(false) }
                    asking.targetState = asksForHand
                    AnimatedVisibility(asking, enter = fadeIn(FoldMotion.fade()), exit = fadeOut(FoldMotion.fade())) {
                        FoldHandPrompt(
                            side = dockSide,
                            onSideChosen = FoldOptions::chooseDockSide,
                            onDone = FoldOptions::finishAskingForHand,
                            hazeState = navBarHazeState.takeUnless { solidDock },
                        )
                    }
                } else if (skinPlace != null) {
                    if (skinPlace != SkinNavigationPlace.Bottom) {
                        SkinNavigation(
                            skin.navigation,
                            floatingNavigationItems,
                            isTabletLayout,
                            navBarHazeState.takeUnless { solidDock },
                            Modifier.align(
                                when (skinPlace) {
                                    SkinNavigationPlace.FloatingBottom -> Alignment.BottomCenter
                                    SkinNavigationPlace.Top -> Alignment.TopCenter
                                    else -> Alignment.CenterStart
                                },
                            ).then(if (showSkinCapsule) Modifier.onSizeChanged { floatingBarHeight = with(density) { it.height.toDp() } } else Modifier),
                        )
                    }
                } else if (isTabletLayout && !useNativeBottomTabs) {
                    val tabletNavBarScrollState = remember { NuvioNavBarScrollState().apply { collapse() } }
                    FloatingNavigationBar(
                        modifier = Modifier.align(if (bottomDock) Alignment.BottomCenter else Alignment.TopCenter).widthIn(max = 460.dp)
                            .then(if (bottomDock) Modifier.onSizeChanged { floatingBarHeight = with(density) { it.height.toDp() } } else Modifier),
                        scrollState = tabletNavBarScrollState,
                        hazeState = navBarHazeState,
                        contentPadding = if (bottomDock) floatingNavigationBarPadding() else PaddingValues(
                            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 10.dp,
                            bottom = 8.dp,
                        ),
                        compactSize = true,
                        items = floatingNavigationItems,
                        glowEnabled = navBarGlowEnabled,
                    )
                }

                if (showFloatingBottomBar) {
                    when (navBarStyleSetting) {
                        NavBarStyle.EXPANDED -> navBarScrollState.expand()
                        NavBarStyle.COMPACT -> navBarScrollState.collapse()
                        else -> {}
                    }
                    FloatingNavigationBar(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .onSizeChanged { floatingBarHeight = with(density) { it.height.toDp() } },
                        scrollState = navBarScrollState,
                        hazeState = navBarHazeState,
                        items = floatingNavigationItems,
                        glowEnabled = navBarGlowEnabled,
                    )
                }
            }
        }
    }
}
