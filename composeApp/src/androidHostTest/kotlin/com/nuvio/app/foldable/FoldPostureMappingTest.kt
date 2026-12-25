package com.nuvio.app.foldable

import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.FoldingFeature.Orientation.Companion.HORIZONTAL
import androidx.window.layout.FoldingFeature.Orientation.Companion.VERTICAL
import androidx.window.layout.FoldingFeature.State.Companion.FLAT
import androidx.window.layout.FoldingFeature.State.Companion.HALF_OPENED
import androidx.window.testing.layout.TestWindowLayoutInfo
import com.nuvio.app.core.ui.Fold
import com.nuvio.app.core.ui.FoldPosture
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FoldPostureMappingTest {
    private val density = Density(2f)

    @Test
    fun `no folding feature maps to null`() {
        assertNull(TestWindowLayoutInfo(emptyList()).toFoldPosture(Offset.Zero, density))
    }

    @Test
    fun `flat fold is not a tabletop fold`() {
        val posture = TestWindowLayoutInfo(listOf(fold(FLAT, HORIZONTAL, 0, 1000, 1000, 1000)))
            .toFoldPosture(Offset.Zero, density)!!

        assertEquals(FoldPosture.State.Flat, posture.state)
        assertFalse(posture.isSeparating)
        assertNull(posture.toFold())
    }

    @Test
    fun `half-opened horizontal hinge maps to dp relative to the root`() {
        val posture = fold(HALF_OPENED, HORIZONTAL, 0, 980, 1000, 1020).toFoldPosture(Offset(0f, 100f), density)

        assertEquals(FoldPosture.Orientation.Horizontal, posture.orientation)
        assertEquals(DpRect(0.dp, 440.dp, 500.dp, 460.dp), posture.hinge)
        assertTrue(posture.isSeparating)
        assertEquals(Fold(top = 440.dp, bottom = 460.dp), posture.toFold())
    }

    @Test
    fun `half-opened vertical hinge is book posture without a tabletop fold`() {
        val posture = fold(HALF_OPENED, VERTICAL, 490, 0, 510, 2000).toFoldPosture(Offset.Zero, density)

        assertEquals(FoldPosture.Orientation.Vertical, posture.orientation)
        assertEquals(DpRect(245.dp, 0.dp, 255.dp, 1000.dp), posture.hinge)
        assertTrue(posture.isHalfOpened)
        assertNull(posture.toFold())
    }

    // android.graphics.Rect is a stub on the host JVM, so its public fields are set on a mock.
    private fun fold(
        state: FoldingFeature.State,
        orientation: FoldingFeature.Orientation,
        left: Int, top: Int, right: Int, bottom: Int,
    ): FoldingFeature {
        val rect = mockk<Rect>().also {
            it.left = left
            it.top = top
            it.right = right
            it.bottom = bottom
        }
        return mockk {
            every { this@mockk.state } returns state
            every { this@mockk.orientation } returns orientation
            every { bounds } returns rect
            every { isSeparating } returns (state == HALF_OPENED)
            every { occlusionType } returns FoldingFeature.OcclusionType.NONE
        }
    }
}
