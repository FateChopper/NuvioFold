package com.nuvio.app.features.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioProgressBar
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.posterLiftSource
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_next
import nuvio.composeapp.generated.resources.live_tv_watch
import org.jetbrains.compose.resources.stringResource

/** The channel above a tabletop hinge: its logo, what is on and what follows, and a button that starts it. */
@Composable
internal fun LiveTvFeatured(
    channel: LiveTvChannel,
    state: LiveTvUiState,
    nowMs: Long,
    clock: (Long) -> String,
    onWatch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvio.colors
    val on = remember(state.guide, channel, nowMs) { state.guide.nowOn(channel, nowMs) }
    val next = remember(state.guide, channel, nowMs) { state.guide.nextOn(channel, nowMs) }
    val source = rememberLogoSource(channel, 24.dp)
    val watch = openingFrom(source, onWatch)
    val about = @Composable { about: Modifier ->
        Column(about, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = channel.name,
                color = colors.textSecondary,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = on?.title ?: channel.group.ifBlank { channel.name },
                color = colors.textPrimary,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (on != null) NuvioProgressBar(progress = on.progress(nowMs), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), height = 4.dp)
            if (next != null) {
                Text(
                    text = stringResource(Res.string.live_tv_next, clock(next.startMs), next.title),
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            NuvioPrimaryButton(stringResource(Res.string.live_tv_watch), Modifier.widthIn(max = 260.dp).padding(top = 8.dp), onClick = watch)
        }
    }
    val logo = @Composable { size: Modifier ->
        Box(size.posterLiftSource(source).clip(RoundedCornerShape(24.dp)).background(colors.surfaceElevated), Alignment.Center) {
            ChannelLogo(channel, Modifier.fillMaxSize(), MaterialTheme.typography.displayMedium)
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        if (maxWidth >= 560.dp) {
            Row(Modifier.fillMaxSize(), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
                logo(Modifier.width(this@BoxWithConstraints.maxWidth * 0.42f).height(minOf(this@BoxWithConstraints.maxHeight, 240.dp)))
                about(Modifier.weight(1f))
            }
        } else {
            Column(Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp)) {
                logo(Modifier.fillMaxWidth().weight(1f))
                about(Modifier.fillMaxWidth())
            }
        }
    }
}
