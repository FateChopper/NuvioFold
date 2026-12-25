package com.nuvio.app.features.collection.builtin

import com.nuvio.app.core.time.isoDateFromEpochDay
import com.nuvio.app.core.time.isoEpochDay
import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.addons.requiredExtraNames
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.collection.CollectionSource
import com.nuvio.app.features.collection.TmdbCollectionFilters
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.collection.TmdbCollectionSort
import com.nuvio.app.features.collection.TmdbCollectionSourceType
import com.nuvio.app.features.collection.TmdbTrendingSourceType
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource

private const val IdPrefix = "nuvio-builtin-"

/** Where a built-in folder's titles come from. */
internal sealed interface BuiltInQuery {
    /** Addon catalogs for each genre in [names], or TMDB's own genre ids for movies and series. */
    data class Genres(
        val names: List<String>,
        val tmdbMovie: String,
        val tmdbSeries: String? = null,
        val minVotes: Int? = null,
        val preferTmdb: Boolean = false,
    ) : BuiltInQuery

    /** What [chart] holds today: the dates in it move by themselves. */
    data class Live(val chart: BuiltInChart) : BuiltInQuery

    /** TMDB titles about [keyword], in [genres], or both, from before the year [before]. */
    data class Discover(val keyword: String? = null, val genres: String? = null, val before: Int? = null) : BuiltInQuery

    data class Years(val from: Int?, val to: Int) : BuiltInQuery

    data class Tmdb(val type: TmdbCollectionSourceType, val id: Int) : BuiltInQuery
}

internal enum class BuiltInChart {
    TrendingMovies, TrendingSeries, NewMovies, NewSeries, ComingSoon, BestOfYear;

    /** The dates move along, so a saved copy gets today's instead of the ones from when it was saved. */
    val rolls: Boolean get() = this == NewMovies || this == NewSeries || this == ComingSoon
}

/** A folder's name: translated, or a proper name that reads the same everywhere. */
internal sealed interface BuiltInTitle {
    data class Translated(val resource: StringResource) : BuiltInTitle
    data class Name(val text: String) : BuiltInTitle

    /** "The best of 2026", for the year [chartYear] gives. */
    data object BestOfYear : BuiltInTitle
}

/** [emoji] is the cover in other Nuvio apps, which don't have this app's drawings, once someone's own version syncs there. */
internal data class BuiltInFolder(
    val id: String,
    val title: BuiltInTitle,
    val emoji: String,
    val query: BuiltInQuery,
)

internal data class BuiltInCollection(
    val id: String,
    val title: StringResource,
    val tileShape: String,
    val folders: List<BuiltInFolder>,
    /** The days, as month * 100 + day, on which the collection is there. Null for the whole year. */
    val season: IntRange? = null,
) {
    /** Addons have no catalogs for these, so without a TMDB key they stay off Home. */
    val needsTmdb: Boolean = folders.none { it.query is BuiltInQuery.Genres || it.query is BuiltInQuery.Live }

    fun isInSeason(today: String): Boolean = season == null || today.substring(5, 7).toInt() * 100 + today.substring(8, 10).toInt() in season
}

internal const val TrendingCollectionId = "${IdPrefix}trending"

internal fun isSeasonalCollectionId(id: String): Boolean = id.startsWith("${IdPrefix}season-")

internal fun isBuiltInCollectionId(id: String): Boolean = id.startsWith(IdPrefix)

private fun genre(
    id: String,
    title: StringResource,
    emoji: String,
    movie: Int,
    series: Int?,
    name: String,
) = BuiltInFolder("genre-$id", BuiltInTitle.Translated(title), emoji, BuiltInQuery.Genres(listOf(name), "$movie", series?.toString()))

private fun mood(
    id: String,
    title: StringResource,
    emoji: String,
    movie: String,
    series: String?,
    vararg names: String,
) = BuiltInFolder(
    "mood-$id",
    BuiltInTitle.Translated(title),
    emoji,
    BuiltInQuery.Genres(names.toList(), movie, series, minVotes = 200, preferTmdb = true),
)

private fun live(id: String, title: BuiltInTitle, emoji: String, chart: BuiltInChart) =
    BuiltInFolder("trending-$id", title, emoji, BuiltInQuery.Live(chart))

private fun live(id: String, title: StringResource, emoji: String, chart: BuiltInChart) =
    live(id, BuiltInTitle.Translated(title), emoji, chart)

private fun seasonal(id: String, title: StringResource, emoji: String, query: BuiltInQuery) =
    BuiltInFolder("season-$id", BuiltInTitle.Translated(title), emoji, query)

/** A seasonal folder that addons can fill too. */
private fun seasonal(id: String, title: StringResource, emoji: String, movie: String, series: String?, vararg names: String) =
    seasonal(id, title, emoji, BuiltInQuery.Genres(names.toList(), movie, series, minVotes = 200, preferTmdb = true))

private fun season(id: String, title: StringResource, days: IntRange, vararg folders: BuiltInFolder) =
    BuiltInCollection("${IdPrefix}season-$id", title, tileShape = "landscape", folders = folders.toList(), season = days)

private fun decade(from: Int, emoji: String) =
    BuiltInFolder("decade-$from", BuiltInTitle.Name("${from}s"), emoji, BuiltInQuery.Years(from, from + 9))

private fun studio(id: Int, name: String, emoji: String) =
    BuiltInFolder("studio-$id", BuiltInTitle.Name(name), emoji, BuiltInQuery.Tmdb(TmdbCollectionSourceType.COMPANY, id))

private fun network(id: Int, name: String, emoji: String) =
    BuiltInFolder("network-$id", BuiltInTitle.Name(name), emoji, BuiltInQuery.Tmdb(TmdbCollectionSourceType.NETWORK, id))

private fun franchise(id: Int, name: String, emoji: String) =
    BuiltInFolder("franchise-$id", BuiltInTitle.Name(name), emoji, BuiltInQuery.Tmdb(TmdbCollectionSourceType.COLLECTION, id))

/** The collections every profile starts with, in the order Home first shows them. */
internal val BuiltInCatalog: List<BuiltInCollection> = listOf(
    BuiltInCollection(
        id = TrendingCollectionId,
        title = Res.string.builtin_trending,
        tileShape = "landscape",
        folders = listOf(
            live("movies", Res.string.builtin_trending_movies, "🔥", BuiltInChart.TrendingMovies),
            live("series", Res.string.builtin_trending_series, "📈", BuiltInChart.TrendingSeries),
            live("new-movies", Res.string.builtin_trending_new_movies, "🎟️", BuiltInChart.NewMovies),
            live("new-series", Res.string.builtin_trending_new_series, "✨", BuiltInChart.NewSeries),
            live("soon", Res.string.builtin_trending_soon, "⏳", BuiltInChart.ComingSoon),
            live("best", BuiltInTitle.BestOfYear, "🏆", BuiltInChart.BestOfYear),
        ),
    ),
    season(
        "christmas", Res.string.builtin_season_christmas, 1201..1231,
        seasonal("christmas-movies", Res.string.builtin_christmas_movies, "🎄", BuiltInQuery.Discover("christmas")),
        seasonal("christmas-family", Res.string.builtin_christmas_family, "🧦", BuiltInQuery.Discover("christmas", "10751")),
        seasonal("christmas-romance", Res.string.builtin_christmas_romance, "❄️", BuiltInQuery.Discover("christmas", "10749")),
        seasonal("christmas-classics", Res.string.builtin_christmas_classics, "🔔", BuiltInQuery.Discover("christmas", before = 1990)),
        seasonal("christmas-together", Res.string.builtin_christmas_together, "🎁", "10751,16", "10751", "Family", "Animation"),
        seasonal("christmas-fire", Res.string.builtin_christmas_fire, "🕯️", "10749,35", null, "Romance", "Comedy"),
        seasonal("christmas-magic", Res.string.builtin_christmas_magic, "🌟", "14,10751", null, "Fantasy", "Adventure"),
    ),
    season(
        "valentine", Res.string.builtin_season_valentine, 201..214,
        seasonal("valentine-romance", Res.string.builtin_valentine_romance, "💘", "10749", null, "Romance"),
        seasonal("valentine-comedy", Res.string.builtin_valentine_comedy, "💌", "10749,35", null, "Romance", "Comedy"),
        seasonal("valentine-drama", Res.string.builtin_valentine_drama, "🌹", "10749,18", null, "Romance", "Drama"),
        seasonal("valentine-classics", Res.string.builtin_valentine_classics, "💍", BuiltInQuery.Discover(genres = "10749", before = 1990)),
    ),
    season(
        "awards", Res.string.builtin_season_awards, 101..315,
        seasonal("awards-best", Res.string.builtin_awards_best, "🏆", BuiltInQuery.Live(BuiltInChart.BestOfYear)),
        seasonal("awards-drama", Res.string.builtin_awards_drama, "🎭", "18", "18", "Drama"),
        seasonal("awards-true", Res.string.builtin_awards_true, "📖", "36,18", null, "Biography", "History"),
        seasonal("awards-documentary", Res.string.builtin_awards_documentary, "🎥", "99", "99", "Documentary"),
    ),
    season(
        "blockbusters", Res.string.builtin_season_blockbusters, 601..831,
        seasonal("blockbusters-action", Res.string.builtin_blockbusters_action, "💥", "28,12", "10759", "Action", "Adventure"),
        seasonal("blockbusters-space", Res.string.builtin_blockbusters_space, "🚀", "878,12", "10765", "Sci-Fi"),
        seasonal("blockbusters-family", Res.string.builtin_blockbusters_family, "🍿", "10751,12", "10751", "Family", "Animation"),
        seasonal("blockbusters-laughs", Res.string.builtin_blockbusters_laughs, "😎", "35,28", null, "Comedy", "Action"),
    ),
    season(
        "halloween", Res.string.builtin_season_halloween, 1001..1031,
        seasonal("halloween-movies", Res.string.builtin_halloween_movies, "🎃", BuiltInQuery.Discover("halloween")),
        seasonal("halloween-horror", Res.string.builtin_halloween_horror, "🦇", "27", null, "Horror"),
        seasonal("halloween-family", Res.string.builtin_halloween_family, "👻", BuiltInQuery.Discover("halloween", "10751")),
        seasonal("halloween-mystery", Res.string.builtin_halloween_mystery, "🕸️", "9648,27", "9648", "Mystery", "Thriller"),
        seasonal("halloween-classics", Res.string.builtin_halloween_classics, "🧛", BuiltInQuery.Discover(genres = "27", before = 1990)),
    ),
    BuiltInCollection(
        id = "${IdPrefix}genres",
        title = Res.string.builtin_genres,
        tileShape = "poster",
        folders = listOf(
            genre("action", Res.string.builtin_genre_action, "💥", 28, 10759, "Action"),
            genre("comedy", Res.string.builtin_genre_comedy, "😂", 35, 35, "Comedy"),
            genre("scifi", Res.string.builtin_genre_scifi, "🪐", 878, 10765, "Sci-Fi"),
            genre("thriller", Res.string.builtin_genre_thriller, "🌀", 53, null, "Thriller"),
            genre("drama", Res.string.builtin_genre_drama, "🎭", 18, 18, "Drama"),
            genre("animation", Res.string.builtin_genre_animation, "🎨", 16, 16, "Animation"),
            genre("horror", Res.string.builtin_genre_horror, "🌲", 27, null, "Horror"),
            genre("romance", Res.string.builtin_genre_romance, "💞", 10749, null, "Romance"),
            genre("adventure", Res.string.builtin_genre_adventure, "🏔️", 12, 10759, "Adventure"),
            genre("crime", Res.string.builtin_genre_crime, "🕵️", 80, 80, "Crime"),
            genre("fantasy", Res.string.builtin_genre_fantasy, "🌙", 14, 10765, "Fantasy"),
            genre("mystery", Res.string.builtin_genre_mystery, "🗝️", 9648, 9648, "Mystery"),
            genre("family", Res.string.builtin_genre_family, "🎈", 10751, 10751, "Family"),
            genre("documentary", Res.string.builtin_genre_documentary, "🎥", 99, 99, "Documentary"),
            genre("war", Res.string.builtin_genre_war, "🎖️", 10752, 10768, "War"),
            genre("western", Res.string.builtin_genre_western, "🌵", 37, 37, "Western"),
        ),
    ),
    BuiltInCollection(
        id = "${IdPrefix}moods",
        title = Res.string.builtin_moods,
        tileShape = "landscape",
        folders = listOf(
            mood("feel-good", Res.string.builtin_mood_feel_good, "☀️", "35,10751", "35,10751", "Comedy", "Family"),
            mood("edge", Res.string.builtin_mood_edge, "⚡", "53,28", "80,9648", "Thriller", "Action"),
            mood("mind", Res.string.builtin_mood_mind, "🧠", "878,9648", "10765,9648", "Sci-Fi", "Mystery"),
            mood("date", Res.string.builtin_mood_date, "🥂", "10749,35", null, "Romance", "Comedy"),
            mood("scare", Res.string.builtin_mood_scare, "🔦", "27,53", null, "Horror", "Thriller"),
            mood("epic", Res.string.builtin_mood_epic, "🗺️", "12,14", "10759,10765", "Adventure", "Fantasy"),
            mood("cry", Res.string.builtin_mood_cry, "🌧️", "18,10749", null, "Drama", "Romance"),
            mood("true", Res.string.builtin_mood_true, "📖", "36,18", "99", "Biography", "Documentary", "History"),
        ),
    ),
    BuiltInCollection(
        id = "${IdPrefix}decades",
        title = Res.string.builtin_decades,
        tileShape = "square",
        folders = listOf(
            decade(2020, "📱"),
            decade(2010, "🎧"),
            decade(2000, "💿"),
            decade(1990, "📼"),
            decade(1980, "🕹️"),
            decade(1970, "🪩"),
            BuiltInFolder(
                "decade-classics",
                BuiltInTitle.Translated(Res.string.builtin_decade_classics),
                "🎞️",
                BuiltInQuery.Years(null, 1969),
            ),
        ),
    ),
    BuiltInCollection(
        id = "${IdPrefix}studios",
        title = Res.string.builtin_studios,
        tileShape = "landscape",
        folders = listOf(
            studio(420, "Marvel Studios", "🎬"),
            studio(3, "Pixar", "🎬"),
            studio(41077, "A24", "🎬"),
            network(49, "HBO", "📺"),
            studio(10342, "Studio Ghibli", "🎬"),
            studio(174, "Warner Bros.", "🎬"),
            network(213, "Netflix", "📺"),
            studio(2, "Walt Disney Pictures", "🎬"),
            studio(33, "Universal", "🎬"),
            network(2552, "Apple TV+", "📺"),
            studio(1, "Lucasfilm", "🎬"),
        ),
    ),
    BuiltInCollection(
        id = "${IdPrefix}franchises",
        title = Res.string.builtin_franchises,
        tileShape = "poster",
        folders = listOf(
            franchise(10, "Star Wars", "🌌"),
            franchise(119, "The Lord of the Rings", "⛰️"),
            franchise(1241, "Harry Potter", "🪄"),
            franchise(726871, "Dune", "🏜️"),
            franchise(86311, "The Avengers", "🛡️"),
            franchise(263, "The Dark Knight", "🌃"),
            franchise(2344, "The Matrix", "🟩"),
            franchise(328, "Jurassic Park", "🦖"),
            franchise(645, "James Bond", "🍸"),
            franchise(404609, "John Wick", "🎯"),
            franchise(87359, "Mission: Impossible", "🧨"),
            franchise(9485, "Fast & Furious", "🏁"),
            franchise(84, "Indiana Jones", "🧭"),
            franchise(264, "Back to the Future", "⏱️"),
            franchise(8091, "Alien", "👽"),
            franchise(10194, "Toy Story", "🧸"),
        ),
    ),
)

private val BuiltInFolders: Map<String, BuiltInFolder> by lazy {
    BuiltInCatalog.flatMap { it.folders }.associateBy { it.id }
}

internal fun builtInFolder(id: String): BuiltInFolder? = BuiltInFolders[id]

/**
 * What the built-in collections hold for the addons and TMDB key a profile has now.
 *
 * [collections] are ready to show. A collection that nothing can fill yet keeps its folders, without sources, if an
 * addon could fill it, and is left out if only TMDB could. [sources] has every folder that can be filled, by its id.
 * [hot] are the folders with the most titles among what is trending.
 */
internal data class BuiltInCollections(
    val collections: List<Collection> = emptyList(),
    val sources: Map<String, List<CollectionSource>> = emptyMap(),
    val hot: Set<String> = emptySet(),
)

/** A built-in collection that no addon or TMDB key can fill yet. */
internal fun Collection.isWaitingForSources(): Boolean =
    isBuiltInCollectionId(id) && folders.none { it.resolvedSources.isNotEmpty() }

internal class BuiltInLabels(
    val movies: String,
    val series: String,
    val bestOf: (year: Int) -> String,
    val title: (StringResource) -> String,
)

/** One of the titles people are watching now. Its genres are TMDB's ids or an addon's names, whichever it came with. */
internal data class TrendingTitle(
    val name: String,
    val isSeries: Boolean,
    val genreIds: Set<Int> = emptySet(),
    val genreNames: Set<String> = emptySet(),
)

/** What changes from day to day. [keywords] are TMDB's ids for the keywords the seasonal folders ask for. */
internal data class BuiltInMoment(
    val today: String,
    val trending: List<TrendingTitle> = emptyList(),
    val keywords: Map<String, Int> = emptyMap(),
    val hideUnreleased: Boolean = false,
)

/** The year whose best titles are worth showing: until April little of the new one is out. */
internal fun chartYear(today: String): Int = today.take(4).toInt() - if (today.substring(5, 7).toInt() <= 3) 1 else 0

private fun String.plusDays(days: Int): String = isoDateFromEpochDay(isoEpochDay(this) + days)

internal fun buildBuiltInCollections(
    addons: List<ManagedAddon>,
    hasTmdbKey: Boolean,
    labels: BuiltInLabels,
    moment: BuiltInMoment,
): BuiltInCollections {
    val catalogs = SourceCatalogs(addons)
    val sources = mutableMapOf<String, List<CollectionSource>>()
    val hot = mutableSetOf<String>()
    var seasonTaken = false
    val collections = BuiltInCatalog.mapNotNull { builtIn ->
        if (!builtIn.isInSeason(moment.today) || (builtIn.season != null && seasonTaken)) return@mapNotNull null
        seasonTaken = seasonTaken || builtIn.season != null
        val folders = builtIn.folders.map { folder ->
            val folderSources = folder.query.sources(catalogs, hasTmdbKey, labels, moment)
            if (folderSources.isNotEmpty()) sources[folder.id] = folderSources
            CollectionFolder(
                id = folder.id,
                title = when (val title = folder.title) {
                    is BuiltInTitle.Name -> title.text
                    is BuiltInTitle.Translated -> labels.title(title.resource)
                    BuiltInTitle.BestOfYear -> labels.bestOf(chartYear(moment.today))
                },
                coverEmoji = folder.emoji,
                tileShape = builtIn.tileShape,
                sources = folderSources,
            )
        }
        val heat = builtIn.folders.associate { it.id to it.heat(builtIn, moment.trending) }
        hot += heat.entries.filter { it.value >= it.key.hotFrom() }.sortedByDescending { it.value }.take(MaxHot).map { it.key }
        // What is hot comes first; the rest keeps its order.
        val filled = folders.filter { it.sources.isNotEmpty() }
            .sortedByDescending { folder -> if (folder.id in hot) heat.getValue(folder.id) else 0 }
        Collection(
            id = builtIn.id,
            title = labels.title(builtIn.title),
            folders = filled.ifEmpty { if (builtIn.needsTmdb) return@mapNotNull null else folders },
        )
    }
    return BuiltInCollections(collections, sources, hot)
}

private const val MaxHot = 3

/** One title makes a franchise hot; a genre is hot when several of the trending titles are in it. */
private fun String.hotFrom(): Int = if (startsWith("franchise-")) 1 else 3

/** How many of the [trending] titles belong in this folder. Only genres and franchises are compared. */
private fun BuiltInFolder.heat(collection: BuiltInCollection, trending: List<TrendingTitle>): Int = when {
    collection.id == "${IdPrefix}genres" && query is BuiltInQuery.Genres -> {
        val names = query.names.flatMap { listOf(it) + GenreAliases[it].orEmpty() }.mapTo(mutableSetOf()) { it.lowercase() }
        trending.count { title ->
            val id = if (title.isSeries) query.tmdbSeries else query.tmdbMovie
            id?.toInt() in title.genreIds || title.genreNames.any { it.lowercase() in names }
        }
    }
    collection.id == "${IdPrefix}franchises" && title is BuiltInTitle.Name -> {
        val name = title.text.withoutArticle()
        trending.count {
            val other = it.name.withoutArticle()
            other.startsWith(name) && other.getOrNull(name.length)?.isLetterOrDigit() != true
        }
    }
    else -> 0
}

private fun String.withoutArticle() = lowercase().removePrefix("the ")

private fun BuiltInQuery.sources(
    catalogs: SourceCatalogs,
    hasTmdbKey: Boolean,
    labels: BuiltInLabels,
    moment: BuiltInMoment,
): List<CollectionSource> = when (this) {
    is BuiltInQuery.Genres -> {
        val fromAddons = catalogs.sources(names)
        val useTmdb = hasTmdbKey && (preferTmdb || fromAddons.isEmpty())
        if (!useTmdb) {
            fromAddons
        } else {
            listOfNotNull(
                discover(TmdbCollectionMediaType.MOVIE, labels, TmdbCollectionFilters(withGenres = tmdbMovie, voteCountGte = minVotes)),
                tmdbSeries?.let {
                    discover(TmdbCollectionMediaType.TV, labels, TmdbCollectionFilters(withGenres = it, voteCountGte = minVotes))
                },
            )
        }
    }
    is BuiltInQuery.Live -> if (hasTmdbKey) chart.tmdbSources(labels, moment) else chart.addonSources(catalogs, moment)
    is BuiltInQuery.Discover -> {
        val keywordId = keyword?.let { moment.keywords[it] }
        if (!hasTmdbKey || (keyword != null && keywordId == null)) {
            emptyList()
        } else {
            val filters = TmdbCollectionFilters(
                withKeywords = keywordId?.toString(),
                withGenres = genres,
                releaseDateLte = before?.let { "${it - 1}-12-31" },
            )
            listOf(discover(TmdbCollectionMediaType.MOVIE, labels, filters))
        }
    }
    is BuiltInQuery.Years -> {
        val filters = TmdbCollectionFilters(
            releaseDateGte = from?.let { "$it-01-01" },
            releaseDateLte = "$to-12-31",
            voteCountGte = 300,
        )
        if (!hasTmdbKey) {
            emptyList()
        } else {
            TmdbCollectionMediaType.entries.map { discover(it, labels, filters) } // most watched now, not of all time
        }
    }
    is BuiltInQuery.Tmdb -> if (!hasTmdbKey) {
        emptyList()
    } else {
        val series = type == TmdbCollectionSourceType.NETWORK
        val isFranchise = type == TmdbCollectionSourceType.COLLECTION
        listOf(
            CollectionSource(
                provider = "tmdb",
                tmdbSourceType = type.name,
                title = if (series) labels.series else labels.movies,
                tmdbId = id,
                mediaType = if (series) TmdbCollectionMediaType.TV.value else TmdbCollectionMediaType.MOVIE.value,
                sortBy = (if (isFranchise) TmdbCollectionSort.ORIGINAL else TmdbCollectionSort.POPULAR_DESC).value,
            ),
        )
    }
}

/** How far back "new" goes, and how far ahead "coming soon" looks. */
private const val NewForDays = 60
private const val SoonWithinDays = 120

private fun BuiltInChart.tmdbSources(labels: BuiltInLabels, moment: BuiltInMoment): List<CollectionSource> {
    val today = moment.today
    val movies = TmdbCollectionMediaType.MOVIE
    val series = TmdbCollectionMediaType.TV
    val sinceNew = TmdbCollectionFilters(releaseDateGte = today.plusDays(-NewForDays), releaseDateLte = today)
    return when (this) {
        BuiltInChart.TrendingMovies -> listOf(trending(movies, labels))
        BuiltInChart.TrendingSeries -> listOf(trending(series, labels))
        BuiltInChart.NewMovies -> listOf(discover(movies, labels, sinceNew))
        BuiltInChart.NewSeries -> listOf(discover(series, labels, sinceNew))
        BuiltInChart.ComingSoon -> if (moment.hideUnreleased) {
            emptyList()
        } else {
            val soon = TmdbCollectionFilters(releaseDateGte = today.plusDays(1), releaseDateLte = today.plusDays(SoonWithinDays))
            listOf(discover(movies, labels, soon), discover(series, labels, soon))
        }
        BuiltInChart.BestOfYear -> {
            val year = chartYear(today)
            val best = TmdbCollectionFilters(releaseDateGte = "$year-01-01", releaseDateLte = "$year-12-31", voteCountGte = 200)
            listOf(movies, series).map { discover(it, labels, best, TmdbCollectionSort.VOTE_AVERAGE_DESC) }
        }
    }
}

private fun BuiltInChart.addonSources(catalogs: SourceCatalogs, moment: BuiltInMoment): List<CollectionSource> = listOfNotNull(
    when (this) {
        BuiltInChart.TrendingMovies -> catalogs.popular("movie")
        BuiltInChart.TrendingSeries -> catalogs.popular("series")
        BuiltInChart.NewMovies -> catalogs.new("movie", moment.today.take(4))
        BuiltInChart.NewSeries -> catalogs.new("series", moment.today.take(4))
        BuiltInChart.ComingSoon, BuiltInChart.BestOfYear -> null
    },
)

/** What TMDB counts as trending this week. Nuvio apps that don't know the type show the most popular titles instead. */
private fun trending(mediaType: TmdbCollectionMediaType, labels: BuiltInLabels) =
    discover(mediaType, labels, TmdbCollectionFilters()).copy(tmdbSourceType = TmdbTrendingSourceType)

private fun discover(
    mediaType: TmdbCollectionMediaType,
    labels: BuiltInLabels,
    filters: TmdbCollectionFilters,
    sort: TmdbCollectionSort = TmdbCollectionSort.POPULAR_DESC,
) = CollectionSource(
    provider = "tmdb",
    tmdbSourceType = TmdbCollectionSourceType.DISCOVER.name,
    title = if (mediaType == TmdbCollectionMediaType.TV) labels.series else labels.movies,
    mediaType = mediaType.value,
    sortBy = sort.value,
    filters = filters,
)

/** Other names addons use for a genre. */
private val GenreAliases = mapOf(
    "Action" to listOf("Action & Adventure"),
    "Adventure" to listOf("Action & Adventure"),
    "Sci-Fi" to listOf("Science Fiction", "SciFi", "Sci-Fi & Fantasy"),
    "Fantasy" to listOf("Sci-Fi & Fantasy"),
    "War" to listOf("War & Politics"),
    "Biography" to listOf("Biographical"),
)

/** The movie and series catalogs that can fill a built-in folder, in the person's own addon order. */
private class SourceCatalogs(addons: List<ManagedAddon>) {
    private class Entry(val addonId: String, val catalog: AddonCatalog, val genres: Map<String, String>)

    private val manifests = addons.enabledAddons().mapNotNull { it.manifest }.filterNot { it.behaviorHints.adult }

    private val entries: List<Entry> = manifests
        .flatMap { manifest ->
            manifest.catalogs
                .filter { catalog -> catalog.requiredExtraNames().all { it.equals("genre", ignoreCase = true) } }
                .map { catalog ->
                    val options = catalog.extra
                        .filter { it.name.trim().equals("genre", ignoreCase = true) }
                        .flatMap { it.options }
                    Entry(manifest.id, catalog, options.associateBy { it.trim().lowercase() })
                }
                .filter { it.genres.isNotEmpty() }
        }

    /** The catalog of [type] that says it follows what people watch: "trending" before "popular" before "top". */
    fun popular(type: String): CollectionSource? = PopularWords.firstNotNullOfOrNull { word -> plain(type) { word in it.words() } }

    /** The catalog of [type] for the new titles: one that is asked by [year], or else one called "new". */
    fun new(type: String, year: String): CollectionSource? = source(year, type) ?: plain(type) { catalog ->
        catalog.words().any { it in NewWords }
    }

    private fun plain(type: String, matches: (AddonCatalog) -> Boolean): CollectionSource? = manifests.firstNotNullOfOrNull { manifest ->
        manifest.catalogs.firstOrNull { it.type == type && it.requiredExtraNames().isEmpty() && matches(it) }
            ?.let { CollectionSource(addonId = manifest.id, type = type, catalogId = it.id) }
    }

    private fun AddonCatalog.words(): Set<String> = "$id $name".lowercase().split(NotLetters).toSet()

    /** One movie and one series catalog for each of the genres in [names]. */
    fun sources(names: List<String>): List<CollectionSource> = names.flatMap { name ->
        CatalogTypes.mapNotNull { type -> source(name, type) }
    }

    private fun source(name: String, type: String): CollectionSource? =
        (listOf(name) + GenreAliases[name].orEmpty()).firstNotNullOfOrNull { alias ->
            entries.filter { it.catalog.type == type }.firstNotNullOfOrNull { entry ->
                entry.genres[alias.lowercase()]?.let { option ->
                    CollectionSource(addonId = entry.addonId, type = type, catalogId = entry.catalog.id, genre = option)
                }
            }
        }

    private companion object {
        val CatalogTypes = listOf("movie", "series")
        val PopularWords = listOf("trending", "popular", "top")
        val NewWords = setOf("new", "latest")
        val NotLetters = Regex("[^a-z]+")
    }
}
