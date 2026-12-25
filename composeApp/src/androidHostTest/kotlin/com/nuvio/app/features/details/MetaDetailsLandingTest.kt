package com.nuvio.app.features.details

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.foldable.motion.LocalPosterLanding
import com.nuvio.app.foldable.motion.PosterLanding
import com.nuvio.app.foldable.screens.initializeAppPlatforms
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MetaDetailsLandingTest {
    @get:Rule
    val compose = createComposeRule()

    @AfterTest
    fun clear() = MetaDetailsRepository.clear()

    @Test
    fun `the previous title's error does not end the poster's wait`() {
        initializeAppPlatforms()
        leaveError()
        val landing = PosterLanding()
        val readyAfterCompositions = mutableListOf<Boolean>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            NuvioTheme {
                CompositionLocalProvider(LocalPosterLanding provides landing) {
                    MetaDetailsScreen(type = "movie", id = "tt0000002", onBack = {})
                    SideEffect { readyAfterCompositions += landing.ready }
                }
            }
        }
        assertEquals(listOf(false), readyAfterCompositions.take(1))
    }

    @Suppress("UNCHECKED_CAST")
    private fun leaveError() {
        val state = MetaDetailsRepository::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
            .get(MetaDetailsRepository) as MutableStateFlow<MetaDetailsUiState>
        state.value = MetaDetailsUiState(errorMessage = "The previous title could not be loaded")
    }
}
