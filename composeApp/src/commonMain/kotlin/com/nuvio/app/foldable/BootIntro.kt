package com.nuvio.app.foldable

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio

/** Draws the launch logo: animated while `playing`, still afterwards. Calls `onFinished` when the animation has ended or can't play. */
internal typealias BootAnimation = @Composable (playing: Boolean, onFinished: () -> Unit) -> Unit

/** Replaces [LaunchAnimation] where it can play. */
internal val LocalBootAnimation = staticCompositionLocalOf<BootAnimation?> { null }

/** The height of the mark inside the 220 dp animation. */
internal val BootLogoHeight = 160.dp

/** The animation's opaque background, also the system splash's. */
internal val BootBackground = Color(0xFF0D0D0D)

/**
 * The launch screen around a [BootAnimation]: its own background, fading to the theme's afterwards (black on AMOLED); a
 * tap or Back skips it; while the fold is bent, the content sits in the start or top pane.
 */
@Composable
internal fun Modifier.bootIntro(playing: Boolean, onSkip: () -> Unit, backgroundAlpha: () -> Float): Modifier {
    PlatformBackHandler(enabled = playing, onBack = onSkip)
    val background by animateColorAsState(
        if (playing) BootBackground else MaterialTheme.nuvio.colors.background,
        tween(NuvioTokens.Motion.slowMillis),
    )
    return drawBehind { drawRect(background, alpha = backgroundAlpha()) }
        .then(if (playing) Modifier.pointerInput(onSkip) { detectTapGestures { onSkip() } } else Modifier)
        .foldPane(startPane = true)
}
