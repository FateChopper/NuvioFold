package com.nuvio.app.foldable

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.features.player.PlayerSettingsStorage

/** The kinds of window whose subtitle size the user sets apart (#10). */
internal enum class SubtitleSizeClass { COVER, INNER, TABLETOP_PANE, PIP }

/** Below this smallest width the window is the cover screen or a phone. */
private const val InnerMinSmallestWidthDp = 600f

/** The range a stored size multiplier is clamped to. */
private val SubtitleSizeScaleRange = 0.5f..2f

/** PIP if [inPip]; else TABLETOP_PANE if [tabletop]; else COVER below 600 dp smallest width; else INNER. */
internal fun subtitleSizeClass(widthDp: Float, heightDp: Float, tabletop: Boolean, inPip: Boolean): SubtitleSizeClass =
    when {
        inPip -> SubtitleSizeClass.PIP
        tabletop -> SubtitleSizeClass.TABLETOP_PANE
        minOf(widthDp, heightDp) < InnerMinSmallestWidthDp -> SubtitleSizeClass.COVER
        else -> SubtitleSizeClass.INNER
    }

/** The [SubtitleSizeClass] of the current app window (window size + tabletop posture); [inPip] from the caller. */
@Composable
@ReadOnlyComposable
internal fun rememberSubtitleSizeClass(inPip: Boolean = false): SubtitleSizeClass {
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) {
        subtitleSizeClass(size.width.toDp().value, size.height.toDp().value, tabletop = LocalFold.current != null, inPip)
    }
}

/**
 * The user's subtitle size per [SubtitleSizeClass], snapshot-observable: a composable reading [scale] recomposes after
 * [setScale]. Loaded from [load] on the first read and written to [save] on every set, encoded as `COVER=1.2;PIP=0.8`.
 */
internal open class SubtitleSizeStore(private val load: () -> String?, private val save: (String) -> Unit) {
    private val scales by lazy {
        mutableStateMapOf<SubtitleSizeClass, Float>().apply { putAll(decodeSubtitleSizes(load())) }
    }

    /** The size multiplier for [sizeClass]; 1f when unset. Never synced; backed up only on iOS. */
    fun scale(sizeClass: SubtitleSizeClass): Float = scales[sizeClass] ?: 1f

    /** Stores [scale] clamped to 0.5f..2f. */
    fun setScale(sizeClass: SubtitleSizeClass, scale: Float) {
        scales[sizeClass] = scale.coerceIn(SubtitleSizeScaleRange)
        save(scales.entries.joinToString(";") { (key, value) -> "${key.name}=$value" })
    }
}

/** Neither synced nor profile-scoped. On Android `allowBackup="false"` keeps it out of backups; iOS backs it up. */
internal object SubtitleSizeByClass : SubtitleSizeStore(
    load = PlayerSettingsStorage::loadSubtitleSizeByClass,
    save = PlayerSettingsStorage::saveSubtitleSizeByClass,
)

/** Skips unknown classes and values that are not finite numbers; clamps the rest. */
private fun decodeSubtitleSizes(encoded: String?): Map<SubtitleSizeClass, Float> =
    encoded.orEmpty().split(';').mapNotNull { entry ->
        val sizeClass = SubtitleSizeClass.entries.firstOrNull { it.name == entry.substringBefore('=') }
        val scale = entry.substringAfter('=', "").toFloatOrNull()?.takeIf { it.isFinite() }
        if (sizeClass == null || scale == null) null else sizeClass to scale.coerceIn(SubtitleSizeScaleRange)
    }.toMap()
