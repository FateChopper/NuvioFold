package com.nuvio.app.foldable.details

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** Top and bottom; white initials keep 4.5:1 on each. */
private val InitialsColors = listOf(
    Color(0xFFB13E6C) to Color(0xFF5A1D4A),
    Color(0xFF3B63C4) to Color(0xFF1E2C6B),
    Color(0xFFA8602A) to Color(0xFF62282A),
    Color(0xFF26795F) to Color(0xFF174639),
    Color(0xFF7A4BCB) to Color(0xFF35206F),
)

/** The fill behind the initials of the person at [place] in a row, for want of a photo. Neighbours differ. */
internal fun foldInitialsFill(place: Int): Brush =
    InitialsColors[place % InitialsColors.size].let { (top, bottom) -> Brush.linearGradient(listOf(top, bottom)) }
