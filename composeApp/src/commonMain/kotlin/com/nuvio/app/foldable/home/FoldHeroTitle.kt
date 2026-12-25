package com.nuvio.app.foldable.home

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

private const val SmallestTitle = 30
private const val TitleStep = 2

/** Titles larger than this take two lines, smaller ones three. */
private const val TwoLineTitle = 44

/** A hero's title straight on the art: as large as [largest] sp, smaller when a word or the lines don't fit. */
@Composable
internal fun FoldHeroTitle(title: String, largest: Int, maxHeight: Dp, modifier: Modifier = Modifier) {
    val base = MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.028).em)
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val size = remember(title, largest, maxHeight, constraints.maxWidth, base, density) {
            val height = with(density) { maxHeight.roundToPx() }
            (largest downTo SmallestTitle step TitleStep).firstOrNull { measurer.fits(title, base.titleSize(it), it, constraints.maxWidth, height) }
                ?: SmallestTitle
        }
        Text(
            text = title,
            style = base.titleSize(size),
            color = Color.White,
            maxLines = titleLines(size),
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun TextStyle.titleSize(size: Int) = copy(fontSize = size.sp, lineHeight = (size * 0.92f).sp)

private fun titleLines(size: Int) = if (size > TwoLineTitle) 2 else 3

private fun TextMeasurer.fits(title: String, style: TextStyle, size: Int, width: Int, height: Int): Boolean {
    if (title.split(' ').any { measure(it, style, softWrap = false).size.width > width }) return false
    val text = measure(title, style, constraints = Constraints(maxWidth = width))
    return text.lineCount <= titleLines(size) && text.size.height <= height
}
