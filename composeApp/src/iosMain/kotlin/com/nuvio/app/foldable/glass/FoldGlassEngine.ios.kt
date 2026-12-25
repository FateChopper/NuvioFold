package com.nuvio.app.foldable.glass

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * iOS draws at most Frosted (haze blur + tint + rim): 31 is below the lens gate. Unverified: iOS cannot be built in the
 * Fold pipeline. Reduce Transparency and Low Power Mode are not read yet (r018).
 */
internal actual fun foldGlassSdkInt(): Int = 31

@Composable
internal actual fun rememberFoldGlassReducedBySystem(): Boolean = false

@Composable
internal actual fun rememberFoldGlassPowerSave(): Boolean = false

@Composable
internal actual fun rememberFoldGlassLens(style: FoldGlassStyle, pill: FoldGlassPill?): Modifier? = null

internal actual fun foldGlassTraceBegin(tier: FoldGlassTier) = Unit

internal actual fun foldGlassTraceEnd() = Unit

@Composable
internal actual fun FoldDialogExit() = Unit
