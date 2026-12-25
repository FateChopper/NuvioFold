package com.nuvio.app.features.collection.builtin

import com.nuvio.app.features.addons.AddonBehaviorHints
import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonExtraProperty
import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.collection.CollectionSource
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BuiltInCollectionsTest {
    private val labels = BuiltInLabels("Movies", "Series", { "Best of $it" }) { it.key }

    @Test
    fun `every built-in folder has its own id and a cover`() {
        val ids = BuiltInCatalog.flatMap { it.folders }.map { it.id }
        assertEquals(ids.distinct(), ids)
        assertEquals(emptyList(), ids.filter { it !in FolderArts })
        assertEquals(emptySet(), FolderArts.keys - ids.toSet())
    }

    @Test
    fun `an addon with genres fills genres and moods`() {
        val built = build(genreAddon("Action", "Science Fiction", "Comedy"))

        assertEquals(listOf("genres", "moods"), built.names() - "trending") // which waits
        val genres = built.collections.first { it.id.endsWith("genres") }.folders
        assertEquals(listOf("genre-action", "genre-comedy", "genre-scifi"), genres.map { it.id })
        // The addon is asked with the name it uses itself.
        assertEquals("Science Fiction", genres.last().resolvedSources.single().genre)
        assertEquals("genres.test", genres.last().resolvedSources.single().addonId)
    }

    @Test
    fun `a genre is asked for once per type when an addon answers to several of its names`() {
        val scifi = build(genreAddon("Sci-Fi", "Science Fiction")).sources.getValue("genre-scifi")
        assertEquals(listOf("Sci-Fi"), scifi.map { it.genre })
    }

    @Test
    fun `a TMDB key fills every collection`() {
        val built = build(hasTmdbKey = true)

        assertEquals(listOf("trending", "genres", "moods", "decades", "studios", "franchises"), built.names())
        assertEquals(BuiltInCatalog.filter { it.season == null }.map { it.folders.size }, built.collections.map { it.folders.size })
        assertTrue(built.sources.values.flatten().all { it.isTmdb })
    }

    @Test
    fun `genres stay with the addon when there is a TMDB key too`() {
        val built = build(genreAddon("Action"), hasTmdbKey = true)
        assertTrue(built.sources.getValue("genre-action").none { it.isTmdb })
        assertTrue(built.sources.getValue("genre-comedy").all { it.isTmdb })
        assertTrue(built.sources.getValue("mood-edge").all { it.isTmdb })
    }

    @Test
    fun `with nothing to fill them the ones addons could fill wait and the rest are left out`() {
        val built = build()
        assertEquals(listOf("trending", "genres", "moods"), built.names())
        assertTrue(built.collections.all { it.isWaitingForSources() })
        assertEquals(16, built.collections[1].folders.size)
    }

    @Test
    fun `adult disabled and search-only addons are not used`() {
        val search = AddonCatalog("movie", "s", "S", listOf(genreExtra("Action"), AddonExtraProperty("search", isRequired = true)))
        listOf(
            genreAddon("Action", adult = true),
            genreAddon("Action").copy(enabled = false),
            addon(listOf(search)),
        ).forEach { assertTrue(build(it).sources.isEmpty(), "$it") }
    }

    @Test
    fun `an own version hides the built-in one and keeps its place`() {
        val mine = Collection("nuvio-builtin-genres", "Mine", folders = listOf(CollectionFolder("genre-comedy", "Laughs")))
        val shown = listOf(mine, Collection("c1", "Weekend")).withBuiltIns(build(hasTmdbKey = true))

        assertEquals(listOf("nuvio-builtin-genres", "c1"), shown.take(2).map { it.id })
        assertEquals(1, shown.count { it.id == mine.id })
        // It was arranged before anything could fill it, and has titles now.
        assertEquals("Laughs", shown[0].folders.single().title)
        assertTrue(shown[0].folders.single().resolvedSources.isNotEmpty())
    }

    @Test
    fun `new built-in rows go below the first two and after each other`() {
        val genres = "collection_nuvio-builtin-genres"
        val studios = "collection_nuvio-builtin-studios"
        assertEquals(listOf("a", "b", genres, "c"), placeNewBuiltIns(listOf("a", "b", "c", genres), listOf(genres)))
        assertEquals(listOf(genres, studios, "a", "b"), placeNewBuiltIns(listOf(genres, "a", "b", studios), listOf(studios)))
        assertEquals(listOf(genres), placeNewBuiltIns(listOf(genres), listOf(genres)))
    }

    @Test
    fun `a seasonal row goes right after what is trending`() {
        val trending = "collection_nuvio-builtin-trending"
        val genres = "collection_nuvio-builtin-genres"
        val christmas = "collection_nuvio-builtin-season-christmas"
        assertEquals(listOf("a", trending, christmas, genres, "b"), placeNewBuiltIns(listOf("a", trending, genres, "b", christmas), listOf(christmas)))
        assertEquals(listOf("a", "b", trending, christmas, genres), placeNewBuiltIns(listOf("a", "b"), listOf(trending, christmas, genres)))
    }

    @Test
    fun `each season has its own days and never shares them`() {
        val seasons = { day: String -> build(day = day).names().filter { it.startsWith("season-") }.map { it.removePrefix("season-") } }
        assertEquals(listOf("christmas"), seasons("2026-12-24"))
        assertEquals(listOf("christmas"), seasons("2026-12-31"))
        assertEquals(listOf("awards"), seasons("2027-01-01"))
        assertEquals(listOf("valentine"), seasons("2027-02-14"))
        assertEquals(listOf("awards"), seasons("2027-02-15"))
        assertEquals(emptyList(), seasons("2027-04-20"))
        assertEquals(listOf("blockbusters"), seasons("2027-07-04"))
        assertEquals(listOf("halloween"), seasons("2027-10-31"))
    }

    @Test
    fun `new and coming soon move with the day`() {
        val sources = build(hasTmdbKey = true, day = "2026-12-24").sources
        val new = sources.getValue("trending-new-movies").single().filters!!
        assertEquals("2026-10-25" to "2026-12-24", new.releaseDateGte to new.releaseDateLte)
        val soon = sources.getValue("trending-soon").first().filters!!
        assertEquals("2026-12-25" to "2027-04-23", soon.releaseDateGte to soon.releaseDateLte)
        assertEquals("TRENDING", sources.getValue("trending-movies").single().tmdbSourceType)
        assertTrue("trending-soon" !in build(hasTmdbKey = true, hideUnreleased = true).sources)
    }

    @Test
    fun `the best of the year waits until spring to change year`() {
        val best = { day: String -> build(hasTmdbKey = true, day = day).collections.first().folders.last().title }
        assertEquals("Best of 2026", best("2026-12-24"))
        assertEquals("Best of 2026", best("2027-03-15"))
        assertEquals("Best of 2027", best("2027-04-01"))
    }

    @Test
    fun `without a key an addon's popular and new catalogs are what is trending`() {
        val built = build(
            addon(
                listOf(
                    AddonCatalog("movie", "top", "Popular"),
                    AddonCatalog("movie", "year", "New", listOf(AddonExtraProperty("genre", isRequired = true, options = listOf("2026", "2025")))),
                    AddonCatalog("series", "topless", "Stop"),
                ),
            ),
        )
        val folders = built.collections.first { it.id == TrendingCollectionId }.folders
        assertEquals(listOf("trending-movies", "trending-new-movies"), folders.map { it.id })
        assertEquals("top" to null, folders[0].resolvedSources.single().let { it.catalogId to it.genre })
        assertEquals("year" to "2026", folders[1].resolvedSources.single().let { it.catalogId to it.genre })
    }

    @Test
    fun `seasonal keywords are used once TMDB has named them`() {
        val known = build(hasTmdbKey = true, day = "2026-12-24", keywords = mapOf("christmas" to 7))
        assertEquals("7", known.sources.getValue("season-christmas-movies").single().filters?.withKeywords)
        assertTrue("season-christmas-movies" !in build(hasTmdbKey = true, day = "2026-12-24").sources)
    }

    @Test
    fun `trending genres and franchises move to the front and are marked`() {
        val trending = List(4) { TrendingTitle("Scare $it", isSeries = false, genreIds = setOf(27)) } +
            List(3) { TrendingTitle("Trail $it", isSeries = false, genreNames = setOf("Western")) } +
            TrendingTitle("Avengers: Next", isSeries = false) + TrendingTitle("Alienated", isSeries = false)
        val built = build(hasTmdbKey = true, trending = trending)

        val genres = built.collections.first { it.id.endsWith("genres") }.folders.map { it.id }
        assertEquals(listOf("genre-horror", "genre-western", "genre-action"), genres.take(3))
        assertEquals("franchise-86311", built.collections.first { it.id.endsWith("franchises") }.folders.first().id)
        assertEquals(setOf("genre-horror", "genre-western", "franchise-86311"), built.hot)
    }

    @Test
    fun `an own version keeps its tiles but its new titles stay new`() {
        val saved = build(hasTmdbKey = true, day = "2026-06-01").collections.first()
        val mine = saved.copy(folders = saved.folders.reversed().map { if (it.id == "trending-movies") it.copy(sources = emptyList<CollectionSource>() + it.sources + it.sources) else it })
        val now = build(hasTmdbKey = true, day = "2026-12-24")
        val shown = listOf(mine).withBuiltIns(now).first()

        assertEquals(mine.folders.map { it.id }, shown.folders.map { it.id })
        assertEquals(now.sources["trending-new-movies"], shown.folders.first { it.id == "trending-new-movies" }.sources)
        // A folder whose sources they changed stays as they left it, and so does the year they saved.
        assertEquals(2, shown.folders.first { it.id == "trending-movies" }.sources.size)
        assertEquals(mine.folders.first(), shown.folders.first())
    }

    @Test
    fun `surprise me never repeats itself`() {
        val random = Random(4)
        var current = -1
        repeat(200) {
            val next = nextPick(5, current, random)
            assertTrue(next in 0..4)
            assertNotEquals(current, next)
            current = next
        }
        assertEquals(0, nextPick(1, 0, random))
    }

    @Test
    fun `titles from several sources take turns and tiles move`() {
        assertEquals(listOf("a", "x", "b", "c"), listOf(listOf("a", "b", "c"), listOf("x")).interleaved())
        assertEquals(emptyList(), emptyList<List<String>>().interleaved())
        assertEquals(listOf(2, 3, 1), listOf(1, 2, 3).moved(0, 2))
        assertEquals(listOf(1, 2), listOf(1, 2).moved(0, 5))
    }

    /** On a day without a season unless [day] is given. */
    private fun build(
        vararg addons: ManagedAddon,
        hasTmdbKey: Boolean = false,
        day: String = "2026-11-10",
        hideUnreleased: Boolean = false,
        trending: List<TrendingTitle> = emptyList(),
        keywords: Map<String, Int> = emptyMap(),
    ) = buildBuiltInCollections(addons.toList(), hasTmdbKey, labels, BuiltInMoment(day, trending, keywords, hideUnreleased))

    private fun BuiltInCollections.names() = collections.map { it.id.removePrefix("nuvio-builtin-") }

    private fun genreExtra(vararg genres: String) = AddonExtraProperty("genre", options = genres.toList())

    private fun genreAddon(vararg genres: String, adult: Boolean = false) =
        addon(listOf(AddonCatalog("movie", "all", "All", listOf(genreExtra(*genres)))), adult)

    private fun addon(catalogs: List<AddonCatalog>, adult: Boolean = false) = ManagedAddon(
        manifestUrl = "https://example.com/manifest.json",
        manifest = AddonManifest(
            id = "genres.test", name = "Genres", description = "", version = "1", resources = emptyList(), types = listOf("movie"),
            catalogs = catalogs, behaviorHints = AddonBehaviorHints(adult = adult), transportUrl = "https://example.com",
        ),
    )
}
