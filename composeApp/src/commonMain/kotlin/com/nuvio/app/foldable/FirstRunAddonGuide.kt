package com.nuvio.app.foldable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.features.home.components.HomeEmptyStateCard
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_home_addon_guide_message
import nuvio.composeapp.generated.resources.fold_home_addon_guide_title
import nuvio.composeapp.generated.resources.fold_home_open_addons
import org.jetbrains.compose.resources.stringResource

/** How far the card and the guide each keep from a vertical hinge in book. */
private val HingeGap = 16.dp

/**
 * Home's "No content sources" state (#28 part 1): the upstream empty card plus a guide (what an addon is, "Open Addons").
 * In book (a bent vertical hinge), the card sits in the start pane and the guide in the end pane, each ≥ 16 dp clear of
 * the hinge; elsewhere, flat inner screens included, the guide sits below the card. With [onOpenAddons] null only the card is shown (rule 7). Ships no addon name or URL.
 */
@Composable
internal fun FoldNoSourcesEmptyState(
    title: String,
    message: String,
    onOpenAddons: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    when {
        onOpenAddons == null -> HomeEmptyStateCard(title, message, modifier.endBeforeVerticalHinge(HingeGap))
        inBook() -> BoxWithConstraints(modifier) {
            HingeSplit(
                start = { HomeEmptyStateCard(title, message, Modifier.padding(end = HingeGap)) },
                end = { AddonGuide(onOpenAddons, Modifier.padding(start = HingeGap)) },
                fallbackStartWidth = maxWidth / 2,
            )
        }
        else -> Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            HomeEmptyStateCard(title, message)
            AddonGuide(onOpenAddons)
        }
    }
}

@Composable
@ReadOnlyComposable
private fun inBook(): Boolean =
    LocalFoldPosture.current?.let { it.isHalfOpened && it.orientation == FoldPosture.Orientation.Vertical } == true

/** What an addon is, and the way to the Addons screen where the user picks and adds them. */
@Composable
private fun AddonGuide(onOpenAddons: () -> Unit, modifier: Modifier = Modifier) {
    NuvioSurfaceCard(modifier) {
        Text(
            text = stringResource(Res.string.fold_home_addon_guide_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(Res.string.fold_home_addon_guide_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        NuvioPrimaryButton(text = stringResource(Res.string.fold_home_open_addons), onClick = onOpenAddons)
    }
}
