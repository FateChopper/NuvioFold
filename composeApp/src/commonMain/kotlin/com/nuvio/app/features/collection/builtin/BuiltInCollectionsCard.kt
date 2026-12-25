package com.nuvio.app.features.collection.builtin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Every built-in collection, with a switch that puts it on Home. One that was changed is listed with the person's own. */
@Composable
internal fun BuiltInCollectionsCard(collections: List<Collection>, own: List<Collection>, onEdit: (String) -> Unit) {
    val homeSettings by remember {
        HomeCatalogSettingsRepository.snapshot()
        HomeCatalogSettingsRepository.uiState
    }.collectAsState()
    LaunchedEffect(collections) { HomeCatalogSettingsRepository.syncCollections(collections) }
    val shown = BuiltInCatalog.filter { builtIn -> own.none { it.id == builtIn.id } && (builtIn.season == null || collections.any { it.id == builtIn.id }) }
    if (shown.isEmpty()) return
    NuvioSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            shown.forEach { builtIn ->
                val collection = collections.firstOrNull { it.id == builtIn.id }
                val key = "collection_${builtIn.id}"
                BuiltInRow(
                    builtIn = builtIn,
                    collection = collection,
                    onHome = homeSettings.items.firstOrNull { it.key == key }?.enabled ?: true,
                    onHomeChange = { HomeCatalogSettingsRepository.setEnabled(key, it) },
                    onEdit = { onEdit(builtIn.id) },
                )
            }
        }
    }
}

@Composable
private fun BuiltInRow(
    builtIn: BuiltInCollection,
    collection: Collection?,
    onHome: Boolean,
    onHomeChange: (Boolean) -> Unit,
    onEdit: () -> Unit,
) {
    val title = stringResource(builtIn.title)
    val filled = collection != null && !collection.isWaitingForSources()
    val switchLabel = stringResource(Res.string.collection_builtin_on_home, title)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CoverStack(builtIn)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                when {
                    filled -> stringResource(Res.string.collections_folder_count, collection.folders.size)
                    builtIn.needsTmdb -> stringResource(Res.string.collection_needs_tmdb)
                    else -> stringResource(Res.string.collection_needs_any)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (filled) {
            IconButton(onEdit) {
                Icon(Icons.Rounded.Edit, stringResource(Res.string.collection_edit), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Switch(onHome, onHomeChange, Modifier.semantics { contentDescription = switchLabel })
        }
    }
}

/** The first three covers, fanned like cards. */
@Composable
private fun CoverStack(builtIn: BuiltInCollection) {
    Box(Modifier.width(66.dp).height(54.dp)) {
        builtIn.folders.take(3).withIndex().reversed().forEach { (index, folder) ->
            FolderArts[folder.id]?.let { art ->
                BuiltInFolderCover(
                    art = art,
                    title = null,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = (index * 13).dp)
                        .size(width = 38.dp, height = (54 - index * 7).dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
            }
        }
    }
}
