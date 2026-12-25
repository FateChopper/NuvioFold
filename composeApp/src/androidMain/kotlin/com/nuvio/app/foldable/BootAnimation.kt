package com.nuvio.app.foldable

import android.content.res.Resources
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.LocalLaunchAnimationLoading
import com.nuvio.app.R
import com.nuvio.app.features.settings.AppIconOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.app_brand_name
import nuvio.composeapp.generated.resources.launch_symbol
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.coroutines.resume

/** Past this the static logo shows instead, so a slow decode never delays the start. */
private const val DecodeLimitMs = 150L

/** The 1.2 s animation slows down rather than dropping frames, so it gets this long at most. */
private const val PlayLimitMs = 1_400L

private var played = false

/**
 * The rendered intro for [icon], or null to keep [LaunchAnimation]: it exists in the original colours only and needs API 28.
 * It moves once per process; a warm start and a launch from a link show the still logo and go straight on.
 */
internal fun bootAnimation(icon: AppIconOption, fromLink: Boolean): BootAnimation? {
    if (Build.VERSION.SDK_INT < 28 || icon != AppIconOption.ORIGINAL) return null
    val animate = bootAnimationMoves(played, fromLink)
    played = true
    return { playing, onFinished -> BootLogo(playing, onFinished, if (animate) ::decodeBootAnimation else null) }
}

/** Whether the logo moves: only on the first start of the process, and not when a link opened the app. */
internal fun bootAnimationMoves(played: Boolean, fromLink: Boolean): Boolean = !played && !fromLink

/** [decode] is called off the main thread; null shows the still logo only. */
@RequiresApi(28)
@Composable
internal fun BootLogo(playing: Boolean, onFinished: () -> Unit, decode: ((Resources) -> AnimatedImageDrawable)?) {
    val currentOnFinished by rememberUpdatedState(onFinished)
    val resources = LocalResources.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(decode != null) }
    var animation by remember { mutableStateOf<AnimatedImageDrawable?>(null) }
    val setLoading = LocalLaunchAnimationLoading.current
    if (playing && loading && setLoading != null) {
        DisposableEffect(setLoading) {
            setLoading(true)
            onDispose { setLoading(false) }
        }
    }
    if (playing) {
        LaunchedEffect(Unit) {
            if (decode != null) {
                // In the outer scope, as the limit can't interrupt a decode; timed off the main thread, busy at startup.
                val decoding = scope.async(Dispatchers.IO) { runCatching { decode(resources) }.getOrNull() }
                animation = withContext(Dispatchers.Default) { withTimeoutOrNull(DecodeLimitMs) { decoding.await() } }
                loading = false
            }
            animation?.let {
                lifecycle.currentStateFlow.first { state -> state == Lifecycle.State.RESUMED }
                withFrameNanos { }
                withTimeoutOrNull(PlayLimitMs) { it.playOnce() }
            }
            currentOnFinished()
        }
    }

    val name = stringResource(Res.string.app_brand_name)
    val modifier = Modifier.size(220.dp)
    val moving = animation.takeIf { playing }
    if (moving == null) {
        Image(painterResource(Res.drawable.launch_symbol), name, modifier)
    } else {
        AndroidView(
            factory = { context -> ImageView(context).apply { setImageDrawable(moving) } },
            modifier = modifier.semantics { contentDescription = name },
        )
    }
}

@RequiresApi(28)
private fun decodeBootAnimation(resources: Resources): AnimatedImageDrawable {
    val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(resources, R.raw.nuvio_boot))
    return (drawable as AnimatedImageDrawable).apply { repeatCount = 0 }
}

@RequiresApi(28)
private suspend fun AnimatedImageDrawable.playOnce() {
    try {
        suspendCancellableCoroutine { ended ->
            registerAnimationCallback(object : Animatable2.AnimationCallback() {
                override fun onAnimationEnd(drawable: Drawable?) {
                    // The end is posted, so it can still arrive after a skip or the time limit.
                    if (ended.isActive) ended.resume(Unit)
                }
            })
            start()
        }
    } finally {
        clearAnimationCallbacks()
        stop()
    }
}
