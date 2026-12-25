package com.nuvio.app.features.themestore

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.features.cloud.cloudLibraryDisplayArtworkUrl
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.shouldBlurContinueWatchingArtwork
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.player.bookPostureOrNull
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.continueWatchingItemKey

/** One row of Home, in the user's order. */
@Immutable
internal sealed interface SkinShelf {
    val key: String
    val title: String
}

/** A catalog: the titles Home shows of it, and [opensAll] if there are more behind it. */
internal class SkinTitles(
    override val key: String,
    val section: HomeCatalogSection,
    val items: List<MetaPreview>,
    val opensAll: Boolean,
) : SkinShelf {
    override val title get() = section.title
}

internal class SkinFolders(override val key: String, val collection: Collection) : SkinShelf {
    override val title get() = collection.title
}

/** What a skin's Home shows and does. HomeScreen builds it from the same state as the app's own Home. */
@Immutable
internal class SkinHomeState(
    val heroes: List<MetaPreview> = emptyList(),
    val resume: List<ContinueWatchingItem> = emptyList(),
    val upcoming: List<ContinueWatchingItem> = emptyList(),
    val shelves: List<SkinShelf> = emptyList(),
    val blurUnwatched: Boolean = false,
    val showRatings: Boolean = false,
    val animateGifs: Boolean = false,
    val watchedKeys: Set<String> = emptySet(),
    val fullyWatchedKeys: Set<String> = emptySet(),
    val onTitle: ((MetaPreview) -> Unit)? = null,
    val onTitleMenu: ((MetaPreview) -> Unit)? = null,
    val onResume: ((ContinueWatchingItem) -> Unit)? = null,
    val onResumeMenu: ((ContinueWatchingItem) -> Unit)? = null,
    val onFolder: ((collectionId: String, folderId: String) -> Unit)? = null,
    val onShelf: ((HomeCatalogSection) -> Unit)? = null,
)

/** The scroll position of a Home that is not one list; tapping the Home tab again calls [toTop]. */
internal class SkinHomeScroll(val list: LazyListState) {
    var toTop: suspend () -> Unit = { list.animateScrollToItem(0) }
}

/** How the screen is held, for a Home that puts something else on each half. */
internal enum class SkinPosture {
    Flat, Book, Tabletop;

    companion object {
        @Composable
        @ReadOnlyComposable
        fun current(): SkinPosture = when {
            LocalFold.current != null -> Tabletop
            bookPostureOrNull() != null -> Book
            else -> Flat
        }
    }
}

/** One square of the console skins, whatever it opens. [art] is null for the tile that opens the rest of a catalog. */
@Immutable
internal class SkinTile(
    val key: String,
    val title: String,
    val detail: String?,
    val about: String?,
    val art: String?,
    val fallbackArt: String? = null,
    val wideArt: String? = null,
    val blurred: Boolean = false,
    val progress: Float? = null,
    val opensAll: Boolean = false,
    val meta: MetaPreview? = null,
    val open: (() -> Unit)? = null,
    val menu: (() -> Unit)? = null,
)

/** A named run of tiles: a page set in Plaza, a tab in Handheld. */
@Immutable
internal class SkinTileGroup(val key: String, val title: String, val tiles: List<SkinTile>)

/** Everything on Home as tiles, what to resume first. */
internal fun SkinHomeState.tileGroups(resumeTitle: String, upcomingTitle: String, allTitle: String): List<SkinTileGroup> = buildList {
    if (resume.isNotEmpty()) add(SkinTileGroup("resume", resumeTitle, resume.map { tile(it) }))
    if (upcoming.isNotEmpty()) add(SkinTileGroup("upcoming", upcomingTitle, upcoming.map { tile(it) }))
    for (shelf in shelves) {
        val tiles = when (shelf) {
            is SkinTitles -> shelf.items.map { tile(it) } + listOfNotNull(
                onShelf?.takeIf { shelf.opensAll }?.let { open ->
                    SkinTile("all", allTitle, shelf.title, null, art = null, opensAll = true, open = { open(shelf.section) })
                },
            )
            is SkinFolders -> shelf.collection.folders.map { folder ->
                SkinTile(
                    key = folder.id,
                    title = folder.title,
                    detail = shelf.title,
                    about = null,
                    art = folder.coverImageUrl,
                    wideArt = folder.heroBackdropUrl,
                    open = onFolder?.let { { it(shelf.collection.id, folder.id) } },
                )
            }
        }
        if (tiles.isNotEmpty()) add(SkinTileGroup(shelf.key, shelf.title, tiles))
    }
}

internal fun SkinHomeState.tile(item: MetaPreview) = SkinTile(
    key = item.stableKey(),
    title = item.name,
    detail = item.factLine(),
    about = item.description,
    art = item.poster ?: item.banner,
    fallbackArt = item.rawPosterUrl,
    wideArt = item.banner ?: item.landscapePoster,
    meta = item,
    open = onTitle?.let { { it(item) } },
    menu = onTitleMenu?.let { { it(item) } },
)

private fun SkinHomeState.tile(item: ContinueWatchingItem): SkinTile {
    val art = item.skinArt(wide = false)
    return SkinTile(
        key = continueWatchingItemKey(item),
        title = item.title,
        detail = item.subtitle,
        about = item.pauseDescription.takeUnless { blurUnwatched },
        art = art,
        wideArt = item.skinArt(wide = true),
        blurred = item.shouldBlurContinueWatchingArtwork(blurUnwatched, true, art),
        progress = item.skinProgress(),
        open = onResume?.let { { it(item) } },
        menu = onResumeMenu?.let { { it(item) } },
    )
}

/** Year, first genres and running time, as far as they are known. */
internal fun MetaPreview.factLine(): String? =
    listOfNotNull(releaseInfo, genres.take(2).joinToString(", ").ifBlank { null }, runtime).joinToString("  ·  ").ifBlank { null }

/** The show's or film's art, not the episode's: a still from an episode can give it away. */
internal fun ContinueWatchingItem.skinArt(wide: Boolean): String? {
    val own = if (wide) listOf(background, poster) else listOf(poster, background)
    return cloudLibraryDisplayArtworkUrl((own + imageUrl).firstOrNull { !it.isNullOrBlank() })
}

internal fun ContinueWatchingItem.skinProgress(): Float? =
    (resumeProgressFraction ?: progressFraction).coerceIn(0f, 1f).takeIf { !isNextUp && it > 0f }
