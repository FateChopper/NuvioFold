package com.nuvio.app.features.aisearch

import com.nuvio.app.features.home.MetaPreview
import kotlin.math.abs

private val firstYear = Regex("""\b(?:18|19|20)\d{2}\b""")

/** The item in [candidates] that is [suggestion], or null when only similar titles came back. */
internal fun bestMatch(suggestion: AiSuggestion, candidates: List<MetaPreview>): MetaPreview? {
    val wanted = suggestion.title.comparableTitle()
    if (wanted.isEmpty()) return null
    return candidates
        // The same name is strong evidence, and the phone's AI is often a little off on years.
        .filter { it.name.comparableTitle() == wanted && it.yearsFrom(suggestion.year) <= 3 }
        .minByOrNull { it.yearsFrom(suggestion.year) }
        // Catalogs often add or drop a subtitle ("Part One"). Only trust that when the year is known to match.
        ?: candidates.firstOrNull { item ->
            val name = item.name.comparableTitle()
            suggestion.year != null && item.year() != null && item.yearsFrom(suggestion.year) <= 1 &&
                (name.startsWith("$wanted ") || wanted.startsWith("$name "))
        }
}

/** Lower case, without punctuation or a leading article, so that small spelling differences don't matter. */
internal fun String.comparableTitle(): String =
    lowercase()
        .replace("&", " and ")
        .replace("'", "")
        .replace("’", "")
        .map { if (it.isLetterOrDigit()) it else ' ' }
        .joinToString("")
        .split(' ')
        .filter(String::isNotEmpty)
        .let { words -> if (words.size > 1 && words.first() in setOf("the", "a", "an")) words.drop(1) else words }
        .joinToString(" ")

internal fun MetaPreview.year(): Int? =
    (releaseInfo?.let(firstYear::find) ?: rawReleaseDate?.let(firstYear::find))?.value?.toInt()

/** 0 when either year is unknown. */
private fun MetaPreview.yearsFrom(other: Int?): Int {
    val own = year()
    return if (own == null || other == null) 0 else abs(own - other)
}
