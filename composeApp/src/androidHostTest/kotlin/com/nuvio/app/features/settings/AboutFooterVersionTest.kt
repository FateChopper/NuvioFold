package com.nuvio.app.features.settings

import android.app.Application
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.core.ui.NuvioTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The About footer shows Alpha's release version: the one Version.xcconfig carries (prepare-nuvio.py writes
 * version.properties into it, e.g. 1.2.0-alpha.8 / 181), never our old fold version (0.2.0).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AboutFooterVersionTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun footerShowsTheReleaseVersionOnly() {
        val xcconfig = listOf("../iosApp/Configuration/Version.xcconfig", "iosApp/Configuration/Version.xcconfig")
            .map(::File).first { it.isFile }.readLines()
        fun value(key: String) = xcconfig.first { it.startsWith("$key=") }.substringAfter('=').trim()
        assertEquals(value("MARKETING_VERSION"), AppVersionConfig.VERSION_NAME)
        assertEquals(value("CURRENT_PROJECT_VERSION").toInt(), AppVersionConfig.VERSION_CODE)

        compose.setContent { NuvioTheme(darkTheme = true) { LazyColumn { settingsFooterContent(isTablet = false) } } }

        compose.onAllNodesWithText("Version ${AppVersionConfig.VERSION_NAME} (${AppVersionConfig.VERSION_CODE})")
            .assertCountEquals(1)
        compose.onAllNodesWithText("0.2.0", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Fold ", substring = true).assertCountEquals(0)
    }
}
