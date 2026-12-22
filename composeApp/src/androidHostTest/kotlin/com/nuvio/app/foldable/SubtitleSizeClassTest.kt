package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.Fold
import com.nuvio.app.core.ui.LocalFold
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w840dp-h900dp-mdpi")
class SubtitleSizeClassTest {
    @get:Rule
    val compose = createComposeRule()

    @AfterTest
    fun resetScales() = SubtitleSizeClass.entries.forEach { SubtitleSizeByClass.setScale(it, 1f) }

    @Test
    fun `the cover and a phone are COVER, the inner screen is INNER`() {
        assertEquals(SubtitleSizeClass.COVER, subtitleSizeClass(360f, 800f, tabletop = false, inPip = false))
        assertEquals(SubtitleSizeClass.COVER, subtitleSizeClass(800f, 360f, tabletop = false, inPip = false))
        assertEquals(SubtitleSizeClass.INNER, subtitleSizeClass(840f, 900f, tabletop = false, inPip = false))
        assertEquals(SubtitleSizeClass.INNER, subtitleSizeClass(600f, 900f, tabletop = false, inPip = false))
        assertEquals(SubtitleSizeClass.COVER, subtitleSizeClass(599f, 900f, tabletop = false, inPip = false))
    }

    @Test
    fun `tabletop is TABLETOP_PANE whatever the width`() {
        assertEquals(SubtitleSizeClass.TABLETOP_PANE, subtitleSizeClass(900f, 840f, tabletop = true, inPip = false))
        assertEquals(SubtitleSizeClass.TABLETOP_PANE, subtitleSizeClass(360f, 800f, tabletop = true, inPip = false))
    }

    @Test
    fun `PiP is PIP, even from tabletop`() {
        assertEquals(SubtitleSizeClass.PIP, subtitleSizeClass(240f, 135f, tabletop = false, inPip = true))
        assertEquals(SubtitleSizeClass.PIP, subtitleSizeClass(900f, 840f, tabletop = true, inPip = true))
    }

    @Test
    fun `an unset class is 1`() {
        SubtitleSizeClass.entries.forEach { assertEquals(1f, SubtitleSizeByClass.scale(it)) }
    }

    /** Only the class set changes, not the others. */
    @Test
    fun `setting COVER leaves INNER at 1`() {
        SubtitleSizeByClass.setScale(SubtitleSizeClass.COVER, 1.4f)

        assertEquals(1.4f, SubtitleSizeByClass.scale(SubtitleSizeClass.COVER))
        assertEquals(1f, SubtitleSizeByClass.scale(SubtitleSizeClass.INNER))
    }

    @Test
    fun `a scale is clamped to 0_5 to 2`() {
        SubtitleSizeByClass.setScale(SubtitleSizeClass.INNER, 3f)
        SubtitleSizeByClass.setScale(SubtitleSizeClass.PIP, 0.1f)

        assertEquals(2f, SubtitleSizeByClass.scale(SubtitleSizeClass.INNER))
        assertEquals(0.5f, SubtitleSizeByClass.scale(SubtitleSizeClass.PIP))
    }

    @Test
    fun `a composable reading a scale recomposes after setScale`() {
        compose.setContent { Text("COVER ${SubtitleSizeByClass.scale(SubtitleSizeClass.COVER)}") }
        compose.onNodeWithText("COVER 1.0").assertExists()

        SubtitleSizeByClass.setScale(SubtitleSizeClass.COVER, 1.2f)

        compose.onNodeWithText("COVER 1.2").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun `the cover window is COVER`() {
        assertEquals(SubtitleSizeClass.COVER, windowSizeClass(tabletop = false))
    }

    @Test
    fun `the inner window is INNER`() {
        assertEquals(SubtitleSizeClass.INNER, windowSizeClass(tabletop = false))
    }

    @Test
    fun `the inner window in tabletop is TABLETOP_PANE`() {
        assertEquals(SubtitleSizeClass.TABLETOP_PANE, windowSizeClass(tabletop = true))
    }

    private fun windowSizeClass(tabletop: Boolean): SubtitleSizeClass {
        var sizeClass: SubtitleSizeClass? = null
        compose.setContent {
            CompositionLocalProvider(LocalFold provides Fold(440.dp, 460.dp).takeIf { tabletop }) {
                sizeClass = rememberSubtitleSizeClass()
            }
        }
        compose.waitForIdle()
        return sizeClass!!
    }
}
