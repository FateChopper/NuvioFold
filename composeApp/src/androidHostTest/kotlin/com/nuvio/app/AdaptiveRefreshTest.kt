package com.nuvio.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The browsing hint: 120 Hz while touched or drawing, never pinned, never while a video plays. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h914dp-xxhdpi")
class AdaptiveRefreshTest {
    private lateinit var controller: ActivityController<Activity>
    private lateinit var refresh: AdaptiveRefresh
    private val activity get() = controller.get()
    private val hint get() = activity.window.attributes.preferredRefreshRate

    @BeforeTest
    fun open() {
        val context = RuntimeEnvironment.getApplication()
        ShadowDisplayManager.setSupportedModes(
            Display.DEFAULT_DISPLAY,
            // The current mode is id 0.
            mode(0, width, height, 60f),
            mode(1, width, height, 120f),
        )
        prefs(context).edit().clear().commit()
        controller = Robolectric.buildActivity(Activity::class.java).setup().windowFocusChanged(true)
        refresh = AdaptiveRefresh(activity)
        refresh.resume()
    }

    @AfterTest
    fun close() {
        refresh.pause()
        controller.pause().stop().destroy()
        FoldOptions.animationRate = 0f
        FoldOptions.dialogRate = 0f
    }

    @Test
    fun aTouchAsksFor120HzAndIdleGivesItBack() {
        refresh.touch(true)
        assertEquals(120f, hint)
        refresh.touch(false)
        idle(Duration.ofMillis(1300))
        assertEquals(120f, hint, "still held just after the finger lifts")
        idle(Duration.ofMillis(200))
        assertEquals(0f, hint)
        assertEquals(0, activity.window.attributes.preferredDisplayModeId, "never pins a display mode")
    }

    @Test
    fun aVideoPlayerGetsNoWindowHintOnlyItsControlsVote() {
        refresh.startPlayer()
        assertEquals(120f, FoldOptions.animationRate)
        refresh.touch(true)
        assertEquals(0f, hint, "the video keeps its own frame rate")
        refresh.finishPlayer()
        assertEquals(0f, FoldOptions.animationRate)
    }

    @Test
    fun aSheetOverAPageKeepsAVoteAndOneOverAVideoGetsNone() {
        assertEquals(120f, FoldOptions.dialogRate)
        refresh.focusChanged(false) // the sheet's window has the focus now
        assertEquals(120f, FoldOptions.dialogRate)
        refresh.startPlayer()
        assertEquals(0f, FoldOptions.dialogRate)
    }

    @Test
    fun pictureInPictureWithdrawsTheControlsVote() {
        refresh.startPlayer()
        refresh.pictureInPictureChanged(entered = true)
        assertEquals(0f, FoldOptions.animationRate)
    }

    @Test
    fun batterySaverAndTheSettingTurnItOff() {
        shadowOf(activity.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        activity.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        idle(Duration.ZERO)
        refresh.touch(true)
        assertEquals(0f, hint, "battery saver")

        shadowOf(activity.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(false)
        activity.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        prefs(activity).edit().putBoolean("boost", false).commit()
        idle(Duration.ZERO)
        refresh.touch(true)
        assertEquals(0f, hint, "Smooth browsing off")
    }

    @Test
    fun aScreenWithMorePixelsIsChosenOnceItIsQuiet() {
        offerSharperMode()
        refresh.touch(true)
        idle(Duration.ofMillis(1900))
        assertEquals(0, pinned, "never while it is used")
        idle(Duration.ofSeconds(5))
        assertEquals(2, pinned)
        assertEquals(0f, hint)
    }

    @Test
    fun theResolutionNeverChangesDuringAVideoOrInBatterySaver() {
        offerSharperMode()
        refresh.startPlayer()
        idle(Duration.ofSeconds(10))
        assertEquals(0, pinned, "a video")
        shadowOf(activity.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        refresh.finishPlayer()
        idle(Duration.ofSeconds(10))
        assertEquals(0, pinned, "battery saver")
    }

    @Test
    fun aVideoGetsTheScreenBackFromTheSharperMode() {
        offerSharperMode()
        idle(Duration.ofSeconds(5))
        assertEquals(2, pinned)
        refresh.startPlayer()
        assertEquals(0, pinned, "a video")
        refresh.finishPlayer()
        idle(Duration.ofSeconds(5))
        assertEquals(2, pinned, "after it")
        refresh.pictureInPictureChanged(true)
        assertEquals(0, pinned, "picture in picture")
    }

    @Test
    fun aFoldGivesTheOtherScreenItsOwnMode() {
        offerSharperMode()
        idle(Duration.ofSeconds(5))
        assertEquals(2, pinned)
        ShadowDisplayManager.setSupportedModes(Display.DEFAULT_DISPLAY, mode(0, width, height, 60f), mode(5, width, height, 120f))
        refresh.refreshDisplay()
        assertEquals(0, pinned)
    }

    @Test
    fun aModeThePhoneRefusesIsLetGoAndNotAskedForAgain() {
        offerSharperMode()
        idle(Duration.ofSeconds(4))
        assertEquals(2, pinned)
        idle(Duration.ofSeconds(30))
        assertEquals(0, pinned, "the screen stayed as it was")
        refresh.touch(true)
        assertEquals(120f, hint, "browsing is fast again")
    }

    @Test
    fun aPageThatKeepsDrawingIsNotQuiet() {
        // A 60 Hz screen, where nothing else looks at what is drawn.
        ShadowDisplayManager.setSupportedModes(Display.DEFAULT_DISPLAY, mode(0, width, height, 60f), mode(2, width * 4 / 3, height * 4 / 3, 60f))
        refresh.refreshDisplay()
        repeat(80) {
            idle(Duration.ofMillis(100))
            activity.window.decorView.viewTreeObserver.dispatchOnPreDraw()
        }
        assertEquals(0, pinned, "a trailer plays")
        idle(Duration.ofSeconds(5))
        assertEquals(2, pinned)
    }

    private val width get() = RuntimeEnvironment.getApplication().resources.displayMetrics.widthPixels
    private val height get() = RuntimeEnvironment.getApplication().resources.displayMetrics.heightPixels
    private val pinned get() = activity.window.attributes.preferredDisplayModeId

    private fun offerSharperMode() {
        ShadowDisplayManager.setSupportedModes(
            Display.DEFAULT_DISPLAY, mode(0, width, height, 60f), mode(1, width, height, 120f), mode(2, width * 4 / 3, height * 4 / 3, 120f),
        )
        refresh.refreshDisplay()
    }

    @Test
    fun theBrowsingRateIsTheFastestModeUpTo120AtTheCurrentResolution() {
        val modes = arrayOf(mode(1, 1080, 2400, 60f), mode(2, 1080, 2400, 120f), mode(3, 1080, 2400, 144f), mode(4, 720, 1600, 90f))
        assertEquals(120f, browsingRate(1080, 2400, modes))
        assertEquals(90f, browsingRate(720, 1600, modes))
        assertEquals(0f, browsingRate(1080, 2400, arrayOf(mode(1, 1080, 2400, 60f))), "a 60 Hz panel gets no hint")
        val arr = arrayOf(mode(1, 1080, 2400, 60f), mode(2, 1080, 2400, 144f))
        assertEquals(120f, browsingRate(1080, 2400, arr, renderRates = floatArrayOf(30f, 60f, 120f)), "an ARR render rate")
        assertEquals(0f, browsingRate(1080, 2400, arrayOf(mode(1, 1080, 2400, 60f)), floatArrayOf(120f)), "never above the panel")
    }

    private fun idle(duration: Duration) = shadowOf(Looper.getMainLooper()).idleFor(duration)

    private fun prefs(context: Context) = context.getSharedPreferences("fold_motion", Context.MODE_PRIVATE)

    private fun mode(id: Int, width: Int, height: Int, rate: Float) =
        ShadowDisplayManager.ModeBuilder.modeBuilder(id).setWidth(width).setHeight(height).setRefreshRate(rate).build()
}
