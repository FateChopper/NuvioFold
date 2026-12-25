package com.nuvio.app.features.player.upscale

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UpscaleStepsTest {
    private val frame = TextureSize(1280, 720)

    private fun steps(model: UpscaleModel) =
        buildUpscaleSteps(parseShaderHooks(File("src/androidMain/assets/upscale/${model.fileName}").readText()), frame)

    @Test
    fun `every shipped model doubles the frame and ends on the player's own target`() {
        UpscaleModel.entries.forEach { model ->
            val plan = steps(model)
            assertEquals(TextureSize(2560, 1440), plan.outputSize, model.label)
            assertEquals(UpscaleStep.OUTPUT_SLOT, plan.steps.last().slot, model.label)
            assertEquals(1, plan.steps.count { it.slot == UpscaleStep.OUTPUT_SLOT }, model.label)
        }
    }

    @Test
    fun `no step reads the texture it writes, or one that was never written`() {
        UpscaleModel.entries.forEach { model ->
            val written = mutableSetOf(UpscaleStep.FRAME_SLOT)
            steps(model).steps.forEach { step ->
                assertFalse(step.slot in step.inputs.values, model.label)
                assertTrue(written.containsAll(step.inputs.values), model.label)
                written += step.slot
            }
        }
    }

    @Test
    fun `the memory each model is budgeted for covers its textures and the output`() {
        UpscaleModel.entries.forEach { model ->
            val plan = steps(model)
            val pixels = frame.width * frame.height
            val halfFloats = plan.slotSizes.sumOf { it.width * it.height * 8 }
            val output = plan.outputSize.width * plan.outputSize.height * 4
            assertEquals(model.bytesPerPixel, (halfFloats + output) / pixels, model.label)
        }
    }

    @Test
    fun `no model needs compute shaders, which mpv cannot run on macOS or OpenGL ES`() {
        UpscaleModel.entries.forEach { model ->
            assertFalse("//!COMPUTE" in File("src/androidMain/assets/upscale/${model.fileName}").readText(), model.label)
        }
    }

    @Test
    fun `sizes in reverse Polish notation follow earlier textures`() {
        val hooks = parseShaderHooks(
            """
            // A license comment.
            //!DESC first
            //!HOOK LUMA
            //!BIND LUMA
            //!SAVE wide
            //!WIDTH LUMA.w 3 *
            vec4 hook() { return LUMA_tex(LUMA_pos); }
            //!DESC second
            //!HOOK LUMA
            //!BIND wide
            //!WIDTH wide.w 3 / 2 *
            //!HEIGHT LUMA.h 2.0 *
            vec4 hook() { return wide_tex(wide_pos); }
            """.trimIndent(),
        )
        assertEquals(listOf("wide", null), hooks.map { it.save })
        val sizes = mapOf("LUMA" to TextureSize(100, 50), "wide" to TextureSize(300, 50))
        assertEquals(TextureSize(300, 50), hooks[0].outputSize(sizes))
        assertEquals(TextureSize(200, 100), hooks[1].outputSize(sizes))
    }
}
