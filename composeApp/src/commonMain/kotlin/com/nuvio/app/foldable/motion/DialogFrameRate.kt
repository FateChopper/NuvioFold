package com.nuvio.app.foldable.motion

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.preferredFrameRate
import com.nuvio.app.FoldOptions

/** Asks for the browsing rate whenever a sheet or dialog moves; over a video it asks for nothing. */
@Composable
internal fun Modifier.dialogFrameRate(): Modifier =
    FoldOptions.dialogRate.let { if (it > 0f) preferredFrameRate(it) else this }
