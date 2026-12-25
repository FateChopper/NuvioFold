package com.nuvio.app.features.player

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.nuvio.app.foldable.SubtitleSizeByClass
import com.nuvio.app.foldable.SubtitleSizeClass
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** E2b: the player draws the user's subtitle size times "Size on this screen", and re-applies when it changes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp-mdpi")
class FoldSubtitleSizeTest {
    @get:Rule
    val compose = createComposeRule()

    @AfterTest
    fun resetScales() = SubtitleSizeClass.entries.forEach { SubtitleSizeByClass.setScale(it, 1f) }

    @Test
    fun `the drawn size is the user's size times the window's scale`() {
        assertEquals(18f, effectiveSubtitleSizeSp(18, 1f))
        assertEquals(21.6f, effectiveSubtitleSizeSp(18, 1.2f), 0.001f)
        assertEquals(9f, effectiveSubtitleSizeSp(18, 0.5f))
    }

    @Test
    fun `the player reads the current window's scale and follows a change`() {
        SubtitleSizeByClass.setScale(SubtitleSizeClass.COVER, 1.4f)
        SubtitleSizeByClass.setScale(SubtitleSizeClass.PIP, 0.8f)
        compose.setContent { Text("cover ${subtitleClassScale(inPip = false)} pip ${subtitleClassScale(inPip = true)}") }
        compose.onNodeWithText("cover 1.4 pip 0.8").assertExists()

        SubtitleSizeByClass.setScale(SubtitleSizeClass.COVER, 1.2f)

        compose.onNodeWithText("cover 1.2 pip 0.8").assertExists()
    }

    @Test
    fun `the guard applies once for the same view, style and scale`() {
        val guard = SubtitleStyleGuard()
        val view = Any()

        assertTrue(guard.shouldApply(view, SubtitleStyleState.DEFAULT, pipVideoHeightPx = null, classScale = 1f))
        assertFalse(guard.shouldApply(view, SubtitleStyleState.DEFAULT, pipVideoHeightPx = null, classScale = 1f))
    }

    /** The size changes while playing, the style does not: the view must still get the new size. */
    @Test
    fun `the guard re-applies when only the scale changes`() {
        val guard = SubtitleStyleGuard()
        val view = Any()
        guard.shouldApply(view, SubtitleStyleState.DEFAULT, pipVideoHeightPx = null, classScale = 1f)

        assertTrue(guard.shouldApply(view, SubtitleStyleState.DEFAULT, pipVideoHeightPx = null, classScale = 1.2f))
        assertFalse(guard.shouldApply(view, SubtitleStyleState.DEFAULT, pipVideoHeightPx = null, classScale = 1.2f))
    }

    @Test
    fun `the guard re-applies for a new view, a new style or a PiP height change`() {
        val guard = SubtitleStyleGuard()
        val view = Any()
        guard.shouldApply(view, SubtitleStyleState.DEFAULT, pipVideoHeightPx = null, classScale = 1f)

        assertTrue(guard.shouldApply(Any(), SubtitleStyleState.DEFAULT, pipVideoHeightPx = null, classScale = 1f))
        val other = Any()
        assertTrue(guard.shouldApply(other, SubtitleStyleState.DEFAULT.copy(bold = true), null, 1f))
        assertTrue(guard.shouldApply(other, SubtitleStyleState.DEFAULT.copy(bold = true), 540f, 1f))
    }
}
