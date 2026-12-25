package com.nuvio.app.foldable.screens

import com.nuvio.app.features.livetv.LiveTvFiles
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.foldable.FoldProfileStorage
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.robolectric.RuntimeEnvironment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Eight invented channels with a guide, on a server of their own. */
internal class FixtureLiveTv {
    val server = MockWebServer()

    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.path) {
                "/list.m3u" -> MockResponse().setBody(playlist())
                "/guide.xml" -> MockResponse().setBody(guide())
                else -> MockResponse().setResponseCode(404)
            }
        }
        val context = RuntimeEnvironment.getApplication()
        FoldProfileStorage.initialize(context)
        LiveTvFiles.wipe(context)
        LiveTvRepository.forgetProfile(ProfileRepository.activeProfileId)
        LiveTvRepository.clearLocalState()
        LiveTvRepository.activate(ProfileRepository.activeProfileId)
    }

    fun stop() {
        LiveTvRepository.forgetProfile(ProfileRepository.activeProfileId)
        LiveTvRepository.clearLocalState()
        server.shutdown()
    }

    fun addPlaylist() = runBlocking {
        check(LiveTvRepository.add(server.url("/list.m3u").toString(), "Home channels", "") == null)
        val deadline = System.currentTimeMillis() + 10_000
        while (LiveTvRepository.state.value.guide.isEmpty) {
            check(System.currentTimeMillis() < deadline) { "no guide" }
            Thread.sleep(10)
        }
        LiveTvRepository.toggleFavourite(LiveTvRepository.state.value.channels[2].id)
    }

    private fun playlist() = buildString {
        appendLine("#EXTM3U url-tvg=\"${server.url("/guide.xml")}\"")
        Channels.forEachIndexed { index, (name, group) ->
            appendLine("#EXTINF:-1 tvg-id=\"$index\" group-title=\"$group\",$name")
            appendLine(server.url("/live/$index.ts"))
        }
    }

    private fun guide(): String {
        val format = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        fun at(minutes: Int) = format.format(Date(System.currentTimeMillis() + minutes * 60_000L))
        return Shows.withIndex().joinToString("", "<tv>", "</tv>") { (index, shows) ->
            "<programme start=\"${at(-10 * index - 5)}\" stop=\"${at(30)}\" channel=\"$index\"><title>${shows.first}</title></programme>" +
                "<programme start=\"${at(30)}\" stop=\"${at(90)}\" channel=\"$index\"><title>${shows.second}</title></programme>"
        }
    }
}

private val Channels = listOf(
    "Harbour News" to "News", "Northlight One" to "General", "Northlight Two" to "General", "Kite Kids" to "Children",
    "Summit Sport" to "Sport", "Field and Garden" to "Documentary", "Old Reel" to "Films", "Night Radio" to "Music",
)
private val Shows = listOf(
    "Morning harbour report" to "The long view", "Quiz at the pier" to "Island bakery", "The lighthouse keepers" to "Late show",
    "Paper boats" to "Story hour", "Mountain relay, live" to "Highlights", "Bees in winter" to "The allotment",
)
