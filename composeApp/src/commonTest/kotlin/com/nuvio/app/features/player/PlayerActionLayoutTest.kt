package com.nuvio.app.features.player

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerActionLayoutTest {
    @Test
    fun wideBarKeepsFiveActionsBeforeTheMoreToggle() {
        assertEquals(5, collapsedActionCount(actionCount = 5, slots = 8))
        assertEquals(5, collapsedActionCount(actionCount = 7, slots = 8))
    }

    @Test
    fun narrowBarGivesTheLastSlotToTheMoreToggle() {
        assertEquals(3, collapsedActionCount(actionCount = 5, slots = 4))
        assertEquals(4, collapsedActionCount(actionCount = 4, slots = 4))
    }

    @Test
    fun actionGridFitsOneRowWhenWide() {
        assertEquals(5, actionGridColumns(count = 5, width = 868.dp))
    }

    @Test
    fun actionGridBalancesRowsWhenNarrow() {
        assertEquals(3, actionGridColumns(count = 5, width = 380.dp))
        assertEquals(4, actionGridColumns(count = 8, width = 380.dp))
        assertEquals(3, actionGridColumns(count = 9, width = 380.dp))
    }
}
