package com.nuvio.app.foldable

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOutQuart
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.app_brand_name
import nuvio.composeapp.generated.resources.jetbrains_sans_bold
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.stringResource

/** Draws the launch logo: animated while `playing`, still afterwards. Calls `onFinished` when the animation has ended or can't play. */
internal typealias BootAnimation = @Composable (playing: Boolean, onFinished: () -> Unit) -> Unit

/** Replaces [LaunchAnimation] where it can play. */
internal val LocalBootAnimation = staticCompositionLocalOf<BootAnimation?> { null }

/** The height of the mark inside the 220 dp animation. */
internal val BootLogoHeight = 160.dp

/** What the name takes up under the mark, with the gap above it. */
internal val BootNameSpace = 52.dp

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

/** The app's name under the mark. It rises into place as the glass fills, and is there at once when nothing plays. */
@Composable
internal fun BootName(playing: Boolean, modifier: Modifier = Modifier) {
    val shown = remember { Animatable(if (playing) 0f else 1f) }
    LaunchedEffect(playing) {
        shown.animateTo(1f, if (playing) tween(550, delayMillis = 620, easing = EaseOutQuart) else tween(150))
    }
    Text(
        text = stringResource(Res.string.app_brand_name),
        // The mark already says the name to a screen reader.
        modifier = modifier.offset(y = (BootLogoHeight + BootNameSpace) / 2).clearAndSetSemantics { }.graphicsLayer {
            alpha = shown.value
            translationY = (1f - shown.value) * 10.dp.toPx()
        },
        color = Color.White,
        fontFamily = FontFamily(Font(Res.font.jetbrains_sans_bold, FontWeight.Bold)),
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        letterSpacing = (-0.01).em,
        maxLines = 1,
    )
}
