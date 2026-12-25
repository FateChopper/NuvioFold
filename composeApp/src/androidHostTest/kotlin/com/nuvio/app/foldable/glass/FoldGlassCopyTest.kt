package com.nuvio.app.foldable.glass

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_glass_liquid_footer
import org.jetbrains.compose.resources.stringResource
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/** The Liquid footer must not promise Frosted on old Android: below SDK 31 the tier is Tinted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FoldGlassCopyTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the Liquid footer says a simpler effect, which covers Frosted and Tinted`() {
        assertEquals(FoldGlassTier.Frosted, resolveFoldGlassTier(FoldGlassTier.Liquid, FoldGlassPreference.Liquid, 31, true, false, false, true))
        assertEquals(FoldGlassTier.Tinted, resolveFoldGlassTier(FoldGlassTier.Liquid, FoldGlassPreference.Liquid, 30, true, false, false, true))

        compose.setContent { Text(stringResource(Res.string.fold_glass_liquid_footer)) }

        compose.onNodeWithText("Blur with light bending at the edges. Older Android versions show a simpler effect.").assertExists()
    }
}
