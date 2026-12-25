package com.nuvio.app.features.aisearch

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonExtraProperty
import com.nuvio.app.features.home.MetaPreview
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class FreshTitlesTest {
    private fun catalog(vararg options: String, required: Boolean = false) =
        AddonCatalog("movie", "c", "C", extra = listOf(AddonExtraProperty("genre", isRequired = required, options = options.toList())))

    private fun item(name: String, year: String, about: String = "") =
        MetaPreview(id = name, type = "movie", name = name, releaseInfo = year, description = about)

    @Test
    fun readsYearCatalogsForThisYearAndLast() = assertEquals(
        listOf("2026" to 0, "2025" to 0),
        catalog("2026", "2025", "2024", required = true).freshGenres("horror", 2026),
    )

    @Test
    fun readsTheGenresTheRequestNames() {
        assertEquals(listOf("Horror" to 1, null to 2), catalog("Comedy", "Horror").freshGenres("a new horror film", 2026))
        assertEquals(emptyList(), catalog("Comedy", required = true).freshGenres("rainy evening", 2026))
    }

    @Test
    fun keepsReleasedNewTitlesThatShareWordsFirst() = runBlocking {
        val first = FreshPage(0) { listOf(item("A", "2026"), item("Old", "2019"), item("Later", "2027"), item("Undated", "")) }
        val second = FreshPage(1) { listOf(item("B", "2025"), item("C", "2025-", "A haunted lighthouse."), item("A", "2026")) }
        assertEquals(
            listOf("C", "A", "B"),
            loadFreshTitles(listOf(first, second), "something with a lighthouse", "2026-12-24").map { it.name },
        )
    }

    @Test
    fun readsPicks() {
        val titles = listOf(item("A", "2026"), item("The B", "2026"))
        fun pick(line: String) = parsePick(line, titles)?.let { it.item.name to it.reason }
        assertEquals("The B" to "Tense.", pick("**2** | B | Tense."))
        assertEquals("A" to "Warm.", pick("1 | Warm."))
        assertEquals("The B" to "Wrong number.", pick("1. | The B | Wrong number."))
        assertEquals(null, pick("1 | Not listed | Why."))
        assertEquals(null, pick("9 | Not listed."))
        assertEquals(null, pick("none"))
    }

    @Test
    fun putsPiecesTogetherIntoLines() = runBlocking {
        assertEquals(listOf("one", "", "two", "three"), flowOf("on", "e\n\ntw", "o\nthree").lines().toList())
    }

    @Test
    fun stopsAnAiThatRepeatsItself() = runBlocking {
        var written = 0
        val ai = object : PhoneAi {
            override suspend fun status() = PhoneAiStatus.Ready
            override fun download() = flowOf<Int?>()
            override suspend fun remove() = Unit
            override fun answer(instructions: String, request: String) = flow {
                repeat(50) {
                    written++
                    emit("movie | Dune | 2021 | Sand.\n")
                }
            }
        }
        assertEquals(listOf("Dune"), ai.suggestTitles("sand").toList().map { it.title })
        assertEquals(3, written)
    }
}
