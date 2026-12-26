package com.nuviomax.tv.upscale

import kotlin.math.roundToInt

/** How much of each frame's time the upscaler may use; the rest is battery, heat and headroom. */
enum class UpscaleMode(internal val frameShare: Float) {
    Off(0f),
    Saver(0.15f),
    Balanced(0.35f),
    Best(0.6f),
    /** Also a second model, and AMD's FSR for the rest of the way to the screen. */
    Maximum(0.75f);

    companion object {
        /** From the name that `upscale.rs` stores. */
        fun named(name: String): UpscaleMode = entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: Off
    }
}

/** AMD's FSR 1 after the models. */
data class UpscaleFsr(
    /** The size to fill, or zero to stay at what the models made. */
    val width: Int,
    val height: Int,
    /** In percent of what FSR can do. */
    val sharpen: Int,
)

/** What runs for each frame: [models] one after the other, each doubling the picture, and then [fsr]. */
data class UpscalePlan(val models: List<UpscaleModel>, val fsr: UpscaleFsr? = null) {
    /** For people, such as "FSRCNNX 16 + FSR". */
    val label: String get() = (models.map { it.label } + listOfNotNull(fsr?.let { "FSR" })).joinToString(" + ")
}

/** What this device can do, measured once by running every model on its GPU. */
data class UpscaleDevice(
    /** Milliseconds per million video pixels. A model this GPU cannot run is missing. */
    val speeds: Map<UpscaleModel, Float>,
    val memoryBytes: Long,
    val models: UpscaleModels,
    /** Milliseconds that FSR takes per million pixels it makes. Null where it doesn't run. */
    val fsr: Float? = null,
)

data class UpscaleVideo(
    val width: Int,
    val height: Int,
    /** Zero when unknown. */
    val frameRate: Float,
    val hdr: Boolean,
)

sealed interface UpscaleChoice {
    data class Use(val plan: UpscalePlan) : UpscaleChoice
    /** The video already fills the screen at close to its own size, so there is nothing to add. */
    data object SharpEnough : UpscaleChoice
    data object Hdr : UpscaleChoice
    data object TooSlow : UpscaleChoice
    /** The device is hot or saving battery. */
    data object Resting : UpscaleChoice
}

/** Everything that decides the model for one title, apart from the video's own format. */
data class UpscaleRequest(
    val mode: UpscaleMode,
    val anime: Boolean,
    val outputWidth: Int,
    val outputHeight: Int,
    val device: UpscaleDevice,
    /** What dropped frames during this title. */
    val tooSlow: Set<UpscalePlan> = emptySet(),
    /** In percent. Null for the strongest at [UpscaleMode.Maximum], and otherwise none. */
    val sharpen: Int? = null,
    /** Smooth motion works on the same pictures and needs its own time. */
    val withMotion: Boolean = false,
) {
    private val frameShare get() = if (withMotion) minOf(mode.frameShare, SHARE_WITH_MOTION) else mode.frameShare

    fun choose(video: UpscaleVideo): UpscaleChoice {
        if (video.hdr) return UpscaleChoice.Hdr
        if (video.width <= 0 || video.height <= 0) return UpscaleChoice.SharpEnough
        val scale = minOf(outputWidth.toFloat() / video.width, outputHeight.toFloat() / video.height)
        if (scale <= (if (mode == UpscaleMode.Maximum) SAME_SIZE else MIN_SCALE)) return UpscaleChoice.SharpEnough
        val frameMs = 1000f / (video.frameRate.takeIf { it > 0f } ?: DEFAULT_FRAME_RATE)
        val slowMs = tooSlow.mapNotNull { milliseconds(it, video) }.minOrNull() ?: Float.MAX_VALUE
        val plan = plans(video, scale).firstOrNull { plan ->
            val ms = milliseconds(plan, video)
            // Something only a little lighter would drop frames as well.
            ms != null && ms <= frameMs * frameShare && ms < slowMs * LIGHTER && memory(plan, video) <= device.memoryBytes
        }
        return plan?.let(UpscaleChoice::Use) ?: UpscaleChoice.TooSlow
    }

    /** What makes sense for this video, best first. */
    private fun plans(video: UpscaleVideo, scale: Float): List<UpscalePlan> {
        val sharpen = sharpen ?: if (mode != UpscaleMode.Maximum) 0 else if (anime) ANIME_SHARPNESS else 100
        if (mode != UpscaleMode.Maximum) {
            val plain = (if (anime) device.models.anime else device.models.film).map { UpscalePlan(listOf(it)) }
            return if (sharpen == 0) plain else plain.flatMap { listOf(it.copy(fsr = UpscaleFsr(0, 0, sharpen)), it) }
        }
        val fsr = UpscaleFsr((video.width * scale).roundToInt(), (video.height * scale).roundToInt(), sharpen)
        // The last model has to have something left to do.
        val chains = (if (anime) device.models.maximumAnime else device.models.maximumFilm)
            .filter { scale / (1 shl (it.size - 1)) > MIN_SCALE }
        return (chains + listOf(emptyList())).map { UpscalePlan(it, fsr) } + chains.map { UpscalePlan(it) }
    }

    /** Null when this GPU can't run a part of it. */
    private fun milliseconds(plan: UpscalePlan, video: UpscaleVideo): Float? {
        var pixels = video.width.toLong() * video.height / 1_000_000f
        var ms = 0f
        plan.models.forEach { model ->
            ms += pixels * (device.speeds[model] ?: return null)
            pixels *= 4
        }
        val fsr = plan.fsr ?: return ms
        val made = maxOf(pixels, fsr.width.toLong() * fsr.height / 1_000_000f)
        return ms + made * (device.fsr ?: return null)
    }

    private fun memory(plan: UpscalePlan, video: UpscaleVideo): Long {
        var pixels = video.width.toLong() * video.height
        var most = 0L
        plan.models.forEach { model ->
            most = maxOf(most, model.bytesPerPixel * pixels)
            pixels *= 4
        }
        val fsr = plan.fsr ?: return most
        return most + maxOf(pixels, fsr.width.toLong() * fsr.height) * FSR_BYTES
    }

    private companion object {
        /** The models double the picture, which only shows when it is stretched by more than this. */
        const val MIN_SCALE = 1.3f
        /** Below this, the picture isn't really stretched. */
        const val SAME_SIZE = 1.01f
        const val DEFAULT_FRAME_RATE = 30f
        const val LIGHTER = 0.75f
        const val SHARE_WITH_MOTION = 0.4f
        /** The model for anime sharpens by itself. */
        const val ANIME_SHARPNESS = 40
        /** Its textures, for each pixel it makes. */
        const val FSR_BYTES = 16L
    }
}

/**
 * Notices when a model cannot keep up: two bad spells of dropped frames, not the odd hiccup that
 * starting, seeking or a slow connection causes.
 */
internal class DroppedFrameWatch {
    private var spellStartMs = Long.MIN_VALUE
    private var droppedInSpell = 0
    private var badSpells = 0

    /** Returns true when the current model should be replaced by a lighter one. */
    fun onDropped(count: Int, nowMs: Long): Boolean {
        if (spellStartMs == Long.MIN_VALUE || nowMs - spellStartMs > SPELL_MS) {
            spellStartMs = nowMs
            droppedInSpell = 0
        }
        val wasBad = droppedInSpell >= BAD_SPELL_FRAMES
        droppedInSpell += count
        if (!wasBad && droppedInSpell >= BAD_SPELL_FRAMES) badSpells++
        if (badSpells < BAD_SPELLS) return false
        reset()
        return true
    }

    fun reset() {
        spellStartMs = Long.MIN_VALUE
        droppedInSpell = 0
        badSpells = 0
    }

    private companion object {
        const val SPELL_MS = 5_000L
        const val BAD_SPELL_FRAMES = 12
        const val BAD_SPELLS = 2
    }
}

/** From the name that `upscale.rs` stores to percent, or null for the automatic one. */
internal fun sharpness(name: String): Int? = when (name) {
    "off" -> 0
    "low" -> 40
    "medium" -> 60
    "strongest" -> 100
    else -> null
}
