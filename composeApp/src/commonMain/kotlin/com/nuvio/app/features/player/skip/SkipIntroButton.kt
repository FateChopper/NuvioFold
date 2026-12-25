package com.nuvio.app.features.player.skip

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.nuvio.app.foldable.motion.pressScale
import com.nuvio.app.foldable.motion.swipeAway
import com.nuvio.app.foldable.player.foldGlassOverVideo
import com.nuvio.app.foldable.player.foldPlayerGlass
import com.nuvio.app.foldable.player.foldPromptEnter
import com.nuvio.app.foldable.player.foldPromptExit
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_skip
import nuvio.composeapp.generated.resources.player_skip_intro
import nuvio.composeapp.generated.resources.player_skip_outro
import nuvio.composeapp.generated.resources.player_skip_recap
import nuvio.composeapp.generated.resources.player_skip_movie_credits
import nuvio.composeapp.generated.resources.player_skip_to_post_credits
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.withContext

private object FixedMotionDurationScale : MotionDurationScale {
    override val scaleFactor: Float = 1f
}

@Composable
fun SkipIntroButton(
    interval: SkipInterval?,
    dismissed: Boolean,
    controlsVisible: Boolean,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    skipsToPostCredits: Boolean = false,
) {
    var lastType by remember { mutableStateOf(interval?.type) }
    var lastSkipsToPostCredits by remember { mutableStateOf(skipsToPostCredits) }
    val canSkip = interval?.internalSkipAction(emptyList()) != null
    if (canSkip) {
        lastType = interval?.type
        lastSkipsToPostCredits = skipsToPostCredits
    }
    val shouldShow = canSkip && (!dismissed || controlsVisible)

    var autoHidden by remember { mutableStateOf(false) }
    var manuallyDismissed by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }

    // Reset auto-hide and progress when interval category changes (opening/ending/recap),
    // but not when the same category switches provider (e.g. op[aniskip] -> intro[chapters]).
    val intervalCategory = interval?.type?.let { segmentCategory(it) }
    LaunchedEffect(intervalCategory) {
        autoHidden = false
        manuallyDismissed = false
        progress.snapTo(0f)
    }

    LaunchedEffect(dismissed) {
        if (!dismissed) {
            if (!manuallyDismissed) {
                autoHidden = false
                progress.snapTo(0f)
            }
        } else {
            manuallyDismissed = true
        }
    }

    LaunchedEffect(shouldShow, autoHidden, controlsVisible) {
        if (shouldShow && !autoHidden && !controlsVisible) {
            withContext(FixedMotionDurationScale) {
                progress.animateTo(
                    1f,
                    animationSpec = tween(
                        durationMillis = ((1f - progress.value) * 10000).toInt().coerceAtLeast(1),
                        easing = LinearEasing,
                    ),
                )
            }
            autoHidden = true
        }
    }

    val isVisible = shouldShow && (!autoHidden || controlsVisible)

    val offsetX = remember { Animatable(0f) }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val swipeEnabled = isVisible && !controlsVisible
    val counting = !controlsVisible && !autoHidden && !dismissed
    val glass = foldGlassOverVideo()

    LaunchedEffect(isVisible, controlsVisible) {
        if (isVisible) offsetX.snapTo(0f)
    }

    AnimatedVisibility(
        visible = isVisible,
        enter = foldPromptEnter,
        exit = foldPromptExit,
        modifier = modifier,
    ) {
        val press = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .graphicsLayer { translationX = offsetX.value }
                .pressScale(press)
                .foldPlayerGlass(glass)
                .drawBehind { if (counting) drawRect(ElapsedFill, size = Size(size.width * progress.value, size.height)) }
                .swipeAway(offsetX, Orientation.Horizontal, enabled = swipeEnabled) { currentOnDismiss() }
                .semantics {
                    if (swipeEnabled) dismiss { currentOnDismiss(); true }
                }
                .clickable(press, LocalIndication.current, enabled = canSkip, role = Role.Button) { onSkip() }
                .height(52.dp)
                .padding(start = 18.dp, end = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.SkipNext, null, Modifier.size(24.dp), Color.White)
            Text(
                text = skipLabel(lastType, lastSkipsToPostCredits),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/** What has passed of the time the button stays. */
private val ElapsedFill = Color.White.copy(alpha = 0.10f)

@Composable
private fun skipLabel(type: String?, skipsToPostCredits: Boolean): String =
    when (type?.lowercase()) {
        "intro", "op", "mixed-op" -> stringResource(Res.string.player_skip_intro)
        "outro", "ed", "mixed-ed", "credits" -> stringResource(
            if (skipsToPostCredits) Res.string.player_skip_to_post_credits else Res.string.player_skip_outro,
        )
        "recap" -> stringResource(Res.string.player_skip_recap)
        "movie-credits" -> stringResource(
            if (skipsToPostCredits) Res.string.player_skip_to_post_credits else Res.string.player_skip_movie_credits,
        )
        else -> stringResource(Res.string.player_skip)
    }
