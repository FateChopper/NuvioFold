package com.nuvio.app.features.livetv

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.nuvio.app.core.ui.LocalPosterSources
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.PosterLiftSource
import com.nuvio.app.core.ui.PosterSources
import com.nuvio.app.core.ui.PosterZoomAnchor
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
class LiveTvLogoSourceTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aChannelOpensFromItsLogo() {
        val events = ArrayList<Any>()
        val sources = object : PosterSources {
            override fun add(source: PosterLiftSource) = Unit
            override fun remove(source: PosterLiftSource) = Unit
            override fun tapped(anchor: PosterZoomAnchor) { events += anchor }
        }
        val channel = LiveTvChannel(id = "livetv:1", name = "One", streamUrl = "http://tv.test/1", logoUrl = "http://tv.test/1.png")
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalPosterSources provides sources) {
                NuvioTheme { LiveTvChannelRow(channel, LiveTvGuide(), false, nowMs = 0, clock = { "" }, onClick = { events += "open" }) }
            }
        }
        compose.runOnIdle { view.draw(Canvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888))) }
        compose.onNodeWithText("One").performClick()
        val anchor = events[0] as PosterZoomAnchor
        assertEquals("open", events[1])
        assertEquals(72f to 48f, anchor.boundsInRoot.width to anchor.boundsInRoot.height)
        val source = checkNotNull(anchor.source)
        assertEquals(channel.id, source.key)
        assertNull(source.artwork, "a logo must not fill the window")
        assertTrue(source.canLift)
    }
}
