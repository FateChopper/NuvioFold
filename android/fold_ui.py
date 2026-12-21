# SPDX-License-Identifier: GPL-3.0-only
"""Fold navigation and motion controls for the pinned Android app."""
from pathlib import Path
from sys import argv
from shutil import copyfile
root = Path(argv[1]) / "composeApp/src"
common = root/"commonMain/kotlin/com/nuvio/app"
android = root/"androidMain/kotlin/com/nuvio/app"

def edit(file, old, new):
    text=file.read_text()
    if text.count(old)!=1:
        raise ValueError(f'{file} expected one occurrence of {old[:55]}')
    file.write_text(text.replace(old,new))

copyfile(Path(__file__).with_name('FoldOptions.kt'),common/'FoldOptions.kt')
activity=android/'MainActivity.kt'
anchor='        ThemeSettingsStorage.initialize(applicationContext)'
edit(activity,anchor,'''        val foldPrefs = applicationContext.getSharedPreferences("fold_motion", 0)
        FoldOptions.attach(
            read = { key, initial -> foldPrefs.getBoolean(key, initial) },
            write = { key, value -> foldPrefs.edit().putBoolean(key, value).apply() },
        )
'''+anchor)
appearance=common/'features/settings/AppearanceSettingsPage.kt'
edit(appearance,'package com.nuvio.app.features.settings','package com.nuvio.app.features.settings\n\nimport com.nuvio.app.FoldOptions')
anchor='        var showLanguageSheet by remember { mutableStateOf(false) }'
edit(appearance,anchor,'''        if (FoldOptions.available) {
            SettingsSection(title = "Fold & motion", isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsSwitchRow(
                        title = "Smooth browsing",
                        description = "Use up to 120 Hz while browsing when your display and battery settings allow.",
                        checked = FoldOptions.boost,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("boost", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Animate tab changes",
                        description = "Slide between tabs and let glass controls respond to touch.",
                        checked = FoldOptions.motion,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("motion", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Lightweight navigation",
                        description = "Switch tabs instantly with a steady, opaque bar. Playback controls keep their own effects.",
                        checked = FoldOptions.lightweight,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("lightweight", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Bottom navigation on wide screens",
                        description = "Keep the floating bar within thumb reach when unfolded.",
                        checked = FoldOptions.bottom,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("bottom", it) },
                    )
                }
            }
            SettingsSection(title = "Browsing", isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsSwitchRow(
                        title = "Pause featured rotation",
                        description = "Keep the Home banner still until you swipe.",
                        checked = FoldOptions.stillHome,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("stillHome", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Roomier posters",
                        description = "Show fewer, larger covers in Search, Library and Catalog.",
                        checked = FoldOptions.roomy,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("roomy", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Keep tab labels visible",
                        description = "Keep the floating bar steady as you scroll.",
                        checked = FoldOptions.fixedLabels,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("fixedLabels", it) },
                    )
                }
            }
            SettingsSection(title = "Tabletop subtitles", isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsSwitchRow(
                        title = "Subtitles below the hinge",
                        description = "Move text to the lower screen when controls fade. Image and native ASS subtitles stay on the video.",
                        checked = FoldOptions.subtitles,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("subtitles", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Larger tabletop subtitles",
                        description = "Enlarge text by up to a third. Long lines shrink to fit.",
                        checked = FoldOptions.largeCaptions,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("largeCaptions", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Lower tabletop subtitles",
                        description = "Place text closer to the bottom instead of the center.",
                        checked = FoldOptions.lowCaptions,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("lowCaptions", it) },
                    )
                }
            }
            SettingsSection(title = "Glass & contrast", isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsSwitchRow(
                        title = "Solid navigation bar",
                        description = "Use opaque navigation and player controls without refraction.",
                        checked = FoldOptions.solid,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("solid", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Clear rim",
                        description = when {
                            FoldOptions.lightweight -> "Turn off lightweight navigation to see glass on the bar."
                            FoldOptions.solid -> "Turn off the solid bar to use glass."
                            FoldOptions.reduced -> "Glass is paused to keep scrolling smooth."
                            else -> "On Android 13+, bend light at the edges. Turn off to magnify the center."
                        },
                        checked = FoldOptions.clearRim,
                        enabled = !FoldOptions.solid,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("clearRim", it) },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = "Adaptive navigation effects",
                        description = if (FoldOptions.solid) "The solid bar is always on."
                            else "Use lightweight tabs in battery saver or after sustained stutter.",
                        checked = FoldOptions.automatic,
                        enabled = !FoldOptions.solid,
                        isTablet = isTablet,
                        onCheckedChange = { FoldOptions.change("automatic", it) },
                    )
                }
            }
        }
    }
    item {
'''+anchor)
tabs=common/'MainTabsDestination.kt'
edit(tabs,'import androidx.compose.foundation.layout.statusBars','import androidx.compose.foundation.layout.statusBars\nimport com.nuvio.app.core.ui.floatingNavigationBarPadding')
edit(tabs,'        val tabActions = remember(actions, isTabletLayout)', '''        val bottomDock = isTabletLayout && FoldOptions.bottom
        val solidDock = FoldOptions.opaqueDock
        val tabActions = remember(actions, isTabletLayout)''')
edit(tabs,'popupBelowAnchor = isTabletLayout,','popupBelowAnchor = isTabletLayout && !bottomDock,')
edit(tabs,'else if (!isTabletLayout && navBarStyleSetting != NavBarStyle.CLASSIC) 72.dp else 0.dp','else if (bottomDock || (!isTabletLayout && navBarStyleSetting != NavBarStyle.CLASSIC)) 72.dp else 0.dp')
edit(tabs,'if (isTabletLayout || navBarStyleSetting != NavBarStyle.CLASSIC) Modifier.hazeSource','if (!solidDock && (isTabletLayout || navBarStyleSetting != NavBarStyle.CLASSIC)) Modifier.hazeSource')
edit(tabs,'Modifier.align(Alignment.TopCenter).widthIn(max = 416.dp)','Modifier.align(if (bottomDock) Alignment.BottomCenter else Alignment.TopCenter).widthIn(max = 460.dp)')
edit(tabs,'contentPadding = PaddingValues(\n                            top = WindowInsets.statusBars','contentPadding = if (bottomDock) floatingNavigationBarPadding() else PaddingValues(\n                            top = WindowInsets.statusBars')
nav=android/'core/ui/FloatingNavigationBar.android.kt'
edit(nav,'package com.nuvio.app.core.ui','package com.nuvio.app.core.ui\n\nimport com.nuvio.app.FoldOptions')
if 'import androidx.compose.foundation.background\n' not in nav.read_text():
    edit(nav,'import com.nuvio.app.FoldOptions','import com.nuvio.app.FoldOptions\nimport androidx.compose.foundation.background')
edit(nav,'    val showGlow = !floatingNavigationGlowSupported || glowEnabled','    val solid = FoldOptions.useSolidBar\n    val showGlow = !solid && (!floatingNavigationGlowSupported || glowEnabled)')
edit(nav,'drawJellyGlow(motion.frame,','if (!solid) drawJellyGlow(motion.frame,')
edit(nav,'                            GlassBarSurface(hazeState, Modifier.matchParentSize(), glowStrength)','''                            if (solid) {
                                Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surface))
                            } else {
                                GlassBarSurface(hazeState, Modifier.matchParentSize(), glowStrength)
                            }''')
edit(nav,'tween(NuvioTokens.Motion.sheetEnterMillis, easing = NuvioTokens.Motion.standard)','tween(if (FoldOptions.animateTabs) 180 else 0, easing = NuvioTokens.Motion.standard)')
edit(nav,'tween(420, easing = NuvioTokens.Motion.standard)','tween(if (FoldOptions.animateTabs) 240 else 0, easing = NuvioTokens.Motion.standard)')
host=common/'RootTabHost.kt'
edit(host,'package com.nuvio.app','''package com.nuvio.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp''')
edit(host,'        SideEffect { visitedTabs += selectedTab }','''        val previousTab = remember { arrayOf(selectedTab) }
        val sign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
        val direction = remember(selectedTab) { selectedTab.ordinal.compareTo(previousTab[0].ordinal) }
        val animate = FoldOptions.animateTabs && direction != 0
        // Only measure the incoming pane. Read progress during drawing, never in composition.
        val arrival = remember(selectedTab) { Animatable(if (animate && hostActive) 0f else 1f) }
        LaunchedEffect(arrival, animate, hostActive) {
            if (!hostActive || !animate) arrival.snapTo(1f)
            else if (arrival.value < 1f) arrival.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
        }
        SideEffect {
            visitedTabs += selectedTab
            previousTab[0] = selectedTab
        }''')
edit(host,'                            stateHolder = tabStateHolder,','''                            stateHolder = tabStateHolder,
                            enterLayer = if (tab == selectedTab && animate) {
                                Modifier.graphicsLayer {
                                    val remaining = 1f - arrival.value
                                    // Keep the opaque pane on a translation-only layer.
                                    // A fractional alpha forces a full-screen offscreen pass.
                                    translationX = sign * direction * 12.dp.toPx() * remaining
                                }
                            } else Modifier,''')
edit(host,'    stateHolder: SaveableStateHolder,','    stateHolder: SaveableStateHolder,\n    enterLayer: Modifier,')
edit(host,'                    .graphicsLayer()\n                    .focusProperties','                    .then(enterLayer)\n                    .focusProperties')
