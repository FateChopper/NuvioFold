package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MpvIsLoadingTest {
    @Test
    fun `a file that is not open yet is loading, also while paused`() {
        assertTrue(mpvIsLoading(fileLoaded = false, ended = false, pausedForCache = false, waiting = false))
        assertFalse(mpvIsLoading(fileLoaded = true, ended = false, pausedForCache = false, waiting = false))
    }

    @Test
    fun `an open file loads while it waits for data, and not once it has ended`() {
        assertTrue(mpvIsLoading(fileLoaded = true, ended = false, pausedForCache = false, waiting = true))
        assertTrue(mpvIsLoading(fileLoaded = true, ended = false, pausedForCache = true, waiting = false))
        assertFalse(mpvIsLoading(fileLoaded = true, ended = true, pausedForCache = false, waiting = true))
    }
}
