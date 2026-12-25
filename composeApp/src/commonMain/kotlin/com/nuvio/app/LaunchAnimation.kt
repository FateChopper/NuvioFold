package com.nuvio.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.features.settings.AppIconOption
import com.nuvio.app.features.settings.launchSymbol
import kotlinx.coroutines.flow.first
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.app_brand_name
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

internal val LocalLaunchAnimationLoading = staticCompositionLocalOf<((Boolean) -> Unit)?> { null }

internal val LocalLaunchIcon = staticCompositionLocalOf { AppIconOption.ORIGINAL }

/** The height of the logo the animation ends on. */
internal val LaunchLogoHeight = 160.dp

private const val Pressed = 0.915f

/** The chosen icon's mark, which gives a little and springs back. */
@Composable
internal fun LaunchAnimation(onFinished: () -> Unit) {
    val currentOnFinished by rememberUpdatedState(onFinished)
    val scale = remember { Animatable(1f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        withFrameNanos { }
        scale.animateTo(Pressed, spring(stiffness = 900f))
        scale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 260f))
        currentOnFinished()
    }
    Image(
        painter = painterResource(LocalLaunchIcon.current.launchSymbol),
        contentDescription = stringResource(Res.string.app_brand_name),
        modifier = Modifier.size(220.dp).graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        },
    )
}
