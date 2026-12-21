# SPDX-License-Identifier: GPL-3.0-only
"""Wire the browser refresh hint into a pinned Android Nuvio Mobile checkout."""
from pathlib import Path
from shutil import copyfile
from sys import argv

src = Path(argv[1]) / 'composeApp/src/androidMain/kotlin/com/nuvio/app'
activity = src / 'MainActivity.kt'
player = src / 'features/player/PlayerPlatformEffects.android.kt'
runtime = Path(argv[1]) / 'composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/PlayerScreenRuntimeUi.kt'
main = activity.read_text()
effects = player.read_text()
controls = runtime.read_text()

def insert_once(text, anchor, replacement):
    if text.count(anchor) != 1:
        raise SystemExit('Unexpected Nuvio integration point: ' + anchor)
    return text.replace(anchor, replacement)

if 'adaptiveRefresh' in main or 'adaptiveRefresh' in effects:
    raise SystemExit('Motion integration already present')
anchor = 'open class MainActivity : AppCompatActivity() {'
main = insert_once(main, anchor, anchor + """
    internal val adaptiveRefresh by lazy(LazyThreadSafetyMode.NONE) { AdaptiveRefresh(this) }

    override fun onResume() {
        super.onResume()
        adaptiveRefresh.resume()
    }

    override fun onPause() {
        adaptiveRefresh.pause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        adaptiveRefresh.focusChanged(hasFocus)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        adaptiveRefresh.refreshDisplay()
        adaptiveRefresh.interaction()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        adaptiveRefresh.interaction()
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> adaptiveRefresh.touch(true)
            android.view.MotionEvent.ACTION_MOVE -> adaptiveRefresh.interaction()
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> adaptiveRefresh.touch(false)
        }
        return super.dispatchTouchEvent(event)
    }
""")
anchor = '        PlayerPictureInPictureManager.onPictureInPictureModeChanged(this, isInPictureInPictureMode)'
main = insert_once(main, anchor, anchor + '\n        adaptiveRefresh.pictureInPictureChanged(isInPictureInPictureMode)')
anchor = """    DisposableEffect(activity) {
        onDispose {
            PlayerPictureInPictureManager.clearSession(activity)
        }
    }"""
effects = insert_once(effects, anchor, """    DisposableEffect(activity) {
        val refresh = (activity as? com.nuvio.app.MainActivity)?.adaptiveRefresh
        refresh?.startPlayer()
        onDispose {
            PlayerPictureInPictureManager.clearSession(activity)
            refresh?.finishPlayer()
        }
    }""")
# The pinned Compose UI version (1.13) has the common preferredFrameRate
# modifier introduced in 1.9. Put the vote on the controls alone. The player
# surface keeps its own frame cadence even when the overlay is composited.
controls = insert_once(controls, 'import androidx.compose.foundation.focusable',
    'import androidx.compose.foundation.focusable\nimport androidx.compose.ui.preferredFrameRate')
controls = insert_once(controls, '        PlayerControlsShell(\n', '''        val overlayHz = com.nuvio.app.FoldOptions.animationRate
        val controlLayer = if (overlayHz > 0f &&
            androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
        ) modifier.preferredFrameRate(overlayHz) else modifier
        PlayerControlsShell(
''')
controls = insert_once(controls, '            modifier = modifier,\n            foldLayout = folded,',
    '            modifier = controlLayer,\n            foldLayout = folded,')
for filename in ('AdaptiveRefresh.kt', 'FoldEffects.kt', 'EffectsPolicy.kt'):
    copyfile(Path(__file__).with_name(filename), src / filename)
activity.write_text(main)
player.write_text(effects)
runtime.write_text(controls)
