package com.nuvio.app.foldable

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SubtitleSizeStoreTest {
    private var stored: String? = null
    private var writes = 0

    private fun freshStore() = SubtitleSizeStore(load = { stored }, save = { stored = it; writes++ })

    @Test
    fun `a set scale survives a fresh load, and the other classes stay 1`() {
        freshStore().setScale(SubtitleSizeClass.COVER, 1.4f)

        val reloaded = freshStore()

        assertEquals(1.4f, reloaded.scale(SubtitleSizeClass.COVER))
        assertEquals(1f, reloaded.scale(SubtitleSizeClass.INNER))
    }

    @Test
    fun `two classes are kept apart`() {
        freshStore().apply {
            setScale(SubtitleSizeClass.COVER, 1.2f)
            setScale(SubtitleSizeClass.PIP, 0.8f)
        }

        val reloaded = freshStore()

        assertEquals(1.2f, reloaded.scale(SubtitleSizeClass.COVER))
        assertEquals(0.8f, reloaded.scale(SubtitleSizeClass.PIP))
        assertEquals(1f, reloaded.scale(SubtitleSizeClass.TABLETOP_PANE))
    }

    @Test
    fun `a corrupt string loads as all 1`() {
        stored = "COVER=abc;INNER=NaN;garbage;=1.5;PIP="

        val store = freshStore()

        SubtitleSizeClass.entries.forEach { assertEquals(1f, store.scale(it), "$it") }
    }

    @Test
    fun `an unknown class is skipped and the known ones kept`() {
        stored = "XL=1.5;COVER=1.2"

        assertEquals(1.2f, freshStore().scale(SubtitleSizeClass.COVER))
    }

    @Test
    fun `a stored value out of range is clamped`() {
        stored = "COVER=9;INNER=0.1"

        val store = freshStore()

        assertEquals(2f, store.scale(SubtitleSizeClass.COVER))
        assertEquals(0.5f, store.scale(SubtitleSizeClass.INNER))
    }

    @Test
    fun `reading never writes`() {
        stored = "COVER=1.2"
        val store = freshStore()

        SubtitleSizeClass.entries.forEach { store.scale(it) }

        assertEquals(0, writes)
        assertEquals("COVER=1.2", stored)
    }

    /** Lazy: nothing is read from storage until the first scale is asked for. */
    @Test
    fun `the store loads on the first read, not when created`() {
        var loads = 0
        val store = SubtitleSizeStore(load = { loads++; "COVER=1.2" }, save = {})
        assertEquals(0, loads)

        store.scale(SubtitleSizeClass.COVER)
        store.scale(SubtitleSizeClass.INNER)

        assertEquals(1, loads)
    }

    @Test
    fun `nothing stored loads as all 1 and writes nothing`() {
        val store = freshStore()

        SubtitleSizeClass.entries.forEach { assertEquals(1f, store.scale(it)) }
        assertNull(stored)
    }
}
