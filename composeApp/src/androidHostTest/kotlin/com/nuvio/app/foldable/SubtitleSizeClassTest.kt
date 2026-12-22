package com.nuvio.app.foldable

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SubtitleSizeClassTest {
    @AfterTest
    fun resetScales() = SubtitleSizeClass.entries.forEach { SubtitleSizeByClass.setScale(it, 1f) }

    @Test
    fun `the cover and a phone are COVER, the inner screen is INNER`() {
        assertEquals(SubtitleSizeClass.COVER, subtitleSizeClass(360f, 800f, tabletop = false, inPip = false))
        assertEquals(SubtitleSizeClass.COVER, subtitleSizeClass(800f, 360f, tabletop = false, inPip = false))
        assertEquals(SubtitleSizeClass.INNER, subtitleSizeClass(840f, 900f, tabletop = false, inPip = false))
        assertEquals(SubtitleSizeClass.INNER, subtitleSizeClass(600f, 900f, tabletop = false, inPip = false))
        assertEquals(SubtitleSizeClass.COVER, subtitleSizeClass(599f, 900f, tabletop = false, inPip = false))
    }

    @Test
    fun `tabletop is TABLETOP_PANE whatever the width`() {
        assertEquals(SubtitleSizeClass.TABLETOP_PANE, subtitleSizeClass(900f, 840f, tabletop = true, inPip = false))
        assertEquals(SubtitleSizeClass.TABLETOP_PANE, subtitleSizeClass(360f, 800f, tabletop = true, inPip = false))
    }

    @Test
    fun `PiP is PIP, even from tabletop`() {
        assertEquals(SubtitleSizeClass.PIP, subtitleSizeClass(240f, 135f, tabletop = false, inPip = true))
        assertEquals(SubtitleSizeClass.PIP, subtitleSizeClass(900f, 840f, tabletop = true, inPip = true))
    }

    @Test
    fun `an unset class is 1`() {
        SubtitleSizeClass.entries.forEach { assertEquals(1f, SubtitleSizeByClass.scale(it)) }
    }

    /** Only the class set changes, not the others. */
    @Test
    fun `setting COVER leaves INNER at 1`() {
        SubtitleSizeByClass.setScale(SubtitleSizeClass.COVER, 1.4f)

        assertEquals(1.4f, SubtitleSizeByClass.scale(SubtitleSizeClass.COVER))
        assertEquals(1f, SubtitleSizeByClass.scale(SubtitleSizeClass.INNER))
    }

    @Test
    fun `a scale is clamped to 0_5 to 2`() {
        SubtitleSizeByClass.setScale(SubtitleSizeClass.INNER, 3f)
        SubtitleSizeByClass.setScale(SubtitleSizeClass.PIP, 0.1f)

        assertEquals(2f, SubtitleSizeByClass.scale(SubtitleSizeClass.INNER))
        assertEquals(0.5f, SubtitleSizeByClass.scale(SubtitleSizeClass.PIP))
    }
}
