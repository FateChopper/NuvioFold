package com.nuvio.app.foldable

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.SubtitleStyleSection
import com.nuvio.app.features.player.SubtitleTextAction
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_reset
import nuvio.composeapp.generated.resources.fold_subtitle_size_cover
import nuvio.composeapp.generated.resources.fold_subtitle_size_inner
import nuvio.composeapp.generated.resources.fold_subtitle_size_larger
import nuvio.composeapp.generated.resources.fold_subtitle_size_on_screen
import nuvio.composeapp.generated.resources.fold_subtitle_size_pip
import nuvio.composeapp.generated.resources.fold_subtitle_size_smaller
import nuvio.composeapp.generated.resources.fold_subtitle_size_tabletop
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal const val SubtitleSizeControlTag = "subtitle-size-control"

private const val StepPercent = 10

/** The bounds [SubtitleSizeByClass.setScale] clamps to (0.5..2), in percent. */
private const val SubtitleSizeMinPercent = 50
private const val SubtitleSizeMaxPercent = 200

/**
 * "Size on this screen (Cover)" with − / 100% / + in 10 % steps and Reset: the subtitle size multiplier that
 * [SubtitleSizeByClass] keeps for this window's [SubtitleSizeClass], so the cover and the inner screen differ.
 * − is disabled at the smallest size and + at the largest, so TalkBack reads them as disabled there.
 */
@Composable
internal fun SubtitleSizeControl(sizeClass: SubtitleSizeClass = rememberSubtitleSizeClass()) {
    val percent = (SubtitleSizeByClass.scale(sizeClass) * 100).roundToInt()
    val setPercent = { value: Int -> SubtitleSizeByClass.setScale(sizeClass, value / 100f) }
    val screen = stringResource(
        when (sizeClass) {
            SubtitleSizeClass.COVER -> Res.string.fold_subtitle_size_cover
            SubtitleSizeClass.INNER -> Res.string.fold_subtitle_size_inner
            SubtitleSizeClass.TABLETOP_PANE -> Res.string.fold_subtitle_size_tabletop
            SubtitleSizeClass.PIP -> Res.string.fold_subtitle_size_pip
        },
    )
    Box(Modifier.testTag(SubtitleSizeControlTag)) {
        SubtitleStyleSection(stringResource(Res.string.fold_subtitle_size_on_screen, screen)) {
            // SubtitleStyleStepper's look, with a description and a bound for each button.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SizeStepButton(
                    Icons.Rounded.Remove, stringResource(Res.string.fold_subtitle_size_smaller),
                    enabled = percent > SubtitleSizeMinPercent,
                ) { setPercent(percent - StepPercent) }
                Box(
                    Modifier.widthIn(min = 84.dp).clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.06f)).padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$percent%", color = Color.White, style = MaterialTheme.typography.bodyMedium)
                }
                SizeStepButton(
                    Icons.Rounded.Add, stringResource(Res.string.fold_subtitle_size_larger),
                    enabled = percent < SubtitleSizeMaxPercent,
                ) { setPercent(percent + StepPercent) }
            }
            SubtitleTextAction(stringResource(Res.string.compose_player_reset), onClick = { setPercent(100) }, enabled = percent != 100)
        }
    }
}

@Composable
private fun SizeStepButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).alpha(if (enabled) 1f else 0.42f).clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.08f)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}
