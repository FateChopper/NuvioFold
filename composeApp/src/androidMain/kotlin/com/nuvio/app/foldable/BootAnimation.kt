package com.nuvio.app.foldable

import android.content.res.Resources
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.R
import com.nuvio.app.features.settings.AppIconOption
import com.nuvio.app.features.settings.launchSymbol
import com.nuvio.app.foldable.motion.MarkFrame
import kotlinx.coroutines.flow.first
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.app_brand_name
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** How long the glass takes to form and catch the light. */
internal const val BootSeconds = 1.5f

/** The most one frame moves the animation on, so a busy start slows it down instead of skipping ahead. */
private const val LongestStep = 1f / 30f

/** Whatever happens, the app goes on after this. */
private const val LongestPlay = 2.5f

/** A time at which nothing in the shader moves any more. */
private const val AtRest = 9f

private var played = false

/**
 * The glass mark in [icon]'s colours, drawn live by a shader, so it has the screen's own resolution and refresh rate. Null
 * keeps [com.nuvio.app.LaunchAnimation]: the shader needs API 33.
 * It moves once per process; a warm start and a launch from a link show it still and go straight on.
 * [onFrame] is called for every frame it moves, to keep the display at its highest rate.
 */
internal fun bootAnimation(icon: AppIconOption, fromLink: Boolean, onFrame: () -> Unit = {}): BootAnimation? {
    if (Build.VERSION.SDK_INT < 33) return null
    val animate = bootAnimationMoves(played, fromLink)
    played = true
    return { playing, onFinished -> BootLogo(icon, playing, onFinished, animate, onFrame) }
}

/** Whether the logo moves: only on the first start of the process, and not when a link opened the app. */
internal fun bootAnimationMoves(played: Boolean, fromLink: Boolean): Boolean = !played && !fromLink

@RequiresApi(33)
@Composable
internal fun BootLogo(icon: AppIconOption, playing: Boolean, onFinished: () -> Unit, animate: Boolean, onFrame: () -> Unit = {}) {
    val currentOnFinished by rememberUpdatedState(onFinished)
    val currentOnFrame by rememberUpdatedState(onFrame)
    val resources = LocalResources.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val glass = remember(icon) {
        try {
            PaneOfGlass(resources, icon)
        } catch (error: IllegalArgumentException) {
            Log.w("NuvioFold", "Using the still logo on this renderer", error)
            null
        }
    }
    val moves = playing && animate && glass != null
    var time by remember { mutableFloatStateOf(if (moves) 0f else AtRest) }
    LaunchedEffect(playing) {
        if (moves) {
            lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
            val start = withFrameNanos { it }
            var last = start
            while (time < BootSeconds && last - start < LongestPlay * 1e9f) {
                withFrameNanos { now ->
                    time += ((now - last) / 1e9f).coerceAtMost(LongestStep)
                    last = now
                }
                currentOnFrame()
            }
        }
        // A skip starts this effect again with playing false, and ends here too.
        time = AtRest
        if (playing) currentOnFinished()
    }

    val name = stringResource(Res.string.app_brand_name)
    if (glass == null) {
        Image(painterResource(icon.launchSymbol), name, Modifier.size(220.dp))
        return
    }
    Canvas(Modifier.size(220.dp).semantics { contentDescription = name }) {
        drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, size.width, size.height, glass.at(time, size)) }
    }
}

@RequiresApi(33)
private class PaneOfGlass(resources: Resources, icon: AppIconOption) {
    private val shader = RuntimeShader(resources.openRawResource(R.raw.nuvio_pane).bufferedReader().use { it.readText() })
    private val paint = Paint()

    init {
        shader.setFloatUniform("uColor", icon.glassColors.flatMap { rgb -> listOf(16, 8, 0).map { (rgb shr it and 0xFF) / 255f } }.toFloatArray())
    }

    /** The mark takes the same place as in the still launch symbol, which the launch hands over from. */
    fun at(time: Float, size: Size): Paint {
        val logo = Rect(Offset.Zero, size)
        val unit = MarkFrame.Symbol.heightIn(logo) / UnitsTall
        val center = MarkFrame.Symbol.centerIn(logo)
        shader.setFloatUniform("uCenter", center.x + OpticalShift * unit, center.y)
        shader.setFloatUniform("uUnit", unit)
        shader.setFloatUniform("uTime", time)
        // Set again, as the paint keeps the uniforms it was given.
        paint.shader = shader
        return paint
    }

    private companion object {
        const val UnitsTall = 1.916f
        const val OpticalShift = 0.054f
    }
}

/** From the back of the glass to its tip. branding/render_assets.py reads these for the icons, so keep one line for each. */
internal val AppIconOption.glassColors: List<Int>
    get() = when (this) {
        AppIconOption.ORIGINAL -> listOf(0xA8EDFF, 0x45A3FF, 0x2945FF, 0x802BFF, 0xFF4580, 0xFF9E54)
        AppIconOption.ARCTIC_BLUE -> listOf(0xD6FBFF, 0x6FE6FF, 0x35B4FF, 0x2F7DF6, 0x3E52E8, 0x6F7BFF)
        AppIconOption.EMERALD -> listOf(0xD8FFE0, 0x86F7A6, 0x2FD37C, 0x12A884, 0x0A7F86, 0x35C6B0)
        AppIconOption.ROSE_GOLD -> listOf(0xFFE3EE, 0xFFABC8, 0xF07AA8, 0xC95BD6, 0xFF7F7A, 0xFFC08A)
        AppIconOption.COPPER -> listOf(0xFFE6CC, 0xFFBE85, 0xE58A4E, 0xB9512F, 0x8E2F2A, 0xE0693A)
        AppIconOption.GRAPHITE -> listOf(0xFFFFFF, 0xCFD3DA, 0x9CA2AD, 0x6A707B, 0x474C56, 0x8D939E)
        AppIconOption.GOLD -> listOf(0xFFF9DA, 0xFFE27A, 0xFFC233, 0xE0951A, 0xB56A12, 0xFFB43C)
    }
