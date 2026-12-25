package com.nuviomax.tv.upscale

/** How much of each frame's time the upscaler may use; the rest is battery, heat and headroom. */
enum class UpscaleMode(internal val frameShare: Float) {
    Off(0f),
    Saver(0.15f),
    Balanced(0.35f),
    Best(0.6f);

    companion object {
        /** From the name that `upscale.rs` stores. */
        fun named(name: String): UpscaleMode = entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: Off
    }
}

/** What this device can do, measured once by running every model on its GPU. */
data class UpscaleDevice(
    /** Milliseconds per million video pixels. A model this GPU cannot run is missing. */
    val speeds: Map<UpscaleModel, Float>,
    val memoryBytes: Long,
    val models: UpscaleModels,
)

data class UpscaleVideo(
    val width: Int,
    val height: Int,
    /** Zero when unknown. */
    val frameRate: Float,
    val hdr: Boolean,
)

sealed interface UpscaleChoice {
    data class Use(val model: UpscaleModel) : UpscaleChoice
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
    /** Models that dropped frames during this title. */
    val tooSlow: Set<UpscaleModel> = emptySet(),
) {
    fun choose(video: UpscaleVideo): UpscaleChoice {
        if (video.hdr) return UpscaleChoice.Hdr
        if (video.width <= 0 || video.height <= 0) return UpscaleChoice.SharpEnough
        val scale = minOf(outputWidth.toFloat() / video.width, outputHeight.toFloat() / video.height)
        if (scale <= MIN_SCALE) return UpscaleChoice.SharpEnough
        val pixels = video.width.toLong() * video.height
        val frameMs = 1000f / (video.frameRate.takeIf { it > 0f } ?: DEFAULT_FRAME_RATE)
        val model = (if (anime) device.models.anime else device.models.film).firstOrNull { model ->
            val speed = device.speeds[model]
            speed != null && model !in tooSlow &&
                speed * pixels / 1_000_000f <= frameMs * mode.frameShare &&
                model.bytesPerPixel * pixels <= device.memoryBytes
        }
        return model?.let(UpscaleChoice::Use) ?: UpscaleChoice.TooSlow
    }

    private companion object {
        /** The models double the picture, which only shows when it is stretched by more than this. */
        const val MIN_SCALE = 1.3f
        const val DEFAULT_FRAME_RATE = 30f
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
