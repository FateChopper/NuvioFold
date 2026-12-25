package com.nuvio.app.foldable.glass

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.settings.SettingsChipRow
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsSwitchRow
import com.nuvio.app.features.themestore.LocalSkin
import nuvio.composeapp.generated.resources.theme_store_no_glass
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_glass_calm
import nuvio.composeapp.generated.resources.fold_glass_calm_description
import nuvio.composeapp.generated.resources.fold_glass_effect
import nuvio.composeapp.generated.resources.fold_glass_effect_description
import nuvio.composeapp.generated.resources.fold_glass_frosted
import nuvio.composeapp.generated.resources.fold_glass_frosted_footer
import nuvio.composeapp.generated.resources.fold_glass_liquid
import nuvio.composeapp.generated.resources.fold_glass_liquid_footer
import nuvio.composeapp.generated.resources.fold_glass_solid
import nuvio.composeapp.generated.resources.fold_glass_solid_footer
import nuvio.composeapp.generated.resources.fold_glass_system_footer
import org.jetbrains.compose.resources.stringResource

/**
 * Settings → Look: "Glass effect" (Liquid / Frosted / Solid) and "Calm glass while scrolling".
 * A segmented control rather than a sheet: the choice is short, and the effect of a tap shows at once on the rail or bar.
 * While the system reduces transparency it stays tappable (the choice is saved for later), but Solid shows as selected.
 */
@Composable
internal fun FoldGlassSettingsRows(isTablet: Boolean) {
    val skin = LocalSkin.current.skin
    if (!skin.glass) {
        SettingsChipRow(
            title = stringResource(Res.string.fold_glass_effect),
            description = stringResource(Res.string.theme_store_no_glass, skin.name),
            isTablet = isTablet,
        ) {}
        return
    }
    val preference by FoldGlassSettings.preference.collectAsStateWithLifecycle()
    val reducedBySystem = rememberFoldGlassReducedBySystem()
    val effective = if (reducedBySystem) FoldGlassPreference.Solid else preference
    SettingsChipRow(
        title = stringResource(Res.string.fold_glass_effect),
        description = stringResource(Res.string.fold_glass_effect_description),
        isTablet = isTablet,
        footer = stringResource(
            when {
                reducedBySystem -> Res.string.fold_glass_system_footer
                effective == FoldGlassPreference.Liquid -> Res.string.fold_glass_liquid_footer
                effective == FoldGlassPreference.Frosted -> Res.string.fold_glass_frosted_footer
                else -> Res.string.fold_glass_solid_footer
            },
        ),
    ) {
        GlassSegments(effective)
    }
    SettingsGroupDivider(isTablet)
    val calm by FoldGlassSettings.calmWhileScrolling.collectAsStateWithLifecycle()
    SettingsSwitchRow(
        title = stringResource(Res.string.fold_glass_calm),
        description = stringResource(Res.string.fold_glass_calm_description),
        checked = calm,
        enabled = effective == FoldGlassPreference.Liquid && foldGlassSdkInt() >= FoldGlassLensSdk,
        isTablet = isTablet,
        onCheckedChange = FoldGlassSettings::setCalmWhileScrolling,
    )
}

@Composable
private fun GlassSegments(selected: FoldGlassPreference) {
    val solid = selected == FoldGlassPreference.Solid
    BoxWithConstraints(Modifier.widthIn(max = 360.dp)) {
        // Beside a dock the row can be too narrow for the mark and the whole word; the pill marks the choice by itself.
        val roomForCheck = maxWidth >= 290.dp
        Row(Modifier.fillMaxWidth().foldGlassPanel(FoldGlassTokens.E2, solid).padding(4.dp).selectableGroup()) {
            FoldGlassPreference.entries.forEach { option ->
                val chosen = option == selected
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .then(if (chosen) Modifier.foldGlassPanel(FoldGlassTokens.Pill, solid, alpha = 0f) else Modifier.clip(CircleShape))
                        .selectable(chosen, role = Role.RadioButton) { FoldGlassSettings.setPreference(option) }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (chosen && roomForCheck) Icon(Icons.Rounded.Check, null, Modifier.padding(end = 6.dp).size(16.dp), Color.White)
                    Text(
                        text = stringResource(
                            when (option) {
                                FoldGlassPreference.Liquid -> Res.string.fold_glass_liquid
                                FoldGlassPreference.Frosted -> Res.string.fold_glass_frosted
                                FoldGlassPreference.Solid -> Res.string.fold_glass_solid
                            },
                        ),
                        color = if (chosen) Color.White else Color.White.copy(alpha = FoldGlassTokens.SecondaryContentAlpha),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
