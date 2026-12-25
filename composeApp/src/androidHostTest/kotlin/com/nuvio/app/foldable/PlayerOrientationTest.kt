package com.nuvio.app.foldable

import kotlin.test.Test
import kotlin.test.assertEquals

/** Large screens ignore orientation requests from Android 16, so the player only asks on small ones. */
class PlayerOrientationTest {
    @Test
    fun `the fold cover screen flat locks to landscape`() =
        assertEquals(PlayerOrientationLock.Landscape, playerOrientationLock(360, inMultiWindow = false, halfOpened = false))

    @Test
    fun `the flip inner screen in tabletop follows the sensor`() =
        assertEquals(PlayerOrientationLock.Sensor, playerOrientationLock(412, inMultiWindow = false, halfOpened = true))

    @Test
    fun `the fold inner screen flat makes no request`() =
        assertEquals(PlayerOrientationLock.None, playerOrientationLock(840, inMultiWindow = false, halfOpened = false))

    @Test
    fun `the fold inner screen in book posture makes no request`() =
        assertEquals(PlayerOrientationLock.None, playerOrientationLock(840, inMultiWindow = false, halfOpened = true))

    @Test
    fun `multi-window makes no request`() =
        assertEquals(PlayerOrientationLock.None, playerOrientationLock(360, inMultiWindow = true, halfOpened = false))
}
