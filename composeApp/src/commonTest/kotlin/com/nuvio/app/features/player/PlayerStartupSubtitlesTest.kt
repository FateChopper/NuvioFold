package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamSubtitle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerStartupSubtitlesTest {
    @Test
    fun localUriDetectionMatchesFileAndContentSchemes() {
        assertTrue("file:///storage/emulated/0/Movie.en.srt".isLocalSubtitleUri())
        assertTrue("content://downloads/captions.vtt".isLocalSubtitleUri())
        assertTrue("android.resource://com.nuvio.app/raw/sample".isLocalSubtitleUri())
        assertTrue("/storage/emulated/0/Movie.en.srt".isLocalSubtitleUri())
        assertFalse("https://opensubtitles.example/download/12345".isLocalSubtitleUri())
        assertFalse("http://example.com/sub.srt".isLocalSubtitleUri())
    }

    @Test
    fun remoteStreamSidecarsJoinTheAddonPoolWithoutReplacingFetchedAddons() {
        val fetched = listOf(
            AddonSubtitle(
                id = "addon-en",
                url = "https://addon.example/en.srt",
                language = "en",
                display = "English",
                addonName = "OpenSubtitles",
            ),
        )
        val merged = mergeStreamAndAddonSubtitles(
            addonSubtitles = fetched,
            streamSubtitles = listOf(
                StreamSubtitle(
                    url = "https://stream.example/en.srt",
                    language = "en",
                    name = "Stream English",
                ),
                StreamSubtitle(
                    url = "file:///storage/Movie.en.srt",
                    language = "en",
                    name = "Downloaded",
                ),
            ),
        )

        assertEquals(
            listOf("https://stream.example/en.srt", "https://addon.example/en.srt"),
            merged.map { it.url },
        )
    }

    @Test
    fun addonsMayOnlyNameRemoteSubtitles() {
        assertTrue("https://addon.example/en.srt".isRemoteSubtitleUrl())
        assertTrue(" HTTP://addon.example/en.srt".isRemoteSubtitleUrl())
        for (url in listOf(
            "file:///data/data/com.nuviofold.mobile/shared_prefs/auth.xml",
            "content://com.nuviofold.mobile.provider/x",
            "data:text/plain;base64,MQ==",
            "/dev/zero",
            "fd://3",
            "",
        )) assertFalse(url.isRemoteSubtitleUrl(), url)
    }

    @Test
    fun localAddonUrlsNeverReachThePlayer() {
        fun addon(url: String) = AddonSubtitle(id = url, url = url, language = "en", display = "English", addonName = "Hostile")
        val safe = addon("https://addon.example/en.srt")
        val merged = mergeStreamAndAddonSubtitles(
            addonSubtitles = listOf(addon("file:///data/data/com.nuviofold.mobile/files/x"), safe, addon("content://x/y")),
            streamSubtitles = emptyList(),
        )
        assertEquals(listOf(safe), merged)
        val withStream = mergeStreamAndAddonSubtitles(
            addonSubtitles = listOf(addon("file:///etc/hosts"), safe),
            streamSubtitles = listOf(StreamSubtitle(url = "https://stream.example/en.srt", language = "en", name = "Stream")),
        )
        assertEquals(listOf("https://stream.example/en.srt", safe.url), withStream.map { it.url })
    }
}
