package com.nuvio.app.foldable.glass

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.features.details.components.ImdbYellow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_rating_chip_description
import org.jetbrains.compose.resources.stringResource

private val ChipStyle = FoldGlassTokens.E1.copy(cornerRadius = NuvioTokens.Radius.full)

/** True where still glass must be opaque. A screen reads the policy once for all its chips: each read registers observers. */
internal val LocalFoldSolidGlass = staticCompositionLocalOf { false }

/** A poster's IMDb rating on a small still glass chip: never a blur per card. */
@Composable
internal fun FoldRatingChip(rating: String, modifier: Modifier = Modifier) {
    val description = stringResource(Res.string.fold_rating_chip_description, rating)
    Row(
        modifier = modifier
            .padding(NuvioTokens.Space.s6)
            .foldGlassPanel(ChipStyle, solid = LocalFoldSolidGlass.current)
            .padding(horizontal = NuvioTokens.Space.s8, vertical = NuvioTokens.Space.s2)
            .clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Star, null, Modifier.size(NuvioTokens.Space.s12), ImdbYellow)
        Text(rating, color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}
