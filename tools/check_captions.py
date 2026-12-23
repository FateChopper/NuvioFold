# SPDX-License-Identifier: GPL-3.0-only
"""JVM checks against the compiled app's source archive. No video or network access."""
from pathlib import Path
from subprocess import run
from tempfile import TemporaryDirectory
from zipfile import ZipFile
import sys


def harness(load):
    presenter = load('SubtitleCuePresenter.kt').split('internal class SubtitleCuePresenter', 1)[1]
    presenter = 'internal class SubtitleCuePresenter' + presenter.split('private fun Cue.verticalPosition', 1)[0]
    layout = load('TabletopSubtitles.kt')
    height = layout.split('internal fun captionHeightDp', 1)[1].split('internal data class TabletopLayout', 1)[0]
    rendering = load('SubtitleAppearance.kt').split('object SubtitleRendering {', 1)[1].split('\n}', 1)[0]
    engine = load('PlayerEngine.android.kt')
    if 'internal fun mpvTextInOverlay(' in engine:
        # Alpha 8 names the decision; test the same function the engine calls.
        rule = 'internal fun mpvTextInOverlay(' + engine.split('internal fun mpvTextInOverlay(', 1)[1].split('\n\n', 1)[0]
        assert 'val styled = mpvTextInOverlay(useLowerCaptions, style.usesStyledOverlay, SubtitleRendering.supportsTextOverlay(codec))' in engine
        decision = ' || true) && mpvTextInOverlay(useLowerCaptions, style.usesStyledOverlay, SubtitleRendering.supportsTextOverlay(codec))\n' + rule
    else:
        decision = engine.split('val styled = (useLowerCaptions', 1)[1].splitlines()[0]
    assert 'FoldSubtitleOverlay(subtitlePresenter.cues, currentSubtitleStyle' in engine
    assert 'FoldSubtitleOverlay(view.subtitleCues, view.subtitleStyle' in engine
    assert 'setPropertyBoolean("sub-visibility", !styled)' in engine
    assert 'subtitlePresenter.refresh()' in engine
    runtime = load('PlayerScreenRuntimeUi.kt')
    assert 'LocalFold.current?.takeIf { !isInPip }' in runtime
    assert 'available = total - fold.bottom' in runtime and 'top = fold.bottom' in runtime
    assert 'captionCanExpand(controlsVisible, playerControlsLocked, isPanelOpen, isScrubbingTimeline)' in runtime
    assert runtime.index('panelModifier.background(Color.Black)') < runtime.index('LocalCaptionBand provides captionBand')
    assert 'derivedStateOf { opacity.value == 0f }' in layout
    assert 'expandAfterFade(below, dimmed, faded)' in layout
    assert 'padding(top = top + inset).graphicsLayer { alpha = opacity.value }' in layout
    controls = load('FoldControls.kt')
    assert 'pointerInput(dimmed)' not in controls
    assert controls.index('val wakeOnly = currentDimmed') < controls.index('currentOnWake()') < controls.index('if (wakeOnly)')
    assert 'event.changes.forEach { it.consume() }' in controls
    assert 'setProgress { value ->' in controls and 'Show playback controls' in controls
    assert 'delay(controlTimeout)' in load('PlayerScreenRuntimeEffects.kt')
    # Keep cue selection, the engine codec policy and band sizing intact.
    # Replace only Android/Compose platform types with simple JVM equivalents.
    return """
import kotlin.reflect.KProperty
import kotlin.math.abs
class State<T>(var current: T) {
    operator fun getValue(owner: Any?, property: KProperty<*>) = current
    operator fun setValue(owner: Any?, property: KProperty<*>, next: T) { current = next }
}
fun <T> mutableStateOf(value: T) = State(value)
data class Cue(val text: String?)
data class AnnotatedString(val value: String)
fun String.toSubtitleAnnotatedString() = AnnotatedString(this)
fun Cue.verticalPosition() = 1
fun Cue.horizontalPosition() = 1
data class SubtitleStyleState(val usesStyledOverlay: Boolean)
data class StyledSubtitleBlock(val text: AnnotatedString, val vertical: Int, val horizontal: Int)
data class StyledSubtitleCues(val blocks: List<StyledSubtitleBlock> = emptyList())
fun styledSubtitleCues(rows: List<StyledSubtitleBlock>) = StyledSubtitleCues(rows)
""" + presenter + "\ninternal fun captionHeightDp" + height + "\nobject SubtitleRendering {" + rendering + """
}
fun mpv(useLowerCaptions: Boolean, style: SubtitleStyleState, codec: String) =
    (useLowerCaptions""" + decision + """
fun main() {
    val text = Cue("One")
    val other = Cue("Two")
    val image = Cue(null)
    val normal = SubtitleStyleState(false)
    var style = normal
    val presenter = SubtitleCuePresenter { style }
    val mixed = listOf(text, image, other)
    check(presenter.present(mixed) == mixed && presenter.cues.blocks.isEmpty())
    presenter.tabletopText = true
    check(presenter.refresh() == listOf(image))
    check(presenter.cues.blocks.map { it.text.value } == listOf("One", "Two"))
    presenter.tabletopText = false
    check(presenter.refresh() == mixed && presenter.cues.blocks.isEmpty())
    presenter.tabletopText = true
    check(presenter.present(mixed, canStyle=false) == mixed && presenter.cues.blocks.isEmpty())
    check(presenter.present(listOf(text), canStyle=true).isEmpty())
    check(presenter.present(emptyList()).isEmpty() && presenter.cues.blocks.isEmpty())
    presenter.tabletopText = false
    style = SubtitleStyleState(true)
    check(presenter.present(listOf(other)).isEmpty() && presenter.cues.blocks.size == 1)
    for (codec in listOf("srt","subrip","webvtt","mov_text")) {
        check(mpv(true, normal, codec) && !mpv(false, normal, codec) && mpv(false, style, codec))
    }
    for (codec in listOf("ass","ssa","hdmv_pgs_subtitle","dvd_subtitle","")) {
        check(!mpv(true, style, codec))
    }
    check(captionHeightDp(189f) == 0f && captionHeightDp(189f, true) == 0f)
    for (mask in 0..15) {
        fun bit(n: Int) = (mask and (1 shl n)) != 0
        check(captionCanExpand(bit(0), bit(1), bit(2), bit(3)) == (mask == 0))
    }
    check(dimTarget(false, true) == 0.02f && dimTarget(true, true) == 0f)
    check(dimTarget(true, false) == 1f && dimTarget(false, false) == 1f)
    // Controls visible, fade in progress, fully dimmed, wake before fade-in, restored.
    check(!expandAfterFade(true, false, false))
    check(!expandAfterFade(true, true, false))
    check(expandAfterFade(true, true, true))
    check(!expandAfterFade(true, false, true))
    check(!expandAfterFade(false, true, true))
    for (size in 190..1200) {
        val height = captionHeightDp(size.toFloat())
        check(height in 68f..116f && size-height >= 122f)
        check(captionInset(height, false) == height)
        val expanded = captionHeightDp(size.toFloat(), true)
        check(expanded == size.toFloat() && captionInset(expanded, true) == 0f)
    }
    println("ExoPlayer cue transitions, nine MPV codec cases, dim and wake states and 1,012 pane sizes passed.")
}
"""


if __name__ == '__main__':
    with ZipFile(sys.argv[1]) as z:
        def load(name):
            paths = [p for p in z.namelist() if p.endswith('/features/player/'+name)]
            assert len(paths) == 1, paths
            return z.read(paths[0]).decode()
        code = harness(load)
    with TemporaryDirectory() as temp:
        test = Path(temp) / 'Captions.kt'
        jar = Path(temp) / 'captions.jar'
        test.write_text(code)
        run(['kotlinc', str(test), '-include-runtime', '-d', str(jar)], check=True)
        run(['java', '-jar', str(jar)], check=True)
