package com.nuvio.app.features.player.upscale

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExoUpscalerTest {
    private val device = UpscaleDevice(UpscaleModel.entries.associateWith { 1f }, Long.MAX_VALUE)
    private val video = UpscaleVideo(1280, 720, 24f, hdr = false)
    private var hot = false

    private fun upscaler() = ExoUpscaler(UpscaleMode.Auto, anime = false, { hot }, device)

    @Test
    fun `asks for one rebuild, not one per track change`() {
        val upscaler = upscaler()
        assertTrue(upscaler.onVideoSelected(listOf(video), 2160, 1856))
        assertFalse(upscaler.onVideoSelected(listOf(video), 2160, 1856))
        assertNotNull(upscaler.request)
    }

    @Test
    fun `a video that gains nothing keeps the direct path`() {
        val upscaler = upscaler()
        assertFalse(upscaler.onVideoSelected(listOf(video.copy(hdr = true)), 2160, 1856))
        assertNull(upscaler.request)
        assertEquals(UpscaleChoice.Hdr, upscaler.choice)
    }

    @Test
    fun `a GPU failure ends upscaling once, and never without it`() {
        val upscaler = upscaler()
        assertFalse(upscaler.giveUp())
        upscaler.onVideoSelected(listOf(video), 2160, 1856)
        assertTrue(upscaler.giveUp())
        assertFalse(upscaler.giveUp())
        assertFalse(upscaler.onVideoSelected(listOf(video), 2160, 1856))
    }

    @Test
    fun `heat ends upscaling once, for the rest of the video`() {
        val upscaler = upscaler()
        upscaler.onVideoSelected(listOf(video), 2160, 1856)
        assertFalse(upscaler.stopIfRestNeeded())
        hot = true
        assertTrue(upscaler.stopIfRestNeeded())
        assertFalse(upscaler.stopIfRestNeeded())
        hot = false
        assertFalse(upscaler.onVideoSelected(listOf(video), 2160, 1856))
        assertEquals(UpscaleChoice.Resting, upscaler.choice)
    }
}
