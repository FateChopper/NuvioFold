package com.nuvio.app.foldable

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.PosterZoomOverlayAction
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.foldable.glass.FoldGlassSurface
import com.nuvio.app.foldable.glass.FoldGlassTokens
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_up_next_drop_show
import nuvio.composeapp.generated.resources.fold_up_next_episode_hidden
import nuvio.composeapp.generated.resources.fold_up_next_hide_episode
import nuvio.composeapp.generated.resources.fold_up_next_show_dropped
import nuvio.composeapp.generated.resources.fold_up_next_undo
import org.jetbrains.compose.resources.stringResource

/** "Hide this episode" and "Drop show" for a Continue Watching card's long-press menu, where they apply. */
@Composable
internal fun upNextHideActions(item: ContinueWatchingItem): List<PosterZoomOverlayAction> = buildList {
    if (item.canHideUpNextEpisode) {
        add(
            PosterZoomOverlayAction(
                icon = Icons.Default.VisibilityOff,
                label = stringResource(Res.string.fold_up_next_hide_episode),
                onSelected = { UpNextHideRepository.hideEpisode(item) },
            ),
        )
    }
    if (item.canDropShow) {
        add(
            PosterZoomOverlayAction(
                icon = Icons.Default.RemoveCircleOutline,
                label = stringResource(Res.string.fold_up_next_drop_show),
                onSelected = { UpNextHideRepository.dropShow(item) },
            ),
        )
    }
}

internal const val UpNextUndoMillis = 6_000L

/**
 * The undo bar after a hide: on glass at the bottom, above the tab bar ([bottomBarHeight]), kept to the end pane in
 * book posture and short enough to stay in the bottom pane in tabletop, where it sits further up from the edge that
 * rests on the table. It goes after [UpNextUndoMillis].
 */
@Composable
internal fun UpNextUndoBar(bottomBarHeight: Dp, modifier: Modifier = Modifier) {
    val undo by UpNextHideRepository.undo.collectAsStateWithLifecycle()
    val shown = undo ?: return
    LaunchedEffect(shown) {
        delay(UpNextUndoMillis)
        UpNextHideRepository.dismissUndo(shown)
    }
    val message = stringResource(
        if (shown.kind == UpNextHideKind.Episode) Res.string.fold_up_next_episode_hidden else Res.string.fold_up_next_show_dropped,
        shown.title,
    )
    val edgeGap = if (LocalFoldPosture.current?.toFold() != null) NuvioTokens.Space.s24 else NuvioTokens.Space.s12
    Box(
        modifier = modifier
            .fillMaxWidth()
            .foldSheetPane()
            .padding(horizontal = NuvioTokens.Space.s16)
            .padding(bottom = nuvioSafeBottomPadding(bottomBarHeight + edgeGap)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        FoldGlassSurface(FoldGlassTokens.E2, hazeState = null, modifier = Modifier.widthIn(max = MaxWidth)) {
            Row(
                modifier = Modifier
                    .heightIn(min = NuvioTokens.Space.s48)
                    .padding(start = FoldGlassTokens.TextEdgeInset + NuvioTokens.Space.s4, end = NuvioTokens.Space.s4),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = message,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = NuvioTokens.Space.s8)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = UpNextHideRepository::undo, modifier = Modifier.heightIn(min = NuvioTokens.Space.s48)) {
                    Text(text = stringResource(Res.string.fold_up_next_undo), color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private val MaxWidth = 560.dp
