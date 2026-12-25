package com.nuvio.app.foldable.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.AppIconResource
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.appIconPainter
import com.nuvio.app.features.livetv.LocalPlayerLiveChannels
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_action_pause
import nuvio.composeapp.generated.resources.compose_player_seek_back_10
import nuvio.composeapp.generated.resources.compose_player_seek_forward_10
import nuvio.composeapp.generated.resources.detail_btn_play
import org.jetbrains.compose.resources.stringResource

/** The skip buttons' share of the play button. */
internal const val FoldSkipShare = 0.72f

internal class FoldTransportActions(val back: () -> Unit, val toggle: () -> Unit, val forward: () -> Unit)

/** ⟲10 ⏸ ⟳10 around a [play]-sized button; [upright] stacks them. Time runs left to right in every language. */
@Composable
internal fun FoldPlayerTransport(
    playing: Boolean,
    loading: Boolean,
    actions: FoldTransportActions,
    glass: FoldPlayerGlass,
    play: Dp,
    gap: Dp,
    modifier: Modifier = Modifier,
    upright: Boolean = false,
) {
    val skip = (play * FoldSkipShare).coerceAtLeast(48.dp)
    // A live channel has nothing to skip to.
    val skips = LocalPlayerLiveChannels.current == null
    val buttons = @Composable {
        if (skips) FoldPlayerButton(rememberVectorPainter(Icons.Rounded.Replay10), stringResource(Res.string.compose_player_seek_back_10), glass, skip, actions.back)
        FoldPlayerButton(glass, play, actions.toggle) {
            if (loading) {
                NuvioLoadingIndicator(Modifier.size(play / 2), color = Color.White)
            } else {
                Icon(
                    appIconPainter(if (playing) AppIconResource.PlayerPause else AppIconResource.PlayerPlay),
                    stringResource(if (playing) Res.string.compose_action_pause else Res.string.detail_btn_play),
                    Modifier.size(play / 2),
                    Color.White,
                )
            }
        }
        if (skips) FoldPlayerButton(rememberVectorPainter(Icons.Rounded.Forward10), stringResource(Res.string.compose_player_seek_forward_10), glass, skip, actions.forward)
    }
    if (upright) {
        Column(modifier, Arrangement.spacedBy(gap), Alignment.CenterHorizontally) { buttons() }
    } else {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(modifier, Arrangement.spacedBy(gap), Alignment.CenterVertically) { buttons() }
        }
    }
}
