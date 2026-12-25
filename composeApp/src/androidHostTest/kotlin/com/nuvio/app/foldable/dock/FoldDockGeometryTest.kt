package com.nuvio.app.foldable.dock

import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FoldDockGeometryTest {
    private val geometry = FoldDockGeometry.fitting(count = 4, available = 800.dp)

    @Test
    fun `a position and its centre lead back to each other, across the gap too`() {
        listOf(0f, 0.4f, 1f, 2f, 2.5f, 3f).forEach { position ->
            val back = geometry.positionAt(geometry.centerOf(position))
            assertTrue(abs(back - position) < 0.001f, "$position came back as $back")
        }
    }

    @Test
    fun `a finger past either end stays on the first or last item`() {
        assertEquals(0f, geometry.positionAt((-40).dp))
        assertEquals(3f, geometry.positionAt(geometry.height + 40.dp))
    }

    @Test
    fun `short windows shrink the items, never below a 48 dp target`() {
        assertEquals(60.dp, geometry.itemHeight)
        val short = FoldDockGeometry.fitting(count = 4, available = 250.dp)
        assertTrue(short.itemHeight in 48.dp..60.dp && short.height <= 250.dp, "was $short, ${short.height} tall")
        assertEquals(48.dp, FoldDockGeometry.fitting(count = 4, available = 100.dp).itemHeight)
    }

    @Test
    fun `the dock centres on the thumb line and stays inside its space`() {
        assertEquals(56.dp * 10 - 100.dp, foldDockTop(top = 0.dp, bottom = 1000.dp, height = 200.dp))
        assertEquals(30.dp, foldDockTop(top = 20.dp, bottom = 240.dp, height = 210.dp))
        assertEquals(20.dp, foldDockTop(top = 20.dp, bottom = 200.dp, height = 300.dp))
    }
}
