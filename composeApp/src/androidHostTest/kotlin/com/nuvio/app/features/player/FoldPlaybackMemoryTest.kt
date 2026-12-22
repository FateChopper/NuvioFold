package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FoldPlaybackMemoryTest {
    private var stored: String? = null
    private val memory = FoldPlaybackMemory(load = { stored }, save = { stored = it })

    @Test
    fun `a speed chosen in one series starts its next episode and no other title`() {
        memory.rememberSpeed(seriesId = null, speed = 2f, holdingSpeed = false, inWatchParty = false)
        assertNull(stored, "A movie's speed is not remembered")

        memory.choose("series-a", 1.5f)

        assertEquals(1.5f, memory.seriesSpeed("series-a"))
        assertNull(memory.seriesSpeed("series-b"))
    }

    @Test
    fun `hold-to-speed and Watch Party rates are never remembered`() {
        memory.choose("series-a", 1.25f)

        memory.rememberSpeed("series-a", 2f, holdingSpeed = true, inWatchParty = false)
        memory.rememberSpeed("series-a", 1.05f, holdingSpeed = false, inWatchParty = true)
        memory.rememberSpeed("series-b", 2f, holdingSpeed = false, inWatchParty = true)

        assertEquals(1.25f, memory.seriesSpeed("series-a"))
        assertNull(memory.seriesSpeed("series-b"))
    }

    @Test
    fun `the 201st series evicts the least recently set one`() {
        repeat(FoldPlaybackMemory.MaxSeries) { memory.choose("series-$it", 1.5f) }
        memory.choose("series-0", 1.25f)

        memory.choose("series-new", 2f)

        assertEquals(1.25f, memory.seriesSpeed("series-0"))
        assertNull(memory.seriesSpeed("series-1"))
        assertEquals(2f, memory.seriesSpeed("series-new"))
    }

    @Test
    fun `aspect classes split at 0_8 and 1_25`() {
        assertEquals(FoldAspectClass.Square, FoldAspectClass.of(840f, 900f))
        assertEquals(FoldAspectClass.Tall, FoldAspectClass.of(360f, 800f))
        assertEquals(FoldAspectClass.Square, FoldAspectClass.of(900f, 760f))
        assertEquals(FoldAspectClass.Wide, FoldAspectClass.of(800f, 360f))
    }

    @Test
    fun `each aspect class keeps its own resize mode`() {
        memory.rememberResizeMode(FoldAspectClass.Wide, PlayerResizeMode.Zoom)
        memory.rememberResizeMode(FoldAspectClass.Square, PlayerResizeMode.Fill)

        assertEquals(PlayerResizeMode.Fill, memory.resizeMode(FoldAspectClass.Square))
        assertEquals(PlayerResizeMode.Zoom, memory.resizeMode(FoldAspectClass.Wide))
        assertNull(memory.resizeMode(FoldAspectClass.Tall), "Tall falls back to the settings default")
    }

    @Test
    fun `unreadable data reads as empty`() {
        stored = "not json"

        assertNull(memory.seriesSpeed("series-a"))
        assertNull(memory.resizeMode(FoldAspectClass.Wide))
    }

    private fun FoldPlaybackMemory.choose(seriesId: String, speed: Float) =
        rememberSpeed(seriesId, speed, holdingSpeed = false, inWatchParty = false)
}
