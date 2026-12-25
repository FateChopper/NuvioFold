package com.nuvio.app.features.collection.builtin

import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.catalog.fetchCatalogPage
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.collection.CollectionSource
import com.nuvio.app.features.collection.TmdbCollectionSourceResolver
import com.nuvio.app.features.collection.findCollectionCatalog
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.filterReleasedItems
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.trakt.TraktPublicListSourceResolver
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

private const val MaxSources = 3
private const val MaxTitles = 40

/** The first titles of [folder], taken in turn from its first sources. Null when none of them answered. */
internal suspend fun loadFolderPreview(folder: CollectionFolder): List<MetaPreview>? = coroutineScope {
    val lists = folder.resolvedSources.take(MaxSources).map { source ->
        async {
            try {
                source.firstPage()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }.awaitAll().filterNotNull()
    if (lists.isEmpty()) return@coroutineScope null
    val titles = lists.interleaved().distinctBy { it.stableKey() }
    val hideUnreleased = HomeCatalogSettingsRepository.snapshot().hideUnreleasedContent
    (if (hideUnreleased) titles.filterReleasedItems(CurrentDateProvider.todayIsoDate()) else titles).take(MaxTitles)
}

private suspend fun CollectionSource.firstPage(): List<MetaPreview>? = when {
    isTmdb -> TmdbCollectionSourceResolver.resolve(source = this, page = 1).items
    isTrakt -> TraktPublicListSourceResolver.resolve(source = this, page = 1).items
    else -> {
        val catalog = addonCatalogSource()
        val addon = catalog?.let { AddonRepository.uiState.value.addons.findCollectionCatalog(it)?.addon }
        if (addon == null) {
            null
        } else {
            fetchCatalogPage(addon.manifestUrl, catalog.type, catalog.catalogId, genre = catalog.genre, maxItems = MaxTitles).items
        }
    }
}

/** One from each list in turn: a, x, b, y, c. */
internal fun <T> List<List<T>>.interleaved(): List<T> =
    (0 until (maxOfOrNull { it.size } ?: 0)).flatMap { index -> mapNotNull { it.getOrNull(index) } }
