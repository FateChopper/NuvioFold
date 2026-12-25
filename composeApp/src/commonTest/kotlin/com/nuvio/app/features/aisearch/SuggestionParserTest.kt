package com.nuvio.app.features.aisearch

import kotlin.test.Test
import kotlin.test.assertEquals

class SuggestionParserTest {
    private fun parse(answer: String) = answer.lines().mapNotNull(::parseSuggestion)

    @Test
    fun readsTheAskedForForm() {
        assertEquals(
            listOf(
                AiSuggestion("Groundhog Day", 1993, false, "He relives one day."),
                AiSuggestion("Russian Doll", 2019, true, "A party on repeat."),
            ),
            parse("movie | Groundhog Day | 1993 | He relives one day.\nseries | Russian Doll | 2019 | A party on repeat."),
        )
    }

    @Test
    fun forgivesWhatSmallModelsAdd() {
        val answer = """
            Here are some titles:
            1. **Movie** | "Primer" | (2004) | Two engineers.
            | TV Series | Dark | 2017–2020 | Loops in a small town. |
            - film | 1917 | 2019
            movie | Unfinished
            movie | No Year | soon | Skipped.
            book | Dune | 1965 | Skipped.
        """.trimIndent()
        assertEquals(
            listOf("Primer" to 2004, "Dark" to 2017, "1917" to 2019),
            parse(answer).map { it.title to it.year },
        )
    }

    @Test
    fun hasNothingForAnOffTopicRequest() = assertEquals(emptyList(), parse("none"))
}
