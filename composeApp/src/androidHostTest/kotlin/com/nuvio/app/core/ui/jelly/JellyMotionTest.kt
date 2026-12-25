package com.nuvio.app.core.ui.jelly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JellyMotionTest {
    @Test
    // Reference frames of Alpha 7's JellyMotion (stiffer position spring, 1.075 shape target, new pill scale curves),
    // regenerated since the drag: from there on the pill moves with the finger where Alpha's trailed it on a spring.
    fun `matches the reference pointer and release frames at 60 and 120 Hz`() {
        val references = mapOf(
            60 to listOf(
                Sample(1, 0.2688311f, 1.005131f, 0.99985343f, 1.0064034f, 0.0f),
                Sample(6, 2.5853224f, 1.0769231f, 0.99348724f, 1.0535479f, 0.0f),
                Sample(12, 1.2186836f, 1.0769231f, 1.0543165f, 1.064147f, -2.4672143f),
                Sample(18, 1.0306736f, 1.0769231f, 1.0634103f, 1.0464798f, -1.3058457f),
                Sample(30, 0.9997761f, 0.99354553f, 0.9967079f, 1.00034f, -0.1012128f),
                Sample(60, 1.0f, 0.9999604f, 0.999986f, 1.0f, -1.1583473E-5f)
            ),
            120 to listOf(
                Sample(1, 0.07714341f, 1.001073f, 1.000213f, 1.001897f, 0.0f),
                Sample(12, 2.5853224f, 1.0769231f, 0.99411094f, 1.0535479f, 0.0f),
                Sample(24, 1.2186836f, 1.0769231f, 1.0469477f, 1.064147f, -2.4672143f),
                Sample(36, 1.0306736f, 1.0769231f, 1.0646211f, 1.0464798f, -1.3058457f),
                Sample(60, 0.9997761f, 0.99321693f, 0.9969954f, 1.00034f, -0.1012128f),
                Sample(120, 1.0f, 0.99996597f, 0.9999811f, 1.0f, -1.1583473E-5f)
            )
        )
        references.forEach { (hz, samples) ->
            val motion = JellyMotion(0, 4)
            motion.resize(320f, 64f, 4)
            motion.begin(277f, 32f)
            for (frame in 1..hz) {
                if (frame == hz / 10 + 1) motion.drag(-140.4f, 0f)
                if (frame == hz / 5 + 1) assertEquals(1, motion.finish())
                motion.advance(1.0 / hz)
                samples.firstOrNull { it.frame == frame }?.let { expected ->
                    val actual = motion.frame
                    assertEquals(expected.position, actual.position, 0.00001f, "$hz Hz frame $frame position")
                    assertEquals(expected.scaleX, actual.pillScaleX, 0.00001f, "$hz Hz frame $frame scale X")
                    assertEquals(expected.scaleY, actual.pillScaleY, 0.00001f, "$hz Hz frame $frame scale Y")
                    assertEquals(expected.contentScale, actual.contentScale, 0.00001f, "$hz Hz frame $frame content")
                    assertEquals(expected.panelOffset, actual.panelOffset, 0.00001f, "$hz Hz frame $frame panel")
                }
            }
        }
    }

    @Test
    fun `the pill keeps its distance to a finger that never pauses`() {
        val motion = JellyMotion(0, 4)
        motion.resize(320f, 64f, 4)
        motion.begin(43f, 32f)
        for (frame in 1..60) {
            motion.drag(78f * 3 * frame / 60, 0f)
            assertEquals(3f * frame / 60, motion.frame.position, 0.001f, "frame $frame")
            motion.advance(1.0 / 120)
        }
        assertTrue(motion.frame.pillScaleX > motion.frame.pillScaleY, "it still stretches with the speed")
    }

    @Test
    fun `compact resize preserves selection and drag snapping`() {
        val motion = JellyMotion(2, 4)
        motion.resize(320f, 64f, 4)
        motion.resize(260f, 48f, 4)
        assertEquals(2f, motion.frame.position)
        motion.begin(161.5f, 24f)
        motion.drag(63f, 0f)
        assertEquals(3, motion.finish())
        settle(motion)
        assertEquals(3f, motion.frame.position)
        motion.resize(320f, 64f, 4)
        assertEquals(3f, motion.frame.position)
    }

    @Test
    fun `cancel restores controlled tab and settles every distortion`() {
        val motion = JellyMotion(1, 4)
        motion.resize(320f, 64f, 4)
        motion.begin(277f, 32f)
        motion.drag(200f, -500f)
        repeat(10) { motion.advance(1.0 / 60) }
        assertTrue(motion.frame.trackOffsetY < 0f)
        assertTrue(motion.frame.trackScaleX < 1f)
        motion.cancel(1)
        settle(motion)
        assertEquals(1f, motion.frame.position)
        assertEquals(1f, motion.frame.pillScaleX, 0.0001f)
        assertEquals(1f, motion.frame.pillScaleY, 0.0001f)
        assertEquals(1f, motion.frame.trackScaleX, 0.0001f)
        assertEquals(0f, motion.frame.trackOffsetY, 0.0001f)
        assertEquals(0f, motion.frame.glowOpacity, 0.0001f)
        assertFalse(motion.dragging)
    }

    @Test
    fun `edge drags stay bounded and programmatic navigation interrupts touch`() {
        val motion = JellyMotion(0, 4)
        motion.resize(260f, 48f, 4)
        motion.begin(10f, 24f)
        motion.drag(-1000f, 0f)
        assertEquals(0, motion.finish())
        motion.begin(10f, 24f)
        motion.drag(1000f, 0f)
        assertEquals(3, motion.finish())
        motion.begin(10f, 24f)
        motion.select(2)
        assertFalse(motion.dragging)
        settle(motion)
        assertEquals(2f, motion.frame.position)
    }

    @Test
    fun `single tab and stalled frames stay finite`() {
        val motion = JellyMotion(0, 1)
        motion.resize(200f, 48f, 1)
        motion.begin(100f, 24f)
        motion.drag(1000f, 1000f)
        motion.advance(10.0)
        assertTrue(motion.frame.pillScaleX.isFinite())
        assertTrue(motion.frame.pillScaleY.isFinite())
        assertEquals(0, motion.finish())
        settle(motion)
    }

    private fun settle(motion: JellyMotion) {
        repeat(240) { motion.advance(1.0 / 60) }
        assertFalse(motion.running)
    }

    private data class Sample(
        val frame: Int,
        val position: Float,
        val scaleX: Float,
        val scaleY: Float,
        val contentScale: Float,
        val panelOffset: Float,
    )
}
