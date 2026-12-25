package com.nuvio.app.features.player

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

    // actionGridFitsOneRowWhenWide / actionGridBalancesRowsWhenNarrow were removed in the Alpha 8 port: the tabletop
    // actions are Alpha's scrolling row (with Moments and caption tiles), so our actionGridColumns no longer exists.
}
