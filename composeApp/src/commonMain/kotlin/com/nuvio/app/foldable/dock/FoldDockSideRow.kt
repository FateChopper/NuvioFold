package com.nuvio.app.foldable.dock

import androidx.compose.runtime.Composable
import com.nuvio.app.FoldOptions
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.features.settings.SettingsChipRow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_dock_bottom
import nuvio.composeapp.generated.resources.fold_dock_left
import nuvio.composeapp.generated.resources.fold_dock_right
import nuvio.composeapp.generated.resources.fold_dock_side
import nuvio.composeapp.generated.resources.fold_dock_side_description
import org.jetbrains.compose.resources.stringResource

/** Settings → Appearance → "Dock when unfolded". On an open fold the dock moves as soon as a chip is tapped. */
@Composable
internal fun FoldDockSideRow(isTablet: Boolean) {
    SettingsChipRow(
        title = stringResource(Res.string.fold_dock_side),
        description = stringResource(Res.string.fold_dock_side_description),
        isTablet = isTablet,
    ) {
        FoldDockSide.entries.forEach { side ->
            Chip(
                label = stringResource(
                    when (side) {
                        FoldDockSide.Right -> Res.string.fold_dock_right
                        FoldDockSide.Left -> Res.string.fold_dock_left
                        FoldDockSide.Bottom -> Res.string.fold_dock_bottom
                    },
                ),
                selected = FoldOptions.dockSide == side,
                onClick = {
                    FoldOptions.chooseDockSide(side)
                    FoldOptions.finishAskingForHand()
                },
            )
        }
    }
}
