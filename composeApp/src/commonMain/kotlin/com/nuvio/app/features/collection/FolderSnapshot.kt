package com.nuvio.app.features.collection

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import kotlinx.serialization.Serializable

/**
 * The last opened folder of a profile (N7): enough of each tab's first posters to draw the folder at once when it is
 * opened again, before the refresh that follows. One per profile, in memory and on disk.
 */
@Serializable
internal data class FolderSnapshot(
    val collectionId: String,
    val folderId: String,
    val selectedTabIndex: Int = 0,
    val tabs: List<FolderSnapshotTab> = emptyList(),
)

@Serializable
internal data class FolderSnapshotTab(
    val key: String,
    val items: List<FolderSnapshotItem>,
)

/** The fields a folder's poster grid and rows draw; the refresh brings back the rest. */
@Serializable
internal data class FolderSnapshotItem(
    val id: String,
    val type: String,
    val name: String,
    val poster: String? = null,
    val banner: String? = null,
    val logo: String? = null,
    val posterShape: String = PosterShape.Poster.name,
    val releaseInfo: String? = null,
    val imdbRating: String? = null,
    val landscapePoster: String? = null,
)

/** Posters kept per tab: a screenful or two, so the snapshot stays small. */
internal const val FolderSnapshotItemsPerTab = 60

/** A tab's identity across openings: its source, or "all" for the All tab. */
internal val FolderTab.snapshotKey: String
    get() = if (isAllTab) "all" else sourceKey ?: "$type:$catalogId:${genre.orEmpty()}"

/** This state as a snapshot, or null when there is nothing worth drawing again (no folder, or no posters yet). */
internal fun FolderDetailUiState.toSnapshot(collectionId: String): FolderSnapshot? {
    val folder = folder ?: return null
    if (tabs.none { it.items.isNotEmpty() }) return null
    return FolderSnapshot(
        collectionId = collectionId,
        folderId = folder.id,
        selectedTabIndex = selectedTabIndex,
        tabs = tabs.filter { it.items.isNotEmpty() }.map { tab ->
            FolderSnapshotTab(tab.snapshotKey, tab.items.take(FolderSnapshotItemsPerTab).map { it.toSnapshotItem() })
        },
    )
}

/**
 * These freshly built tabs with [snapshot]'s posters put back: a tab found in it shows its posters and is not
 * loading, while the refresh runs. A tab whose add-on is gone is emptied again when its error is set.
 */
internal fun List<FolderTab>.restoredFrom(snapshot: FolderSnapshot): List<FolderTab> {
    val saved = snapshot.tabs.associateBy { it.key }
    return map { tab ->
        val items = saved[tab.snapshotKey]?.items
        if (items.isNullOrEmpty()) {
            tab
        } else {
            tab.copy(items = items.map { it.toMetaPreview() }, isLoading = false)
        }
    }
}

private fun MetaPreview.toSnapshotItem() = FolderSnapshotItem(
    id = id,
    type = type,
    name = name,
    poster = poster,
    banner = banner,
    logo = logo,
    posterShape = posterShape.name,
    releaseInfo = releaseInfo,
    imdbRating = imdbRating,
    landscapePoster = landscapePoster,
)

private fun FolderSnapshotItem.toMetaPreview() = MetaPreview(
    id = id,
    type = type,
    name = name,
    poster = poster,
    banner = banner,
    logo = logo,
    posterShape = PosterShape.entries.firstOrNull { it.name == posterShape } ?: PosterShape.Poster,
    releaseInfo = releaseInfo,
    imdbRating = imdbRating,
    landscapePoster = landscapePoster,
)
