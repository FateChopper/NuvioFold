package com.nuvio.app.features.player

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [parseAddonSubtitles] at parse time, beyond its url filter (FoldSubtitleFileTest): ids, languages, labels and the
 * entries it skips, as SubtitleRepository, SubtitleForwarder and DownloadSubtitles receive them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AddonSubtitleParseTest {
    private val request = SubtitleAddonRequest(url = "https://subs.example/subtitles", addonId = "subs", addonName = "Subs")

    private fun parse(response: String) = runBlocking { parseAddonSubtitles(response, request) }

    @Test
    fun `entries keep their own id or get the add-on's, and name their source`() {
        val parsed = parse(
            """{"subtitles":[
                {"url":"https://subs.example/1.srt","lang":"en"},
                {"id":"os-42","url":" https://subs.example/2.srt ","language":"fr","label":"French (SDH)"},
                {"id":"en","url":"https://subs.example/3.srt","lang":"en"}
            ]}""",
        )

        assertEquals(listOf("subs_0", "os-42", "en"), parsed.map { it.id })
        assertEquals(listOf("https://subs.example/1.srt", "https://subs.example/2.srt", "https://subs.example/3.srt"), parsed.map { it.url })
        assertEquals(listOf("en", "fr", "en"), parsed.map { it.language })
        assertTrue(parsed.all { it.addonName == "Subs" && it.display.endsWith("(Subs)") }, parsed.joinToString { it.display })
        assertEquals("os-42", parsed[1].label, "an id unlike the language is shown as the label")
        assertEquals("French (SDH)", parsed[1].title)
        assertNull(parsed[2].label, "an id that only repeats the language is not")
    }

    @Test
    fun `entries without a url or that are not objects are skipped, and a missing list is empty`() {
        val parsed = parse("""{"subtitles":["https://subs.example/x.srt",{"lang":"en"},{"url":"  "},{"url":"https://subs.example/ok.srt"}]}""")

        assertEquals(listOf("https://subs.example/ok.srt"), parsed.map { it.url })
        assertEquals("subs_3", parsed.single().id, "ids count every entry, skipped ones too")
        assertEquals(emptyList(), parse("""{"streams":[]}"""))
    }
}
