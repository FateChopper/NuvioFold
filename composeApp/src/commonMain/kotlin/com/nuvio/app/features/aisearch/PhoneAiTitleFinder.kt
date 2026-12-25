package com.nuvio.app.features.aisearch

import com.nuvio.app.features.home.MetaPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.withTimeoutOrNull

/** Generous: without a usable graphics chip, a phone writes about ten words a second, and loads the model first. */
private const val ANSWER_TIMEOUT_MS = 180_000L

private const val MAX_SUGGESTIONS = 8
private const val MAX_PICKS = 5
private const val MAX_DESCRIPTION_LENGTH = 110

/** The example matters: without it a small model invents its own form, and misses films that it does know. */
private val INSTRUCTIONS =
    """
    You know films and TV series well. The user describes a plot, a mood, people or a scene. First work out which famous title they most likely mean, and put it first. Then add other well-known titles that fit. Give 3 to $MAX_SUGGESTIONS different titles, never the same one twice. Use the original release's English title. Write only lines in this form:
    type | title | year | reason
    type is movie or series. The reason is under 12 words, without spoilers. If the user asks for new releases, write only: none

    Example:
    Request: astronaut left behind on another planet
    movie | The Martian | 2015 | An astronaut must survive alone on Mars.
    movie | Interstellar | 2014 | Astronauts get stranded on distant planets.
    series | Lost in Space | 2018 | A family is stranded on an alien planet.
    """.trimIndent()

private val PICK_INSTRUCTIONS =
    """
    You recommend films and TV series that just came out. You get a request and a numbered list of new titles. Pick up to $MAX_PICKS titles from the list that clearly fit the request, best first. Leave out weak fits. Write only lines in this form:
    number | title | reason
    Copy the number and the title from the list. The reason is under 12 words, without spoilers. If none fit, write only: none

    Example:
    7 | Winter Lights | A warm family story set in the snow.
    """.trimIndent()

/** Asks for one title per line: a small model keeps to that more reliably than to JSON. */
internal fun PhoneAi.suggestTitles(request: String): Flow<AiSuggestion> =
    parsed(INSTRUCTIONS, "Request: $request", MAX_SUGGESTIONS, ::parseSuggestion) {
        Triple(it.title.comparableTitle(), it.year, it.isSeries)
    }

/** Asks which of [titles] fit. The AI doesn't need to know them: each comes with its genres and description. */
internal fun PhoneAi.pickFrom(titles: List<MetaPreview>, request: String): Flow<AiSearchResult> {
    val list = titles.mapIndexed { index, item ->
        val kind = if (item.type == "movie") "movie" else "series"
        val about = item.description.orEmpty().replace(Regex("\\s+"), " ").trim().take(MAX_DESCRIPTION_LENGTH)
        "${index + 1}. ${item.name} (${item.year()}, $kind) ${item.genres.take(3).joinToString(", ")}. $about"
    }
    return parsed(
        PICK_INSTRUCTIONS,
        "Request: $request\n\nNew titles:\n${list.joinToString("\n")}",
        MAX_PICKS,
        parse = { parsePick(it, titles) },
        key = { it.item },
    )
}

/**
 * What [parse] makes of each line of the answer, as soon as the line is complete. Stops the AI at [max], and when it
 * starts to repeat itself, which small models do without end.
 */
private fun <T : Any> PhoneAi.parsed(
    instructions: String,
    request: String,
    max: Int,
    parse: (String) -> T?,
    key: (T) -> Any,
): Flow<T> = flow {
    val seen = mutableSetOf<Any>()
    var repeats = 0
    val finished = withTimeoutOrNull(ANSWER_TIMEOUT_MS) {
        answer(instructions, request).lines()
            .mapNotNull { parse(it) }
            .transformWhile { item ->
                if (seen.add(key(item))) emit(item) else repeats++
                seen.size < max && repeats < 2
            }
            .collect { this@flow.emit(it) }
    }
    if (finished == null && seen.isEmpty()) throw AiSearchException(AiSearchProblem.Unavailable)
}

/** The lines of a text that arrives in pieces. */
internal fun Flow<String>.lines(): Flow<String> = flow {
    var rest = ""
    collect { piece ->
        rest += piece
        while ('\n' in rest) {
            emit(rest.substringBefore('\n'))
            rest = rest.substringAfter('\n')
        }
    }
    if (rest.isNotEmpty()) emit(rest)
}

private val pickLine = Regex("""^\W*(\d{1,3})\b[^|]*\|(.*)$""")

/** Reads "number | title | reason". The title wins over the number, which small models sometimes get wrong. */
internal fun parsePick(line: String, titles: List<MetaPreview>): AiSearchResult? {
    val (number, rest) = pickLine.find(line.replace("**", "").trim())?.destructured ?: return null
    val fields = rest.trim().trim('|').split('|').map(String::trim)
    val item = if (fields.size > 1) {
        val named = fields[0].comparableTitle()
        titles.firstOrNull { it.name.comparableTitle() == named }
    } else {
        titles.getOrNull(number.toInt() - 1)
    }
    return item?.let { AiSearchResult(it, reason = fields.last()) }
}

private val listMarker = Regex("""^\s*(?:[-*•]|\d+[.)])\s+""")
private val yearInField = Regex("""\b(?:18|19|20)\d{2}\b""")

/** Null for a line without the asked-for form, such as an introduction. */
internal fun parseSuggestion(line: String): AiSuggestion? {
    val fields = line.replace("**", "").replace(listMarker, "").trim().trim('|').split('|').map(String::trim)
    if (fields.size < 3) return null
    val isSeries = when (fields[0].lowercase()) {
        "movie", "film" -> false
        "series", "tv series", "show", "tv show" -> true
        else -> return null
    }
    val title = fields[1].trim('"', '“', '”').ifEmpty { return null }
    val year = yearInField.find(fields[2])?.value?.toInt() ?: return null
    return AiSuggestion(title, year, isSeries, reason = fields.getOrElse(3) { "" })
}
