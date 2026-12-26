package com.nuviomax.tv.motion

/**
 * The picture between two frames of a film, worked out on the GPU, by the shaders in `models/motion.glsl`.
 *
 * Both frames are made small and grey. From coarse to fine, every spot of the first frame looks for the shift that brings it
 * to where it is in the second. For the time asked for, every spot of the new picture then finds the shift that passes
 * through it, and the full frames are moved along that and mixed. Where nothing fits, as behind something that has moved,
 * the nearer frame is shown as it is, and at a cut all of it is, so the worst case is the film without this.
 *
 * Shifts are in fractions of the picture, from the first frame to the second.
 */
internal class MotionShaders private constructor(steps: Map<String, String>) {
    /** A frame, a quarter as wide and high, in grey: the mean of its sixteen pixels. */
    val grey: String by steps

    /** Half as wide and high again. */
    val half: String by steps

    /** The first guess, on a thirty-second of the picture's size: every shift up to an eighth of its width. */
    val coarse: String by steps

    /** A better one from the coarser: the best of the guesses around, then the shifts close to it. */
    val finer: String by steps

    /** Takes out the odd ones: of the nine shifts around, the one closest to all others. */
    val settle: String by steps

    /** How well the frames fit each other as a whole, in one pixel: at a cut they don't. */
    val whole: String by steps

    /** The shifts seen from the picture in between: for every spot, the one of those around that passes through it at TIME. */
    val through: String by steps

    /** The full picture at TIME between the frames: 0 is the first, 1 the second. */
    val between: String by steps

    val all: List<String> = Steps.map(steps::getValue)

    companion object {
        private val Steps = listOf("grey", "half", "coarse", "finer", "settle", "whole", "through", "between")

        /** Throws [IllegalArgumentException] when a step is missing. */
        fun parse(text: String): MotionShaders {
            val steps = text.split("//!STEP ").drop(1)
                .associate { it.substringBefore('\n').trim().lowercase() to it.substringAfter('\n') }
            require(steps.keys.containsAll(Steps)) { "The shaders for motion are incomplete" }
            return MotionShaders(steps)
        }
    }
}
