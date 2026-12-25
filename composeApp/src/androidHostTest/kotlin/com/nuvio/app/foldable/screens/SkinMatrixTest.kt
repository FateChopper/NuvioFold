package com.nuvio.app.foldable.screens

import android.app.Application
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.nuvio.app.features.themestore.SkinChoice
import com.nuvio.app.features.themestore.SkinRepository
import com.nuvio.app.features.themestore.Skins
import com.nuvio.app.foldable.FoldProfileStorage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every version of every theme in the theme store, on the cover and on the inner screen flat, as a book and as a tabletop. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkinMatrixTest(private val stored: String, private val device: FoldDevice) {
    @get:Rule
    val publisher = WindowLayoutInfoPublisherRule()

    @get:Rule
    val compose = createEmptyComposeRule()

    private val choice: SkinChoice = Skins.decode(stored)
    private val name = stored.replace('/', '-').lowercase()

    @Before
    fun storage() = FoldProfileStorage.initialize(RuntimeEnvironment.getApplication())

    @After
    fun backToNuvio() = SkinRepository.apply(Skins.decode(null))

    @Test
    fun home() = inSkin {
        it.showApp()
        it.capture("skin-home-$name")
    }

    @Test
    fun library() = inSkin {
        it.showApp(tab = "Library")
        it.capture("skin-library-$name")
    }

    @Test
    fun settings() = inSkin {
        it.showApp(tab = "Profile")
        it.capture("skin-settings-$name")
    }

    /** The store in every skin: its page, then one theme up close. */
    @Test
    fun store() = inSkin {
        it.showApp(tab = "Profile")
        it.tapSettingsPage("Look", "Theme store")
        it.capture("skin-store-$name")
        it.tapText("Plaza")
        it.capture("skin-sheet-$name")
    }

    private fun inSkin(test: (FoldWindow) -> Unit) = FoldWindow(compose, publisher, device).use {
        it.warmUpGraphics()
        SkinRepository.apply(choice)
        test(it)
        assertEquals("the theme stays on", choice, SkinRepository.choice.value)
    }

    companion object {
        private val devices = listOf(FoldDevice.FoldCover, FoldDevice.FoldInnerFlat, FoldDevice.FoldInnerBook, FoldDevice.FoldInnerTabletop)

        @JvmStatic
        @Parameters(name = "{0} {1}")
        fun cases(): List<Array<Any>> = Skins.all.filter { it != Skins.Nuvio }
            .flatMap { skin -> skin.palettes.map { Skins.encode(SkinChoice(skin, it)) } }
            .flatMap { stored -> devices.map { arrayOf(stored, it) } }
    }
}
