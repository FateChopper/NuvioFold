package com.nuvio.app.core.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

val LocalVerticalBarPadding = compositionLocalOf { PaddingValues() }
val LocalVerticalBarWidth = compositionLocalOf { 0.dp }

/** Added up as it is read, for a bar that moves. */
@Composable
fun PaddingValues.withVerticalBar(): PaddingValues = PaddingSum(this, LocalVerticalBarPadding.current)

private data class PaddingSum(private val content: PaddingValues, private val bar: PaddingValues) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) =
        content.calculateLeftPadding(layoutDirection) + bar.calculateLeftPadding(layoutDirection)
    override fun calculateRightPadding(layoutDirection: LayoutDirection) =
        content.calculateRightPadding(layoutDirection) + bar.calculateRightPadding(layoutDirection)
    override fun calculateTopPadding() = content.calculateTopPadding()
    override fun calculateBottomPadding() = content.calculateBottomPadding()
}

@Composable
fun centeredVerticalBarPadding(minimum: Dp = 0.dp): PaddingValues {
    val verticalBar = LocalVerticalBarPadding.current
    val layoutDirection = LocalLayoutDirection.current
    return PaddingValues(
        horizontal = maxOf(
            minimum,
            verticalBar.calculateStartPadding(layoutDirection),
            verticalBar.calculateEndPadding(layoutDirection),
        ),
    )
}

@Composable
fun verticalBarWidth(): Dp = LocalVerticalBarWidth.current
