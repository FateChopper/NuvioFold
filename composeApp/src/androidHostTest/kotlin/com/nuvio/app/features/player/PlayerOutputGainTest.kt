package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerOutputGainTest {

    @Test
    fun fullGainWithoutAmplificationIsFullVolume() {
        assertEquals(100.0, mpvVolume(0, 1f))
    }

    @Test
    fun gainScalesTheVolume() {
        assertEquals(50.0, mpvVolume(0, 0.5f))
    }

    @Test
    fun gainIsClamped() {
        assertEquals(100.0, mpvVolume(0, 2f))
        assertEquals(0.0, mpvVolume(0, -1f))
    }

    @Test
    fun gainScalesOnTopOfAmplification() {
        assertEquals(mpvVolume(6, 1f) / 2, mpvVolume(6, 0.5f), 1e-9)
    }

    @Test
    fun amplificationSetAfterTheGainKeepsTheGain() {
        val volume = MpvVolume()
        volume.withGain(0.5f)
        assertEquals(mpvVolume(6, 0.5f), volume.withAmplification(6))
    }

    @Test
    fun gainSetAfterAmplificationKeepsTheAmplification() {
        val volume = MpvVolume()
        volume.withAmplification(6)
        assertEquals(mpvVolume(6, 0.25f), volume.withGain(0.25f))
        assertEquals(mpvVolume(6, 1f), volume.withGain(1f))
    }
}
