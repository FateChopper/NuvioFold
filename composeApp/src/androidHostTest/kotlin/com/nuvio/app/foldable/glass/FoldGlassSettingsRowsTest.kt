package com.nuvio.app.foldable.glass

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.PlayerSettingsStorage
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class FoldGlassSettingsRowsTest {
    @get:Rule
    val compose = createComposeRule()

    @BeforeTest
    fun show() {
        PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        FoldGlassSettings.setPreference(FoldGlassPreference.Liquid)
        compose.setContent { NuvioTheme { Column { FoldGlassSettingsRows(isTablet = false) } } }
    }

    @Test
    fun `each glass effect is a 48 dp target`() {
        val segments = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        segments.assertCountEquals(FoldGlassPreference.entries.size)
        val heights = segments.fetchSemanticsNodes().map { it.size.height / compose.density.density }
        assertTrue(heights.all { it >= 48f }, "segment heights: $heights dp")
    }

    @Test
    fun `calm glass cannot be changed where no lens is drawn`() {
        compose.onNode(isToggleable()).assertIsNotEnabled()
    }

    @Test
    @Config(sdk = [34])
    fun `calm glass can be changed where the lens is drawn`() {
        compose.onNode(isToggleable()).assertIsEnabled()
    }
}
