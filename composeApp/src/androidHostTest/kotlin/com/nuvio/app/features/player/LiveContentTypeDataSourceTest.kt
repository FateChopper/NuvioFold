package com.nuvio.app.features.player

import android.app.Application
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveContentTypeDataSourceTest {
    @Test
    fun reportsWhatTheServerSaysAndWhereItLed() {
        val server = MockWebServer()
        val seen = ArrayList<Pair<String?, String>>()
        val source = LiveContentTypeDataSource.Factory(DefaultHttpDataSource.Factory()) { type, path -> seen += type to path }.createDataSource()
        fun open() {
            source.open(DataSpec(Uri.parse(server.url("/u/p/1").toString())))
            source.close()
        }
        server.enqueue(MockResponse().setHeader("Content-Type", "application/x-mpegURL").setBody("#EXTM3U"))
        open()
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/live/1.m3u8"))
        server.enqueue(MockResponse().setBody("#EXTM3U"))
        open()
        server.enqueue(MockResponse().setHeader("Content-Type", "video/mp2t").setBody("x"))
        open()
        server.shutdown()
        assertEquals(listOf("application/x-mpegURL" to "/u/p/1", null to "/live/1.m3u8", "video/mp2t" to "/u/p/1"), seen)
        assertEquals(listOf(true, true, false), seen.map { (type, path) -> isHlsResponse(type, path) })
        assertFalse(isHlsResponse(null, "/u/p/1"))
        assertTrue(isHlsResponse(null, "/A.M3U8"))
    }
}
