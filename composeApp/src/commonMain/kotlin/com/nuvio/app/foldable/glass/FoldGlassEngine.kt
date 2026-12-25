package com.nuvio.app.foldable.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.MutableRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.features.themestore.LocalSkin
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** What a glass surface draws, best first (plan §2.1). */
internal enum class FoldGlassTier { Liquid, Frosted, Tinted, Solid }

/** Settings → Look → Glass effect. Stored on the device: not synced, not per profile. Unknown keys read as Liquid. */
internal enum class FoldGlassPreference(val key: String) { Liquid("liquid"), Frosted("frosted"), Solid("solid") }

/** One glass look. [FoldGlassTokens] builds the instances; the renderer reads nothing else. */
@Immutable
internal data class FoldGlassStyle(
    /** The least tint α. The lens raises it per pixel until the pixel is at most [lumTarget] bright, highlights included. */
    val alphaFloor: Float,
    val blurRadius: Dp,
    val rimTopAlpha: Float,
    val rimBottomAlpha: Float,
    /** The light the rim catches from the top left; the opposite edge gets about half. */
    val specular: Float,
    /** ≥ half the short side draws a capsule (horizontal or vertical). */
    val cornerRadius: Dp,
    val lumTarget: Float = FoldGlassTokens.TextLuminance,
    /** The farthest the rim bends the backdrop, over the outer [lensBand]. 0 = no refraction. */
    val lens: Dp = 0.dp,
    val lensBand: Dp = 12.dp,
    /** How much the whole surface magnifies the backdrop towards its centre. */
    val magnification: Float = 0f,
    /** White mixed into the backdrop before the tint. */
    val lift: Float = 0f,
    /** 1 keeps the backdrop's colours, more makes them richer. */
    val saturation: Float = 1f,
    val shadowRadius: Dp = 0.dp,
    val shadowAlpha: Float = 0f,
    val tint: Color = FoldGlassTokens.Tint,
)

/** The selected item inside a glass surface: a second lens over the same backdrop, so it costs no extra live surface. */
internal abstract class FoldGlassPill(val style: FoldGlassStyle = FoldGlassTokens.Pill) {
    /** Puts the pill's place on a surface of [size] into [out], in px. Read while drawing, so animating it never recomposes. */
    abstract fun Density.place(size: Size, out: MutableRect)
}

/** At most this many Liquid/Frosted surfaces draw at once; later ones get Tinted (plan §5). */
internal const val FoldGlassLiveBudget = 3

/**
 * Pure. The lowest of [requested] and every cap: preference Solid or [reducedTransparency] → Solid; preference Frosted → Frosted;
 * [blurOff] (battery saver), no backdrop or no free live slot → Tinted; [sdkInt] < 31 → Tinted; 31–32 → Frosted;
 * [lensOff] (EffectsPolicy saw missed frames) → Frosted.
 */
internal fun resolveFoldGlassTier(
    requested: FoldGlassTier,
    preference: FoldGlassPreference,
    sdkInt: Int,
    hasBackdrop: Boolean,
    reducedTransparency: Boolean,
    blurOff: Boolean,
    liveSlotFree: Boolean,
    lensOff: Boolean = false,
): FoldGlassTier {
    val cap = when {
        preference == FoldGlassPreference.Solid || reducedTransparency -> FoldGlassTier.Solid
        blurOff || !hasBackdrop || !liveSlotFree || sdkInt < 31 -> FoldGlassTier.Tinted
        preference == FoldGlassPreference.Frosted || sdkInt < FoldGlassLensSdk || lensOff -> FoldGlassTier.Frosted
        else -> FoldGlassTier.Liquid
    }
    return if (requested.ordinal >= cap.ordinal) requested else cap
}

/** The JSON keys of the glass settings inside the device-local fold settings record. */
private const val GlassRecordKey = "glass"
private const val CalmRecordKey = "calmGlass"

/**
 * The glass settings over one device-local JSON record ([load]/[save]), read on first use. Other keys in the record are
 * kept on write, so later device-local fold settings share it. A missing, garbled or unknown value reads as the default:
 * Liquid, and calm while scrolling.
 */
internal class FoldGlassSettingsStore(private val load: () -> String?, private val save: (String) -> Unit) {
    private val state by lazy { MutableStateFlow(decodeFoldGlassPreference(load())) }
    private val calm by lazy {
        MutableStateFlow((readFoldDeviceRecord(load())[CalmRecordKey] as? JsonPrimitive)?.booleanOrNull ?: true)
    }

    val preference: StateFlow<FoldGlassPreference> get() = state
    val calmWhileScrolling: StateFlow<Boolean> get() = calm

    fun setPreference(value: FoldGlassPreference) {
        state.value = value
        write(GlassRecordKey, JsonPrimitive(value.key))
    }

    fun setCalmWhileScrolling(value: Boolean) {
        calm.value = value
        write(CalmRecordKey, JsonPrimitive(value))
    }

    private fun write(key: String, value: JsonPrimitive) =
        save(JsonObject(readFoldDeviceRecord(load()) + (key to value)).toString())
}

private fun readFoldDeviceRecord(encoded: String?): Map<String, JsonElement> =
    runCatching { Json.parseToJsonElement(encoded.orEmpty()) as? JsonObject }.getOrNull().orEmpty()

internal fun decodeFoldGlassPreference(encoded: String?): FoldGlassPreference {
    val key = (readFoldDeviceRecord(encoded)[GlassRecordKey] as? JsonPrimitive)?.contentOrNull
    return FoldGlassPreference.entries.firstOrNull { it.key == key } ?: FoldGlassPreference.Liquid
}

/** The device's glass settings, persisted device-locally. */
internal object FoldGlassSettings {
    private val store = FoldGlassSettingsStore(
        load = PlayerSettingsStorage::loadFoldDeviceSettings,
        save = PlayerSettingsStorage::saveFoldDeviceSettings,
    )

    val preference: StateFlow<FoldGlassPreference> get() = store.preference
    val calmWhileScrolling: StateFlow<Boolean> get() = store.calmWhileScrolling

    fun setPreference(value: FoldGlassPreference) {
        store.setPreference(value)
        mirrorToFoldOptions(value)
    }

    fun setCalmWhileScrolling(value: Boolean) = store.setCalmWhileScrolling(value)

    /**
     * One solid-glass switch (Alpha 8 port). Alpha 7's "Solid navigation bar" (FoldOptions.solid) is read by its dock,
     * dock lens and tabletop tiles; it now mirrors this preference. An Alpha 7 user who had turned it on is migrated to
     * Solid once. Call after both stores are attached.
     */
    fun syncWithFoldOptions() {
        if (com.nuvio.app.FoldOptions.solid && preference.value != FoldGlassPreference.Solid) {
            setPreference(FoldGlassPreference.Solid)
        } else {
            mirrorToFoldOptions(preference.value)
        }
    }

    private fun mirrorToFoldOptions(value: FoldGlassPreference) {
        val solid = value == FoldGlassPreference.Solid
        if (com.nuvio.app.FoldOptions.solid != solid) com.nuvio.app.FoldOptions.change("solid", solid)
    }
}

/** The platform's API level for the tier caps. iOS reports 31, which caps it at Frosted (haze blur, no lens). */
internal expect fun foldGlassSdkInt(): Int

/** The first API level that draws the lens. */
internal const val FoldGlassLensSdk = 33

/** True while the system asks for less transparency: contrast above standard (API 34+) or high-contrast text. Read live. */
@Composable
internal expect fun rememberFoldGlassReducedBySystem(): Boolean

/** True while the system's battery saver is on. Read live. */
@Composable
internal expect fun rememberFoldGlassPowerSave(): Boolean

/**
 * Whether glass stops bending light: Alpha's EffectsPolicy/FoldEffects saw sustained missed frames
 * ([com.nuvio.app.FoldOptions.reduced] while "automatic" is on). The blur stays, so glass never turns into a flat bar
 * because of a stutter; battery saver is what drops the blur.
 */
internal fun foldGlassLensOff(automaticEffects: Boolean, effectsReduced: Boolean): Boolean = automaticEffects && effectsReduced

private fun currentFoldGlassLensOff(): Boolean =
    foldGlassLensOff(com.nuvio.app.FoldOptions.automatic, com.nuvio.app.FoldOptions.reduced)

/**
 * The lens for [style] on this platform, or null when it can't draw one (below API 33, iOS, or a shader failure). The returned
 * modifier refracts, tints and rims whatever is drawn after it (the haze blur), [pill] included, in one pass.
 */
@Composable
internal expect fun rememberFoldGlassLens(style: FoldGlassStyle, pill: FoldGlassPill?): Modifier?

/** Opens a platform trace section named for [tier] (Android `FoldGlass:<tier>`); closed by [foldGlassTraceEnd]. */
internal expect fun foldGlassTraceBegin(tier: FoldGlassTier)

internal expect fun foldGlassTraceEnd()

/** The process-wide live slots: surfaces that want Liquid or Frosted, in the order they asked. The first [FoldGlassLiveBudget] get one. */
internal object FoldGlassLiveSlots {
    private val holders = mutableStateListOf<Any>()

    /** Live: true when [holder] is among the first [FoldGlassLiveBudget], or not yet queued and a slot is open. */
    fun isFree(holder: Any): Boolean {
        val index = holders.indexOf(holder)
        return if (index >= 0) index < FoldGlassLiveBudget else holders.size < FoldGlassLiveBudget
    }

    fun take(holder: Any) {
        if (holder !in holders) holders.add(holder)
    }

    fun release(holder: Any) {
        holders.remove(holder)
    }

    /** How many surfaces hold or wait for a slot. */
    val queued: Int get() = holders.size
}

/** The user's choice, unless the theme in use has a flat look of its own. */
@Composable
private fun currentFoldGlassPreference(): FoldGlassPreference {
    val chosen by FoldGlassSettings.preference.collectAsState()
    return if (LocalSkin.current.skin.glass) chosen else FoldGlassPreference.Solid
}

/** The tier this surface may draw now. Reads every input live; holds a live slot while composed and granted Liquid or Frosted. */
@Composable
internal fun rememberFoldGlassTier(requested: FoldGlassTier, hasBackdrop: Boolean): FoldGlassTier {
    val preference = currentFoldGlassPreference()
    val reduced = rememberFoldGlassReducedBySystem()
    val blurOff = rememberFoldGlassPowerSave()
    val lensOff = currentFoldGlassLensOff()
    val sdkInt = foldGlassSdkInt()
    val wanted = resolveFoldGlassTier(requested, preference, sdkInt, hasBackdrop, reduced, blurOff, liveSlotFree = true, lensOff = lensOff)
    val wantsLive = wanted == FoldGlassTier.Liquid || wanted == FoldGlassTier.Frosted
    val holder = remember { Any() }
    val slotFree by remember(holder) { derivedStateOf { FoldGlassLiveSlots.isFree(holder) } }
    DisposableEffect(holder, wantsLive) {
        if (wantsLive) FoldGlassLiveSlots.take(holder)
        onDispose { FoldGlassLiveSlots.release(holder) }
    }
    return if (!wantsLive || slotFree) wanted else FoldGlassTier.Tinted
}

/**
 * The tier the glass policy allows a surface that has its own optics and no backdrop (Alpha's tabletop tiles over the
 * opaque lower pane): the preference, reduced transparency, battery saver and API level, but no live slot, since those
 * tiles sample no backdrop. Liquid lets them draw their lens; Frosted/Tinted their plain frost; Solid their solid fill.
 */
@Composable
internal fun rememberFoldGlassPolicyTier(): FoldGlassTier {
    val preference = currentFoldGlassPreference()
    val reduced = rememberFoldGlassReducedBySystem()
    val blurOff = rememberFoldGlassPowerSave()
    val lensOff = currentFoldGlassLensOff()
    return resolveFoldGlassTier(
        FoldGlassTier.Liquid, preference, foldGlassSdkInt(), hasBackdrop = true,
        reducedTransparency = reduced, blurOff = blurOff, liveSlotFree = true, lensOff = lensOff,
    )
}

/** Test-only semantics: the tier a [FoldGlassLayer] drew. Not read by TalkBack. */
internal val FoldGlassTierKey: SemanticsPropertyKey<FoldGlassTier> = SemanticsPropertyKey("FoldGlassTier")

private val RimWidth = 1.dp

/** Frosted has no adaptive tint, so it blurs at least this much: sharp shapes must not show through behind text. */
private val FrostedBlur = 24.dp

/**
 * Fills its size with glass of [tier]. It has no content and no semantics except [FoldGlassTierKey].
 * - Liquid: haze blur + the Fold lens shader (API 33+).
 * - Frosted: haze blur + tint + rim.
 * - Tinted: tint + rim.
 * - Solid: [FoldGlassStyle.tint], opaque.
 *
 * Every tier draws [pill]. The tint is applied after refraction. A shader failure drops to Frosted and logs once.
 */
@Composable
internal fun FoldGlassLayer(
    tier: FoldGlassTier,
    style: FoldGlassStyle,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    pill: FoldGlassPill? = null,
) {
    val blurred = tier == FoldGlassTier.Liquid || tier == FoldGlassTier.Frosted
    val lens = if (tier == FoldGlassTier.Liquid && hazeState != null) rememberFoldGlassLens(style, pill) else null
    val drawn = when {
        blurred && hazeState == null -> FoldGlassTier.Tinted
        tier == FoldGlassTier.Liquid && lens == null -> FoldGlassTier.Frosted
        else -> tier
    }
    val semantics = Modifier.semantics { this[FoldGlassTierKey] = drawn }
    val body = when (drawn) {
        FoldGlassTier.Liquid -> lens!!.foldGlassBlur(style.blurRadius, hazeState!!)
        FoldGlassTier.Frosted -> Modifier.foldGlassBlur(maxOf(style.blurRadius, FrostedBlur), hazeState!!).foldGlassTint(style, drawn, pill)
        FoldGlassTier.Tinted, FoldGlassTier.Solid -> Modifier.foldGlassTint(style, drawn, pill)
    }
    Box(modifier.then(semantics).then(body))
}

private val NoHazeTints = listOf(HazeTint(Color.Transparent))

/** From this radius on, a blur hides that it is drawn at a third of the resolution, as haze does by itself from 7 dp. */
private val WideBlur = 16.dp

internal fun foldGlassInputScale(radius: Dp): HazeInputScale = if (radius < WideBlur) HazeInputScale.None else HazeInputScale.Auto

/** Haze blur of [hazeState] with no tint of its own: the tint is drawn after (Frosted) or by the lens (Liquid). */
internal fun Modifier.foldGlassBlur(radius: Dp, hazeState: HazeState): Modifier = hazeEffect(state = hazeState) {
    blurRadius = radius
    backgroundColor = FoldGlassTokens.Tint
    tints = NoHazeTints
    noiseFactor = 0f
    inputScale = foldGlassInputScale(radius)
}

/** Tint, sheen, a thick edge and a rim for Frosted/Tinted, or the solid fill for Solid; brushes are built once per size, nothing per frame. */
internal fun Modifier.foldGlassTint(
    style: FoldGlassStyle,
    tier: FoldGlassTier,
    pill: FoldGlassPill? = null,
    alpha: Float = FoldGlassTokens.FallbackAlpha,
): Modifier = drawWithCache {
    val glass = tier != FoldGlassTier.Solid
    val fill = Color.White.copy(alpha = style.lift).compositeOver(style.tint.copy(alpha = if (glass) alpha else 1f))
    val radius = CornerRadius(minOf(style.cornerRadius.toPx(), size.minDimension / 2))
    val sheen = foldGlassSheen(size)
    val edge = foldGlassEdge(style, size)
    val edgeStroke = Stroke(EdgeWidth.toPx())
    val rim = foldGlassRim(style, size)
    val pillRim = pill?.let { foldGlassRim(it.style, size) }
    val pillPlace = MutableRect(0f, 0f, 0f, 0f)
    val stroke = Stroke(RimWidth.toPx())
    onDrawBehind {
        foldGlassTraceBegin(tier)
        drawRoundRect(fill, cornerRadius = radius)
        if (glass) {
            drawRoundRect(sheen, cornerRadius = radius)
            drawFoldGlassRim(edge, Offset.Zero, size, radius.x, edgeStroke)
            drawFoldGlassRim(rim, Offset.Zero, size, radius.x, stroke)
        }
        if (pill != null) {
            with(pill) { place(size, pillPlace) }
            val topLeft = Offset(pillPlace.left, pillPlace.top)
            val pillSize = Size(pillPlace.width, pillPlace.height)
            val pillRadius = minOf(pill.style.cornerRadius.toPx(), pillSize.minDimension / 2)
            drawRoundRect(Color.White, topLeft, pillSize, CornerRadius(pillRadius), alpha = pill.style.lift)
            if (glass) drawFoldGlassRim(pillRim!!, topLeft, pillSize, pillRadius, stroke)
        }
        foldGlassTraceEnd()
    }
}

/** The rim of glass drawn without the shader: brightest and warm at the top left, a weaker, cool return at the bottom right. */
internal fun foldGlassRim(style: FoldGlassStyle, size: Size): Brush = Brush.linearGradient(
    0f to WarmLight.copy(alpha = style.rimTopAlpha),
    0.4f to Color.White.copy(alpha = style.rimBottomAlpha),
    0.7f to Color.White.copy(alpha = style.rimBottomAlpha),
    1f to CoolLight.copy(alpha = style.specular * 0.7f),
    end = lightEnd(size),
)

/** Light that has entered the edge: it gives the pane thickness, and shows on black. */
private fun foldGlassEdge(style: FoldGlassStyle, size: Size): Brush = Brush.linearGradient(
    0f to WarmLight.copy(alpha = style.rimTopAlpha * EdgeShare),
    0.35f to Color.Transparent,
    0.75f to Color.Transparent,
    1f to CoolLight.copy(alpha = style.specular * EdgeShare),
    end = lightEnd(size),
)

private fun foldGlassSheen(size: Size): Brush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = FoldGlassTokens.Sheen),
    1f to Color.Transparent,
    endY = size.height * 0.6f,
)

/** The light falls from the top left at 45 degrees on long panes too, so that their ends do not take it all. */
private fun lightEnd(size: Size): Offset = ((size.width + size.height) / 2).let { Offset(it, it) }

private val WarmLight = Color(0xFFFFF6E8)
private val CoolLight = Color(0xFFDDEEFF)
private val EdgeWidth = 4.dp
private const val EdgeShare = 0.22f

internal fun DrawScope.drawFoldGlassRim(rim: Brush, topLeft: Offset, size: Size, radius: Float, stroke: Stroke) {
    val inset = stroke.width / 2
    drawRoundRect(
        brush = rim,
        topLeft = topLeft + Offset(inset, inset),
        size = Size((size.width - stroke.width).coerceAtLeast(0f), (size.height - stroke.width).coerceAtLeast(0f)),
        cornerRadius = CornerRadius((radius - inset).coerceAtLeast(0f)),
        style = stroke,
    )
}

/** The backdrop of the tabs or a title page, for glass that floats over them (the mini player). null elsewhere. */
internal object FoldGlassBackdrop {
    internal class Host(state: HazeState?) {
        var state by mutableStateOf(state)
    }

    private val hosts = mutableStateListOf<Host>()

    val current: State<HazeState?> = derivedStateOf { hosts.lastOrNull()?.state }

    internal fun attach(host: Host) {
        if (host !in hosts) hosts.add(host)
    }

    internal fun detach(host: Host) {
        hosts.remove(host)
    }
}

/** Publishes [hazeState] as [FoldGlassBackdrop.current] while composed, and clears it only if it is still the owner. */
@Composable
internal fun FoldGlassBackdropHost(hazeState: HazeState?) {
    val host = remember { FoldGlassBackdrop.Host(hazeState) }
    SideEffect { host.state = hazeState }
    DisposableEffect(host) {
        FoldGlassBackdrop.attach(host)
        onDispose { FoldGlassBackdrop.detach(host) }
    }
}
