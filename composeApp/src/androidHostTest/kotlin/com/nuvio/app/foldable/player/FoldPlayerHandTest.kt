package com.nuvio.app.foldable.player

import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.dock.FoldDockSide
import kotlin.test.Test
import kotlin.test.assertEquals

class FoldPlayerHandTest {
    @Test
    fun `a flat inner screen follows the dock`() {
        for (side in FoldDockSide.entries) assertEquals(side, foldPlayerHand(842.dp, 758.dp, bent = false, side))
    }

    @Test
    fun `a cover, a phone, a narrow pane and a bent screen keep the controls centred`() {
        for (side in FoldDockSide.entries) {
            assertEquals(FoldDockSide.Bottom, foldPlayerHand(842.dp, 758.dp, bent = true, side))
            for ((width, height) in listOf(840.dp to 380.dp, 640.dp to 360.dp, 412.dp to 758.dp)) {
                assertEquals(FoldDockSide.Bottom, foldPlayerHand(width, height, bent = false, side))
            }
        }
    }

    @Test
    fun `the transport column rests at the thumb line but clear of the prompts and the top row`() {
        assertEquals(294.dp, foldPlayerColumnTop(height = 900.dp, column = 420.dp, line = 0.56f, top = 80.dp, barTop = 860.dp))
        assertEquals(700.dp - FoldPlayerPromptRow - 420.dp, foldPlayerColumnTop(900.dp, 420.dp, 0.56f, 80.dp, barTop = 700.dp))
        assertEquals(80.dp, foldPlayerColumnTop(600.dp, 420.dp, 0.56f, 80.dp, barTop = 500.dp))
    }
}
