package com.nuvio.app.foldable.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.library.LibraryItem
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import kotlin.random.Random

/**
 * A local Stremio-style addon with made-up titles, so screens render real catalogs, details and artwork
 * without network access. Artwork is original, rendered in Blender for design/motion-r025 (`resources/foldart`), with the
 * name printed on posters only, so that backdrops are not mistaken for app-drawn text. One title has a gradient instead.
 *
 * The screenshot matrix passes a fixed [port] because Home seeds its hero shuffle with the catalog URLs: a random
 * port (the default, 0) would show a different hero on every run.
 */
class FixtureAddon(port: Int = 0) : AutoCloseable {
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = respond(request.path.orEmpty())
        }
        start(port)
    }

    val manifestUrl: String = server.url("/manifest.json").toString()

    /** The same titles from an addon whose one movie and one series catalog are asked by genre. */
    val genresManifestUrl: String = server.url("/genres/manifest.json").toString()

    private fun url(path: String) = server.url(path).toString()

    /** The first [count] titles as saved-library entries, with artwork served by this addon. */
    fun libraryItems(count: Int = 8): List<LibraryItem> = TITLES.take(count).map {
        LibraryItem(
            id = it.id,
            type = it.type,
            name = it.name,
            poster = url("/art/poster/${it.id}.png"),
            banner = url("/art/backdrop/${it.id}.png"),
            description = it.description,
            releaseInfo = it.year.toString(),
            imdbRating = it.rating,
            genres = it.genres,
            addonBaseUrl = url("/"),
            savedAtEpochMs = 0L,
        )
    }

    /** Title [id]'s details as the player holds them once loaded, with artwork served by this addon. */
    fun details(id: String): MetaDetails = title(id).let {
        MetaDetails(
            id = it.id,
            type = it.type,
            name = it.name,
            poster = url("/art/poster/${it.id}.png"),
            background = url("/art/backdrop/${it.id}.png"),
            description = it.description,
            releaseInfo = it.year.toString(),
            imdbRating = it.rating,
            runtime = it.runtime,
            genres = it.genres,
        )
    }

    /** The episodes of series [id], as the player receives them. */
    fun episodes(id: String): List<MetaVideo> = title(id).episodes()

    private fun title(id: String) = TITLES.first { it.id == id }

    private fun respond(path: String): MockResponse {
        val route = path.substringBefore('?').removePrefix("/genres")
        return when {
            path.startsWith("/genres/manifest.json") -> json(GENRES_MANIFEST)
            route == "/manifest.json" -> json(MANIFEST)
            route.startsWith("/catalog/") -> catalog(route)
            route.startsWith("/meta/") -> meta(route)
            route.startsWith("/art/") -> image(route)
            else -> MockResponse().setResponseCode(404)
        }
    }

    /** `/catalog/<type>/<id>.json`, with extras such as `/catalog/movie/popular/search=fold.json` before `.json`. */
    private fun catalog(route: String): MockResponse {
        val parts = route.removePrefix("/catalog/").removeSuffix(".json").split('/')
        val (type, catalogId) = parts
        val extras = parts.getOrElse(2) { "" }.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        val query = URLDecoder.decode(extras["search"].orEmpty(), "UTF-8")
        val titles = TITLES
            .filter { it.type == type && it.name.contains(query, ignoreCase = true) }
            .let { if (catalogId == "new") it.reversed() else it }
            .let { titles -> extras["genre"]?.let { titles.shuffled(Random(it.hashCode())) } ?: titles }
        return json("""{"metas":[${titles.joinToString(",") { it.metaJson() }}]}""")
    }

    private fun meta(route: String): MockResponse {
        val id = route.substringAfterLast('/').substringBefore(".json")
        val title = TITLES.firstOrNull { it.id == id } ?: return MockResponse().setResponseCode(404)
        return json("""{"meta":${title.metaJson(full = true)}}""")
    }

    private fun Title.metaJson(full: Boolean = false): String = buildString {
        append("""{"id":"$id","type":"$type","name":"$name","releaseInfo":"$year","imdbRating":"$rating",""")
        append(""""genres":["${genres.joinToString("\",\"")}"],"runtime":"$runtime",""")
        append(""""description":"$description",""")
        append(""""poster":"${url("/art/poster/$id.png")}","background":"${url("/art/backdrop/$id.png")}"""")
        if (full) {
            append(""","cast":["Mara Ellison","Theo Vance","Ines Calder","Rafe Okoye"],"director":["June Harlow"]""")
            if (type == "series") append(""","videos":[${episodesJson()}]""")
        }
        append('}')
    }

    private fun Title.episodes(): List<MetaVideo> = (1..2).flatMap { season ->
        (1..episodesPerSeason).map { episode ->
            MetaVideo(
                id = "$id:$season:$episode",
                title = "Chapter $episode",
                released = "2024-0$season-${10 + episode}T00:00:00.000Z",
                thumbnail = url("/art/backdrop/$id-$season-$episode.png"),
                season = season,
                episode = episode,
                overview = description,
            )
        }
    }

    private fun Title.episodesJson(): String = episodes().joinToString(",") {
        """{"id":"${it.id}","title":"${it.title}","season":${it.season},"episode":${it.episode},""" +
            """"released":"${it.released}","overview":"${it.overview}","thumbnail":"${it.thumbnail}"""" +
            if (id == PLAYABLE_ID) ""","streams":[{"name":"Fixture","url":"${url("/stream.mp4")}"}]}""" else "}"
    }

    private fun image(route: String): MockResponse {
        val key = route.substringAfterLast('/').substringBefore('.')
        val title = TITLES.firstOrNull { key.startsWith(it.id) }
        val bitmap = if (route.startsWith("/art/poster/")) {
            artwork("poster-${title?.id}", key.hashCode(), 420, 622).apply { print(title?.name ?: key) }
        } else {
            artwork("backdrop-${title?.id}", key.hashCode(), 1200, 675, orElse = "poster-${title?.id}")
        }
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(bytes))
    }

    override fun close() = server.shutdown()

    private data class Title(
        val id: String,
        val type: String,
        val name: String,
        val year: Int,
        val rating: String,
        val runtime: String,
        val genres: List<String>,
        val episodesPerSeason: Int = 6,
        val description: String = "A crew of night-shift engineers discovers the city above them folds shut at dawn, " +
            "and only they remember how to open it again.",
    )

    private companion object {
        val TITLES = listOf(
            Title("fx-m1", "movie", "Hinge of Dawn", 2024, "8.1", "2h 4min", listOf("Sci-Fi", "Drama")),
            Title("fx-m2", "movie", "Paper Harbor", 2023, "7.4", "1h 52min", listOf("Mystery")),
            Title("fx-m3", "movie", "The Quiet Crease", 2022, "6.9", "1h 38min", listOf("Thriller")),
            Title("fx-m4", "movie", "Lanterns Over Vell", 2024, "7.8", "2h 11min", listOf("Adventure")),
            Title("fx-m5", "movie", "Northbound Static", 2021, "7.0", "1h 45min", listOf("Drama")),
            Title("fx-m6", "movie", "Glass Orchard", 2023, "8.4", "2h 20min", listOf("Fantasy")),
            Title("fx-m7", "movie", "Undertow Signal", 2020, "6.6", "1h 41min", listOf("Action")),
            Title("fx-m8", "movie", "A Map of Folding Rooms", 2024, "7.7", "1h 58min", listOf("Romance", "Drama")),
            // Long enough that the book-posture episode list scrolls to the playing episode.
            Title("fx-s1", "series", "The Tabletop Society", 2024, "8.6", "48min", listOf("Comedy", "Drama"), episodesPerSeason = 12),
            Title("fx-s2", "series", "Cover Screen", 2023, "7.9", "52min", listOf("Thriller")),
            Title("fx-s3", "series", "Halfway Open", 2022, "8.0", "41min", listOf("Sci-Fi")),
            Title("fx-s4", "series", "Seams", 2024, "7.2", "55min", listOf("Crime")),
            Title("fx-s5", "series", "Kindling Coast", 2021, "7.5", "44min", listOf("Drama")),
            Title("fx-s6", "series", "The Long Unfold", 2024, "8.3", "58min", listOf("Mystery")),
        )

        /** The one title that can be played; the others say "No streams". */
        const val PLAYABLE_ID = "fx-s1"

        const val MANIFEST = """{"id":"org.nuviofold.fixture","version":"1.0.0","name":"Fold Fixtures",
            "description":"Screenshot fixtures","resources":["catalog","meta"],"types":["movie","series"],
            "idPrefixes":["fx-"],"catalogs":[
            {"type":"movie","id":"popular","name":"Popular","extra":[{"name":"search"}]},
            {"type":"series","id":"popular","name":"Popular"},
            {"type":"movie","id":"new","name":"New"}]}"""

        /** The genres are required, so Home shows no rows of its own for these catalogs. */
        val GENRES_MANIFEST = listOf("movie", "series").joinToString(
            prefix = """{"id":"org.nuviofold.genres","version":"1.0.0","name":"Fold Genres","description":"Screenshot fixtures",
                "resources":["catalog","meta"],"types":["movie","series"],"idPrefixes":["fx-"],"catalogs":[""",
            postfix = "]}",
        ) { type ->
            """{"type":"$type","id":"by-genre","name":"By genre","extra":[{"name":"genre","isRequired":true,"options":[
                "Action","Adventure","Animation","Biography","Comedy","Crime","Documentary","Drama","Family","Fantasy",
                "History","Horror","Mystery","Romance","Sci-Fi","Thriller","War","Western"]}]}"""
        }

        fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

        /** `foldart/<name>.webp`, or [orElse], cropped to [width] x [height]; a gradient from [seed] if there is neither. */
        fun artwork(name: String, seed: Int, width: Int, height: Int, orElse: String = name): Bitmap {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val file = listOf(name, orElse).firstNotNullOfOrNull { FixtureAddon::class.java.getResourceAsStream("/foldart/$it.webp") }
            val art = file?.use(BitmapFactory::decodeStream)
            if (art == null) {
                val hue = (seed and 0x7fffffff) % 360f
                val gradient = LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.75f)),
                    Color.HSVToColor(floatArrayOf((hue + 60f) % 360f, 0.7f, 0.25f)),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawPaint(Paint().apply { shader = gradient })
            } else {
                val scale = maxOf(width / art.width.toFloat(), height / art.height.toFloat())
                val left = (width - art.width * scale) / 2
                val top = (height - art.height * scale) / 2
                canvas.drawBitmap(art, null, RectF(left, top, width - left, height - top), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            return bitmap
        }

        /** Prints [title] at the foot of a poster, a word to a line. */
        fun Bitmap.print(title: String) {
            val lines = title.uppercase().replace(Regex("^(THE|A) "), "$1\u00A0").split(' ')
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
                letterSpacing = 0.04f
                textSize = 100f
                textSize = (100f * width * 0.8f / lines.maxOf(::measureText)).coerceAtMost(width / 6.5f)
                setShadowLayer(8f, 0f, 2f, 0x99000000.toInt())
            }
            lines.asReversed().forEachIndexed { index, line ->
                Canvas(this).drawText(line, width / 2f, height * 0.93f - index * text.textSize * 1.02f, text)
            }
        }
    }
}
