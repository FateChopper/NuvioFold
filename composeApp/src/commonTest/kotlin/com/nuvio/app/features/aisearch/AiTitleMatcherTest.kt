package com.nuvio.app.features.aisearch

import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiTitleMatcherTest {
    private fun item(name: String, year: String?) = MetaPreview(id = "$name-$year", type = "movie", name = name, releaseInfo = year)

    @Test
    fun picksTheRemakeOfTheRightYear() {
        val old = item("Dune", "1984")
        val new = item("Dune", "2021")
        assertEquals(new, bestMatch(AiSuggestion("Dune", 2021), listOf(old, new)))
        assertEquals(old, bestMatch(AiSuggestion("Dune", 1984), listOf(new, old)))
        assertNull(bestMatch(AiSuggestion("Dune", 2000), listOf(old, new)))
    }

    @Test
    fun ignoresPunctuationArticlesAndOneYearOfDifference() {
        val found = item("Ocean’s Eleven", "2001")
        assertEquals(found, bestMatch(AiSuggestion("Ocean's Eleven", 2002), listOf(found)))
        val office = item("The Office", "2005–2013")
        assertEquals(office, bestMatch(AiSuggestion("Office", 2005), listOf(office)))
        val pair = item("Fast & Furious", "2009")
        assertEquals(pair, bestMatch(AiSuggestion("Fast and Furious", 2009), listOf(pair)))
    }

    @Test
    fun acceptsAnExtraSubtitleOnlyWhenTheYearMatches() {
        val long = item("Mission: Impossible - Dead Reckoning Part One", "2023")
        assertEquals(long, bestMatch(AiSuggestion("Mission: Impossible - Dead Reckoning", 2023), listOf(long)))
        assertNull(bestMatch(AiSuggestion("Mission: Impossible - Dead Reckoning"), listOf(long)))
        assertNull(bestMatch(AiSuggestion("Alien", 1979), listOf(item("Aliens", "1979"))))
    }

    @Test
    fun keepsTitlesInOtherScripts() {
        val found = item("千と千尋の神隠し", "2001")
        assertEquals(found, bestMatch(AiSuggestion("千と千尋の神隠し", 2001), listOf(found)))
        assertNull(bestMatch(AiSuggestion("???", 2001), listOf(found)))
    }

    @Test
    fun offersAiOnlyForDescriptions() {
        assertFalse(readsLikeDescription(" the dark knight "))
        assertTrue(readsLikeDescription("man relives the same day"))
    }
}
