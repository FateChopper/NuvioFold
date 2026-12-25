package com.nuvio.app.features.aisearch

import android.app.Application
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.App
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.screens.FixtureAddon
import com.nuvio.app.foldable.screens.FoldDevice
import com.nuvio.app.foldable.screens.FoldWindow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

/** AI search in the real app, with made-up answers: set-up, results with reasons, and opening a title. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], application = Application::class)
class AiSearchScreenTest(private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun describeAndOpen() = FixtureAddon().use { fixtures ->
        val realAi = AiSearchRepository.ai
        AiSearchRepository.ai = FakePhoneAi(status = PhoneAiStatus.NeedsDownload) {
            """
            movie | Glass Orchard | 2023 | A gentle fantasy with warm light and a hopeful ending.
            movie | Never Made | 2023 | This title does not exist.
            movie | The Quiet Crease | 2022 | A slow, rainy mystery that stays calm until its last act.
            movie | Paper Harbor | 2023 | Small-town secrets and a lot of tea.
            """.trimIndent()
        }
        runBlocking { AddonRepository.addAddon(fixtures.manifestUrl) }
        try {
            FoldWindow(compose, publisher, device).use {
                AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
                it.show { App(bypassAppGate = true) }
                it.advance(SETTLE_MS)
                it.tap("Search")
                it.advance(SETTLE_MS)
                it.tap("AI search")
                it.advance(SETTLE_MS)
                it.settleImages()
                it.capture("ai-search-setup")
                it.tapText("Download")
                it.advanceUntil { AiSearchRepository.setup.value == AiSearchSetup.Ready }
                it.advance(SETTLE_MS)
                it.capture("ai-search-start")
                compose.onNode(hasSetTextAction()).performClick().performTextInput("something calm for a rainy night")
                compose.onNode(hasSetTextAction()).performImeAction()
                it.advanceUntil { AiSearchRepository.uiState.value.run { !isLoading && results.isNotEmpty() } }
                it.advance(SETTLE_MS)
                it.settleImages()
                it.capture("ai-search-results")
                assertTrue(it.hasText("Glass Orchard"))
                assertTrue(!it.hasText("Never Made"), "A title no source has must not show")

                it.tapText("Glass Orchard")
                it.advance(SETTLE_MS)
                assertTrue(!it.hasText("Paper Harbor"), "Tapping a result opens its title page")
            }
        } finally {
            AiSearchRepository.clear()
            AiSearchRepository.ai = realAi
            AddonRepository.removeAddon(fixtures.manifestUrl)
        }
    }

    companion object {
        private const val SETTLE_MS = 3_000L

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun devices() = listOf(FoldDevice.FoldCover, FoldDevice.FoldInnerBook, FoldDevice.FoldInnerTabletop).map { arrayOf(it) }
    }
}
