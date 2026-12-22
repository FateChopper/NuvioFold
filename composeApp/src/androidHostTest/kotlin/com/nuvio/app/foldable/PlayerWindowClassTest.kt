package com.nuvio.app.foldable

import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.screens.FoldDevice
import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerWindowClassTest {
    @Test
    fun `a window narrower than 412 dp is compact`() {
        assertEquals(PlayerWindowClass.Compact, playerWindowClass(411.dp, 900.dp))
        assertEquals(PlayerWindowClass.Compact, playerWindowClass(280.dp, 900.dp))
        assertEquals(PlayerWindowClass.Full, playerWindowClass(412.dp, 900.dp))
        assertEquals(PlayerWindowClass.Full, playerWindowClass(480.dp, 900.dp))
    }

    @Test
    fun `a window shorter than 200 dp is a strip, however wide or narrow`() {
        assertEquals(PlayerWindowClass.Strip, playerWindowClass(900.dp, 199.dp))
        assertEquals(PlayerWindowClass.Strip, playerWindowClass(300.dp, 150.dp))
        assertEquals(PlayerWindowClass.Full, playerWindowClass(900.dp, 200.dp))
        assertEquals(PlayerWindowClass.Compact, playerWindowClass(300.dp, 200.dp))
    }

    @Test
    fun `every player window of the device matrix is full`() {
        FoldDevice.entries.forEach { device ->
            val window = device.playerWindow
            assertEquals(
                PlayerWindowClass.Full,
                playerWindowClass(window.widthDp.dp, window.heightDp.dp),
                "$device's player window ${window.widthDp} × ${window.heightDp}",
            )
        }
    }
}
