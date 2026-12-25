package com.nuvio.app.features.collection.builtin

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.NuvioBottomSheetDivider
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.SkeletonBlock
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.foldable.motion.FoldMotion
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import kotlin.random.Random

private val PosterHeight = 156.dp
private const val PosterRatio = 0.675f

/** What a folder's titles are doing: null while they load. */
private class Preview(val titles: List<MetaPreview>, val failed: Boolean = false)

/** Held-down tile: a look inside [folder], a random pick from it, and the tools to change its [collection]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CollectionPeekSheet(
    collection: Collection,
    folder: CollectionFolder,
    onDismiss: () -> Unit,
    onOpenFolder: () -> Unit,
    onOpenTitle: ((MetaPreview) -> Unit)?,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val links = LocalCollectionLinks.current
    var arranging by remember { mutableStateOf(false) }

    fun close(then: () -> Unit = {}) {
        scope.launch {
            dismissNuvioBottomSheet(sheetState, onDismiss)
            then()
        }
    }

    NuvioModalBottomSheet(onDismissRequest = { close() }, sheetState = sheetState) {
        AnimatedContent(
            targetState = arranging,
            transitionSpec = { fadeIn(FoldMotion.fade()) togetherWith fadeOut(FoldMotion.fade()) },
        ) { arrange ->
            if (arrange) {
                ArrangeTiles(collection, onDone = { close() })
            } else {
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s8)),
                ) {
                    PeekHeader(collection, folder)
                    PeekTitles(folder, onOpenTitle?.let { open -> { title -> close { open(title) } } })
                    NuvioBottomSheetDivider()
                    NuvioBottomSheetActionRow(
                        icon = Icons.Rounded.Folder,
                        title = stringResource(Res.string.collection_open, folder.title),
                        onClick = { close(onOpenFolder) },
                    )
                    if (collection.folders.size > 1) {
                        NuvioBottomSheetActionRow(
                            icon = Icons.Rounded.OpenWith,
                            title = stringResource(Res.string.collection_arrange),
                            onClick = { arranging = true },
                        )
                    }
                    if (links != null) {
                        NuvioBottomSheetActionRow(
                            icon = Icons.Rounded.Edit,
                            title = stringResource(Res.string.collection_edit),
                            onClick = { close { links.edit(collection.id) } },
                        )
                    }
                    NuvioBottomSheetActionRow(
                        icon = Icons.Rounded.VisibilityOff,
                        title = stringResource(Res.string.collection_hide),
                        onClick = { close { HomeCatalogSettingsRepository.setEnabled("collection_${collection.id}", false) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun PeekHeader(collection: Collection, folder: CollectionFolder) {
    Column(Modifier.padding(horizontal = MaterialTheme.nuvio.spacing.screenHorizontal, vertical = 12.dp)) {
        Text(
            collection.title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            folder.title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The folder's posters in a strip, and the button that spins it and stops on one of them. */
@Composable
private fun PeekTitles(folder: CollectionFolder, onOpenTitle: ((MetaPreview) -> Unit)?) {
    val edge = MaterialTheme.nuvio.spacing.screenHorizontal
    if (folder.resolvedSources.isEmpty()) {
        CollectionNeedsSource(Modifier.padding(horizontal = edge).padding(bottom = 12.dp))
        return
    }
    val preview by produceState<Preview?>(null, folder.id, folder.resolvedSources) {
        value = loadFolderPreview(folder).let { titles -> Preview(titles.orEmpty(), failed = titles == null) }
    }
    val titles = preview?.titles.orEmpty()
    val strip = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var picked by remember(titles) { mutableIntStateOf(-1) }
    var spinning by remember(titles) { mutableStateOf(false) }

    fun spin() {
        if (spinning || titles.isEmpty()) return
        scope.launch {
            spinning = true
            try {
                val next = nextPick(titles.size, picked)
                picked = -1
                strip.spinTo(next)
                picked = next
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            } finally {
                spinning = false
            }
        }
    }

    Column(Modifier.padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.fillMaxWidth().height(PosterHeight + 16.dp), contentAlignment = Alignment.CenterStart) {
            when {
                preview == null -> Row(Modifier.padding(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    repeat(3) { SkeletonBlock(width = PosterHeight * PosterRatio, height = PosterHeight, cornerRadius = 12.dp) }
                }
                titles.isEmpty() -> Text(
                    stringResource(if (preview?.failed == true) Res.string.collection_preview_failed else Res.string.collection_preview_empty),
                    Modifier.padding(horizontal = edge),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyRow(
                    state = strip,
                    contentPadding = PaddingValues(horizontal = edge, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(titles) { index, title ->
                        PeekPoster(
                            title = title,
                            emphasis = if (picked < 0) null else index == picked,
                            onClick = onOpenTitle?.let { open -> { open(title) } },
                        )
                    }
                }
            }
        }
        if (titles.size > 1 && onOpenTitle != null) {
            val choice = titles.getOrNull(picked)
            Row(
                Modifier.padding(horizontal = edge),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NuvioPrimaryButton(
                    text = if (choice == null) stringResource(Res.string.collection_surprise) else stringResource(Res.string.collection_open, choice.name),
                    modifier = Modifier.weight(1f),
                    onClick = { if (choice == null) spin() else onOpenTitle(choice) },
                )
                if (choice != null) {
                    Box(
                        Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.nuvio.colors.surfaceCard).clickable { spin() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Casino, stringResource(Res.string.collection_surprise_again), tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
private fun PeekPoster(title: MetaPreview, emphasis: Boolean?, onClick: (() -> Unit)?) {
    val scale by animateFloatAsState(if (emphasis == true) 1.08f else 1f, FoldMotion.lively())
    val alpha by animateFloatAsState(if (emphasis == false) 0.4f else 1f, FoldMotion.fade())
    Box(
        Modifier
            .fillMaxHeight()
            .aspectRatio(PosterRatio)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title.name,
            Modifier.padding(8.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        AsyncImage(title.poster, title.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** A random place among [count] that isn't [current]. */
internal fun nextPick(count: Int, current: Int, random: Random = Random): Int {
    if (count < 2 || current !in 0 until count) return random.nextInt(count)
    return (current + 1 + random.nextInt(count - 1)) % count
}

/** Runs along the strip and stops with [index] in the middle. */
private suspend fun LazyListState.spinTo(index: Int) {
    animateScrollToItem(index)
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val middle = (info.viewportSize.width - item.size) / 2 - info.beforeContentPadding
    animateScrollToItem(index, -middle)
}

/** The collection's tiles in a grid to drag about, or take out. Nothing is saved until Done. */
@Composable
private fun ArrangeTiles(collection: Collection, onDone: () -> Unit) {
    var folders by remember { mutableStateOf(collection.folders) }
    val haptics = LocalHapticFeedback.current
    val grid = rememberLazyGridState()
    val reorder = rememberReorderableLazyGridState(grid) { from, to ->
        folders = folders.moved(from.index, to.index)
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val earlier = stringResource(Res.string.collection_move_earlier)
    val later = stringResource(Res.string.collection_move_later)

    Column(Modifier.padding(bottom = nuvioSafeBottomPadding(16.dp))) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text(collection.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                stringResource(Res.string.collection_arrange_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(100.dp),
            state = grid,
            modifier = Modifier.weight(1f, fill = false).heightIn(max = 460.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(folders, key = { it.id }) { folder ->
                ReorderableItem(reorder, key = folder.id) { dragging ->
                    val lift by animateFloatAsState(if (dragging) 1.08f else 1f, FoldMotion.lively())
                    val index = folders.indexOf(folder)
                    ArrangeTile(
                        folder = folder,
                        onRemove = { folders = folders - folder }.takeIf { folders.size > 1 },
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = lift
                                scaleY = lift
                            }
                            .longPressDraggableHandle(
                                onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                            )
                            .semantics {
                                customActions = listOf(
                                    CustomAccessibilityAction(earlier) { (index > 0).also { if (it) folders = folders.moved(index, index - 1) } },
                                    CustomAccessibilityAction(later) {
                                        (index < folders.lastIndex).also { if (it) folders = folders.moved(index, index + 1) }
                                    },
                                )
                            },
                    )
                }
            }
        }
        NuvioPrimaryButton(
            text = stringResource(Res.string.action_done),
            modifier = Modifier.padding(horizontal = 20.dp).padding(top = 14.dp),
            onClick = {
                if (folders != collection.folders) CollectionRepository.updateCollection(collection.copy(folders = folders))
                onDone()
            },
        )
    }
}

@Composable
private fun ArrangeTile(folder: CollectionFolder, onRemove: (() -> Unit)?, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp))) {
        FolderCover(folder, Modifier.fillMaxSize(), showTitle = true)
        if (onRemove != null) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(40.dp)
                    .clickable(onClick = onRemove)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.6f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Close,
                    stringResource(Res.string.collection_remove_tile, folder.title),
                    Modifier.size(16.dp),
                    tint = Color.White,
                )
            }
        }
    }
}

internal fun <T> List<T>.moved(from: Int, to: Int): List<T> =
    if (from !in indices || to !in indices) this else toMutableList().apply { add(to, removeAt(from)) }
