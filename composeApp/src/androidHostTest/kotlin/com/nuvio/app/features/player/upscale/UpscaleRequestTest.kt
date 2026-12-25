package com.nuvio.app.features.player.upscale

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UpscaleRequestTest {
    private val flagship = UpscaleDevice(
        mapOf(
            UpscaleModel.ArtCnn to 6f,
            UpscaleModel.FsrcnnxHigh to 8f,
            UpscaleModel.Fsrcnnx to 4f,
            UpscaleModel.Anime4kMedium to 2.5f,
            UpscaleModel.Anime4kSmall to 1f,
        ),
        memoryBytes = 400L * 1024 * 1024,
    )
    private val budgetPhone = flagship.copy(speeds = flagship.speeds.mapValues { it.value * 10 })
    private val hd = UpscaleVideo(1280, 720, 24f, hdr = false)

    private fun request(device: UpscaleDevice = flagship, mode: UpscaleMode = UpscaleMode.Auto, anime: Boolean = false) =
        UpscaleRequest(mode, anime, outputWidth = 2160, outputHeight = 1856, device)

    @Test
    fun `film and anime get their own models`() {
        assertEquals(UpscaleChoice.Use(UpscaleModel.FsrcnnxHigh), request().choose(hd))
        assertEquals(UpscaleChoice.Use(UpscaleModel.ArtCnn), request(anime = true).choose(hd))
    }

    @Test
    fun `slower devices and battery saver get lighter models`() {
        assertEquals(UpscaleChoice.Use(UpscaleModel.Anime4kSmall), request(budgetPhone).choose(hd))
        assertEquals(UpscaleChoice.Use(UpscaleModel.Fsrcnnx), request(mode = UpscaleMode.Saver).choose(hd))
        assertEquals(UpscaleChoice.TooSlow, request(budgetPhone, UpscaleMode.Saver).choose(hd))
    }

    @Test
    fun `smoother video leaves less time per frame`() {
        assertEquals(UpscaleChoice.Use(UpscaleModel.Fsrcnnx), request().choose(hd.copy(frameRate = 60f)))
    }

    @Test
    fun `video close to the screen's size is left alone`() {
        val fullHd = UpscaleVideo(1920, 1080, 24f, hdr = false)
        assertEquals(UpscaleChoice.SharpEnough, request().choose(fullHd))
        val tv = request().copy(outputWidth = 3840, outputHeight = 2160)
        assertEquals(UpscaleChoice.Use(UpscaleModel.Fsrcnnx), tv.choose(fullHd))
    }

    @Test
    fun `HDR is never upscaled`() {
        assertEquals(UpscaleChoice.Hdr, request().choose(hd.copy(hdr = true)))
    }

    @Test
    fun `models that need too much memory or dropped frames are skipped`() {
        val smallMemory = flagship.copy(memoryBytes = 80L * 1024 * 1024)
        assertEquals(UpscaleChoice.Use(UpscaleModel.Anime4kSmall), request(smallMemory).choose(hd))
        val afterDrops = request().copy(tooSlow = setOf(UpscaleModel.FsrcnnxHigh))
        assertEquals(UpscaleChoice.Use(UpscaleModel.Fsrcnnx), afterDrops.choose(hd))
    }

    @Test
    fun `a device that runs no model reports that`() {
        assertEquals(UpscaleChoice.TooSlow, request(UpscaleDevice(emptyMap(), Long.MAX_VALUE)).choose(hd))
    }

    @Test
    fun `one hiccup is forgiven and repeated drops are not`() {
        val watch = DroppedFrameWatch()
        assertFalse(watch.onDropped(40, nowMs = 0))
        assertFalse(watch.onDropped(40, nowMs = 1_000))
        assertFalse(watch.onDropped(5, nowMs = 10_000))
        assertTrue(watch.onDropped(12, nowMs = 20_000))
        assertFalse(watch.onDropped(12, nowMs = 30_000))
    }

    @Test
    fun `measured speeds survive a restart but not an Android update`() {
        val saved = encodeSpeeds(flagship.speeds, "1 build-a")
        assertEquals(flagship.speeds, decodeSpeeds(saved, "1 build-a"))
        assertEquals(null, decodeSpeeds(saved, "1 build-b"))
        assertEquals(emptyMap(), decodeSpeeds(encodeSpeeds(emptyMap(), "k"), "k"))
    }
}
