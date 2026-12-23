// SPDX-License-Identifier: GPL-3.0-only
// Only copied to the disposable x86 emulator build.
package com.nuvio.app

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomeHeroSection
import com.nuvio.app.features.home.components.HomeContinueWatchingSection
import com.nuvio.app.features.tracking.WatchProgressSource
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.ContinueWatchingSectionStyle
import com.nuvio.app.core.ui.NuvioShelfSection
import com.nuvio.app.core.ui.NuvioPosterCard

@Composable
internal fun FixtureHome(mode: String, art: String) {
    val names = listOf("Moonrise", "Northern Lights", "Long Night on the Lake")
    val titles = remember(art) { names.mapIndexed { i, title ->
        MetaPreview("local:$i", "movie", title, poster = art,
            banner = if (i == 1) "file:///missing.png" else art,
            description = "A night crossing through the mountains.", releaseInfo = "2026")
    } }
    val resume = remember(art) { names.mapIndexed { i, title ->
        ContinueWatchingItem("local:$i","movie","video:$i",title,"Film",
            if (i == 0) art else null, poster = if (i == 0) art else null,
            resumePositionMs = if (i == 2) 144000L else 76000L,
            durationMs = 144000L, progressFraction = if (i == 2) 1f else 76f/144f, isWatched = i == 2)
    } }
    CompositionLocalProvider(LocalLayoutDirection provides
        if (mode == "rtl") LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            when (mode) {
                "searchA", "searchB" -> com.nuvio.app.features.search.SearchScreen(searchFocusRequestCount = 1)
                "hero" -> HomeHeroSection(items = titles,
                    onItemActions = { android.util.Log.i("FoldProof", "Menu " + it.id) },
                    onItemClick = { android.util.Log.i("FoldProof", "Details " + it.id) })
                "shelf", "rtl" -> NuvioShelfSection(title = "By the lake", entries = (1..16).toList(),
                    onViewAllClick = { android.util.Log.i("FoldProof", "View all") }) { i ->
                    NuvioPosterCard(title = "Lake $i across the valley and beyond the distant horizon",
                        imageUrl = if (i % 2 == 0) "file:///absent.png" else null,
                        showTitleBelow = false)
                }
                else -> HomeContinueWatchingSection(items = resume,
                    style = when (mode) { "Card" -> ContinueWatchingSectionStyle.Card; "Wide" -> ContinueWatchingSectionStyle.Wide; else -> ContinueWatchingSectionStyle.Poster },
                    dataSourceKey = WatchProgressSource.NUVIO_SYNC, title = mode)
            }
        }
    }
}
