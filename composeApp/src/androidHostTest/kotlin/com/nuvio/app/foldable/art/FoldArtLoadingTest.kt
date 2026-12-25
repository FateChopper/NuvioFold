package com.nuvio.app.foldable.art

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.compose.AsyncImage
import coil3.decode.DataSource
import coil3.Uri
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.memory.MemoryCache
import coil3.request.Options
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Size
import coil3.size.pxOrElse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertIs

@OptIn(DelicateCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w800dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldArtLoadingTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()

    @After
    fun reset() = SingletonImageLoader.reset()

    @Test
    fun `TMDB art comes from the smallest file that fills the box`() {
        assertEquals("${Tmdb}w500/a.jpg", foldArtUrl("${Tmdb}w500/a.jpg", 467, 700))
        assertEquals("${Tmdb}w780/a.jpg", foldArtUrl("${Tmdb}w500/a.jpg", 620, 930))
        assertEquals("${Tmdb}original/a.jpg", foldArtUrl("${Tmdb}w500/a.jpg", 1080, 1620))
        assertEquals("${Tmdb}w1280/a.jpg", foldArtUrl("${Tmdb}w1280/a.jpg", 1200, 600))
        assertEquals("${Tmdb}original/a.jpg", foldArtUrl("${Tmdb}w1280/a.jpg", 1092, 2344), "a tall pane cuts a wide picture")
        assertEquals("https://example.com/w500/a.jpg", foldArtUrl("https://example.com/w500/a.jpg", 2000, 2000))
    }

    @Test
    fun `sizes step up, and stop at 4K`() {
        assertEquals(Size(512, 767), foldArtSize(367, 550))
        assertEquals(foldArtSize(467, 700).width, foldArtSize(367, 550).width, "a poster of the cover also serves the inner screen")
        assertEquals(Size(96, 96), foldArtSize(96, 96))
        assertEquals(3840, foldArtSize(5000, 2000).width.pxOrElse { 0 })
    }

    @Test
    fun `without the larger file the one at the address is loaded`() = runBlocking {
        val asked = mutableListOf<Any>()
        val loader = loader { chain ->
            asked += chain.request.data
            if ("original" in chain.request.data.toString()) ErrorResult(null, chain.request, Exception()) else picture(chain, 4)
        }
        val result = loader.execute(ImageRequest.Builder(context).data("${Tmdb}w500/a.jpg").size(1080, 1620).build())
        assertIs<SuccessResult>(result)
        assertEquals(listOf<Any>("${Tmdb}original/a.jpg", "${Tmdb}w500/a.jpg"), asked)
    }

    /** A fold changes the size of a poster: the picture in memory shows until the one in the new size has loaded. */
    @Test
    fun `a poster keeps its picture while it loads in another size`() {
        val file = context.cacheDir.resolve("poster.png").apply {
            outputStream().use { bitmap(1600).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val url = "file://${file.path}"
        val gate = CompletableDeferred<Unit>()
        val loader = loader { chain ->
            if (chain.size.width.pxOrElse { 0 } > 512) gate.await()
            chain.proceed()
        }
        SingletonImageLoader.setUnsafe(loader)
        var unfolded by mutableStateOf(false)
        compose.setContent {
            if (unfolded) AsyncImage(url, null, Modifier.testTag("inner").size(400.dp)) else AsyncImage(url, null, Modifier.testTag("cover").size(200.dp))
        }
        compose.waitUntil(5_000) { middle("cover") == Color.RED }
        unfolded = true
        compose.waitForIdle()
        assertEquals(Color.RED, middle("inner"), "blank while the larger picture loads")
        gate.complete(Unit)
    }

    /** Coil sizes a picture for its first box only, so a hero that unfolds would be drawn from the cover's pixels. */
    @Test
    fun `a hero is asked for again when it unfolds`() {
        val asked = mutableListOf<Int>()
        SingletonImageLoader.setUnsafe(loader { chain -> picture(chain, 8).also { asked += chain.size.width.pxOrElse { 0 } } })
        var side by mutableStateOf(300.dp)
        compose.setContent {
            val box = remember { FoldArtBox(1f) }
            AsyncImage(box.request("https://example.com/hero.jpg"), null, with(box) { Modifier.size(side).measured() })
        }
        compose.waitUntil(5_000) { asked.isNotEmpty() }
        side = 700.dp
        compose.waitForIdle()
        compose.waitUntil(5_000) { asked.size > 1 }
        assertEquals(listOf(768, 1536), asked)
    }

    /** Coil hands out any picture in memory that was not scaled down, so the small file must not stand in for the large one. */
    @Test
    fun `a poster in memory does not keep a hero from its larger file`() = runBlocking {
        val asked = mutableListOf<String>()
        val loader = loader { chain -> chain.proceed() }.newBuilder().components {
            add(FoldArtInterceptor())
            add(object : Fetcher.Factory<Uri> {
                override fun create(data: Uri, options: Options, imageLoader: ImageLoader) = Fetcher {
                    asked += data.toString()
                    ImageFetchResult(bitmap(500).asImage(), isSampled = false, dataSource = DataSource.NETWORK)
                }
            })
        }.build()
        suspend fun load(width: Int, height: Int, own: String? = null) = loader.execute(
            ImageRequest.Builder(context).data("${Tmdb}w500/a.jpg").size(width, height).precision(Precision.INEXACT).memoryCacheKey(own).diskCacheKey(own).build(),
        )
        load(300, 450)
        load(1080, 1620)
        load(1080, 1620)
        load(1080, 1620, own = "avatar")
        assertEquals(listOf("${Tmdb}w500/a.jpg", "${Tmdb}original/a.jpg", "${Tmdb}original/a.jpg"), asked)
    }

    @Test
    fun `page art does not push the posters out of memory`() {
        fun memory(bytes: Long) = MemoryCache.Builder().maxSizeBytes(bytes).weakReferencesEnabled(false).build()
        val memory = FoldArtMemory(cards = memory(20_000_000), pageArt = memory(20_000_000))
        fun put(name: String, side: Int) { memory[MemoryCache.Key(name)] = MemoryCache.Value(bitmap(side).asImage()) }
        put("poster", 500)
        repeat(4) { put("hero$it", 1600) }
        assertNotNull(memory[MemoryCache.Key("poster")])
        assertNotNull(memory[MemoryCache.Key("hero3")], "the last page's art")
        assertNull(memory[MemoryCache.Key("hero0")])
    }

    private fun middle(tag: String): Int = compose.onNodeWithTag(tag).captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2].toArgb() }

    private fun loader(network: suspend (Interceptor.Chain) -> ImageResult) = ImageLoader.Builder(context)
        .foldArt(context)
        .components {
            add(FoldArtInterceptor())
            add(Interceptor { network(it) })
        }
        .build()

    private fun picture(chain: Interceptor.Chain, side: Int) =
        SuccessResult(bitmap(side).asImage(), chain.request, DataSource.NETWORK)

    private fun bitmap(side: Int) = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }

    private companion object {
        const val Tmdb = "https://image.tmdb.org/t/p/"
    }
}
