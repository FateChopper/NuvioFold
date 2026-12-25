package com.nuvio.app.features.aisearch

import com.nuvio.app.core.poster.withCustomPosterUrls
import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.catalog.fetchCatalogPage
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.isUnreleased
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.search.supportsDiscover
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

private const val MAX_PAGES = 16
private const val PARALLEL_PAGES = 4
private const val PAGE_TIMEOUT_MS = 10_000L

/** What fits the phone's AI next to the instructions: it reads about 4,000 tokens, and a title takes about 45. */
private const val MAX_FRESH_TITLES = 40

private val word = Regex("""[\p{L}\p{N}]{4,}""")

/**
 * One catalog page to read titles from. The phone's AI only knows titles from before it was trained; these pages
 * are what tell it about newer ones.
 */
internal class FreshPage(
    val priority: Int,
    val load: suspend () -> List<MetaPreview>,
)

/** The pages of the user's add-ons most likely to hold new titles that suit [request]. */
internal fun freshPages(addons: List<ManagedAddon>, request: String, year: Int): List<FreshPage> =
    addons.enabledAddons().flatMap { addon ->
        val manifest = addon.manifest ?: return@flatMap emptyList()
        manifest.catalogs
            .filter { it.type in setOf("movie", "series", "anime") && it.supportsDiscover() }
            .flatMap { catalog ->
                catalog.freshGenres(request, year).map { (genre, priority) ->
                    FreshPage(priority) {
                        fetchCatalogPage(manifest.transportUrl, catalog.type, catalog.id, genre = genre)
                            .items.withCustomPosterUrls(searchPosterPattern())
                    }
                }
            }
    }.sortedBy(FreshPage::priority).take(MAX_PAGES)

/** The genre filters to read this catalog with, null for none, each with how promising it is (lowest first). */
internal fun AddonCatalog.freshGenres(request: String, year: Int): List<Pair<String?, Int>> {
    val genre = extra.firstOrNull { it.name == "genre" }
    val options = genre?.options.orEmpty()
    // Some catalogs, such as Cinemeta's "New", are filtered by year instead of by genre.
    val years = listOf(year, year - 1).map(Int::toString).filter(options::contains)
    if (years.isNotEmpty()) return years.map { it to 0 }
    val asked = options.filter { it.length > 2 && request.contains(it, ignoreCase = true) }.map { it to 1 }
    return if (genre?.isRequired == true) asked else asked + (null to 2)
}

/** Titles from this year and last that are out by [today], those sharing words with [request] first. */
internal suspend fun loadFreshTitles(pages: List<FreshPage>, request: String, today: String): List<MetaPreview> {
    val permits = Semaphore(PARALLEL_PAGES)
    val loaded = coroutineScope {
        pages.map { page ->
            async {
                permits.withPermit {
                    try {
                        withTimeoutOrNull(PAGE_TIMEOUT_MS) { page.load() }.orEmpty()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }
        }.awaitAll()
    }.map { items -> items.filter { it.isFresh(today) } }
    val asked = request.words()
    // One from each page in turn, so that a long first page doesn't push the others out.
    return (0 until (loaded.maxOfOrNull { it.size } ?: 0))
        .flatMap { index -> loaded.mapNotNull { it.getOrNull(index) } }
        .distinctBy { it.stableKey() }
        .sortedByDescending { item ->
            "${item.name} ${item.genres.joinToString(" ")} ${item.description.orEmpty()}".words().count(asked::contains)
        }
        .take(MAX_FRESH_TITLES)
}

private fun MetaPreview.isFresh(today: String): Boolean {
    val year = year() ?: return false
    return year in (today.year() - 1)..today.year() && !isUnreleased(today)
}

/** The year of an ISO date. */
internal fun String.year(): Int = take(4).toInt()

private fun String.words(): Set<String> = word.findAll(lowercase()).map { it.value }.toSet()
