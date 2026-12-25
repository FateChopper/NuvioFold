package com.nuvio.app.features.livetv

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveTvPlaylistParserTest {
    private fun parse(text: String, keep: (String) -> Unit = {}, onChannels: (List<LiveTvChannel>) -> Unit = {}): ParsedLiveTvPlaylist {
        lateinit var parsed: ParsedLiveTvPlaylist
        runTest { parsed = parseLiveTvPlaylist(text.trimIndent().lineSequence(), "list", keep, onChannels) }
        return parsed
    }

    @Test
    fun theKeptLinesReadTheSameWithoutTheFilms() {
        val text = """
            #EXTM3U url-tvg="http://guide.test/a.xml"
            #EXTGRP:News
            #EXTVLCOPT:http-user-agent=Mine
            #EXTINF:-1 tvg-id="one" tvg-logo="http://logo.test/1.png",One, the first
            http://tv.test/1.ts|Referer=http://site.test
            #EXTINF:-1 group-title="Films",A film
            #EXTVLCOPT:http-referrer=http://film.test
            http://tv.test/movie/2.mkv
            #EXTGRP:Sport
            http://tv.test/movie/3.mkv
            #EXTINF:-1 , ##### SPORT #####
            http://tv.test/heading
            http://tv.test/4.ts
        """
        val kept = ArrayList<String>()
        val parsed = parse(text, keep = { kept += it })
        assertEquals(listOf("One, the first", "Channel 2"), parsed.channels.map { it.name })
        assertEquals(listOf("News", "Sport"), parsed.channels.map { it.group })
        assertEquals(parsed, parse(kept.joinToString("\n")))
        assertTrue(kept.none { "movie" in it || "film" in it || "Films" in it || "####" in it }, "$kept")
    }

    @Test
    fun theFirstChannelsComeBeforeTheRest() {
        val shown = ArrayList<Int>()
        parse((1..1_000).joinToString("\n") { "http://tv.test/$it.ts" }, onChannels = { shown += it.size })
        assertEquals(listOf(200, 400, 800), shown)
    }

    @Test
    fun readsNamesLogosGroupsAndGuideIds() {
        val playlist = parse(
            """
            #EXTM3U url-tvg="http://guide.test/a.xml, http://guide.test/b.xml.gz"
            #EXTINF:-1 tvg-id="one.test" tvg-logo="http://logo.test/1.png" group-title="News, local",Channel One, the first
            http://tv.test/1.m3u8?token=x
            #EXTINF:-1,Channel Two
            #EXTGRP:Sport
            http://tv.test/2
            """,
        )
        assertEquals(listOf("http://guide.test/a.xml", "http://guide.test/b.xml.gz"), playlist.guideUrls)
        val (one, two) = playlist.channels
        assertEquals("Channel One, the first", one.name)
        assertEquals("one.test", one.guideId)
        assertEquals("http://logo.test/1.png", one.logoUrl)
        assertEquals("News, local", one.group)
        assertEquals("hls", one.streamType)
        assertEquals("Sport", two.group)
        assertNull(two.streamType)
    }

    @Test
    fun readsHeadersOfEachKindForTheirChannelOnly() {
        val channels = parse(
            """
            #EXTM3U
            #EXTINF:-1,A
            #EXTVLCOPT:http-user-agent=Agent/1
            #EXTVLCOPT:http-referrer=http://site.test/
            http://tv.test/a
            #EXTINF:-1,B
            #EXTHTTP:{"Cookie":"a=1","Origin":"http://site.test"}
            http://tv.test/b
            #EXTINF:-1,C
            http://tv.test/c|Referer=http://site.test/&User-Agent=Agent/2
            """,
        ).channels
        assertEquals(mapOf("User-Agent" to "Agent/1", "Referer" to "http://site.test/"), channels[0].headers)
        assertEquals(mapOf("User-Agent" to LiveTvUserAgent, "Cookie" to "a=1", "Origin" to "http://site.test"), channels[1].headers)
        assertEquals(mapOf("User-Agent" to "Agent/2", "Referer" to "http://site.test/"), channels[2].headers)
        assertEquals("http://tv.test/c", channels[2].streamUrl)
    }

    @Test
    fun leavesOutFilmsHeadingsRepeatsAndOtherSchemes() {
        val channels = parse(
            """
            #EXTM3U
            #EXTINF:-1,#### NEWS ####
            http://tv.test/heading
            #EXTINF:-1,A
            http://tv.test/a
            #EXTINF:-1,A again
            http://tv.test/a
            #EXTINF:-1,Film
            http://tv.test/movie/u/p/1.mkv
            #EXTINF:-1,File
            file:///data/secret
            """,
        ).channels
        assertEquals(listOf("A"), channels.map { it.name })
    }

    @Test
    fun aStreamIsNotAListOfChannels() {
        assertTrue(parse("#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:4,\nsegment1.ts").isStream)
        assertFalse(parse("<html>Not found</html>").isStream)
        assertTrue(parse("<html>Not found</html>").channels.isEmpty())
    }

    @Test
    fun channelIdsAreStableAndDoNotShowTheLogin() {
        val url = "http://tv.test/live/someuser/somepassword/12.ts"
        val id = liveTvChannelId("list", url)
        assertEquals(id, liveTvChannelId("list", url))
        assertFalse(id == liveTvChannelId("other", url))
        assertFalse("some" in id)
        assertFalse("tv.test" in id)
    }

    @Test
    fun findsTheGuideNextToAGetPhpLink() {
        assertEquals(
            "http://tv.test:8080/xmltv.php?username=u&password=p",
            guideUrlBeside("http://tv.test:8080/get.php?username=u&password=p&type=m3u_plus&output=ts"),
        )
        assertNull(guideUrlBeside("http://tv.test/list.m3u"))
    }

    @Test
    fun typedLinksGetASchemeAndNamesNeverHoldTheLogin() {
        assertEquals("http://tv.test/list.m3u", webLink(" tv.test/list.m3u "))
        assertEquals("https://tv.test/a", webLink("https://tv.test/a"))
        assertNull(webLink("ftp://tv.test/a"))
        assertNull(webLink("hello"))
        assertEquals("tv.test", hostOf("http://user:secret@www.tv.test:8080/get.php?username=u"))
    }
}
