package com.nuvio.app.foldable

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.nuvio.app.features.player.SubtitleStyleSection
import com.nuvio.app.features.player.SubtitleStyleStepper
import com.nuvio.app.features.player.SubtitleTextAction
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_reset
import nuvio.composeapp.generated.resources.fold_subtitle_size_cover
import nuvio.composeapp.generated.resources.fold_subtitle_size_inner
import nuvio.composeapp.generated.resources.fold_subtitle_size_on_screen
import nuvio.composeapp.generated.resources.fold_subtitle_size_pip
import nuvio.composeapp.generated.resources.fold_subtitle_size_tabletop
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal const val SubtitleSizeControlTag = "subtitle-size-control"

private const val StepPercent = 10

/**
 * "Size on this screen (Cover)" with − / 100% / + in 10 % steps and Reset: the subtitle size multiplier that
 * [SubtitleSizeByClass] keeps for this window's [SubtitleSizeClass], so the cover and the inner screen differ.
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
            SubtitleStyleStepper(
                value = "$percent%",
                onDecrease = { setPercent(percent - StepPercent) },
                onIncrease = { setPercent(percent + StepPercent) },
            )
            SubtitleTextAction(stringResource(Res.string.compose_player_reset), onClick = { setPercent(100) }, enabled = percent != 100)
        }
    }
}
