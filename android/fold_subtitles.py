# SPDX-License-Identifier: GPL-3.0-only
"""Route each engine's timed text to a dedicated tabletop strip, leaving video intact."""
from pathlib import Path
from shutil import copyfile
from sys import argv

base = Path(argv[1]) / 'composeApp/src'
common = base / 'commonMain/kotlin/com/nuvio/app/features/player'
android = base / 'androidMain/kotlin/com/nuvio/app/features/player'
copyfile(Path(__file__).with_name('TabletopSubtitles.kt'), common / 'TabletopSubtitles.kt')


def edit(file, old, new, count=1):
    text = file.read_text()
    if text.count(old) != count:
        raise ValueError(f'Unexpected player source in {file.name} at {old[:55]}')
    file.write_text(text.replace(old, new))


runtime = common / 'PlayerScreenRuntimeUi.kt'
anchor = '    val panelModifier = if (fold != null)'
edit(runtime, anchor, '''    val captionBand = if (fold != null && com.nuvio.app.FoldOptions.subtitles) {
        val total = with(androidx.compose.ui.platform.LocalDensity.current) { layoutSize.height.toDp() }
        val height = captionHeightDp((total - fold.bottom).value).dp
        if (height > 0.dp) CaptionBand(fold.bottom, height) else null
    } else null
    val controlArea = if (fold != null) {
        Modifier.fillMaxSize().padding(top = fold.bottom + (captionBand?.height ?: 0.dp))
    } else Modifier.fillMaxSize()
''' + anchor)
# Keep the same composition group, SurfaceView, decoder and player key on every posture.
opening = '        if (playerSurfaceSourceUrl != null && trackersPrepared) {'
closing = '        AnimatedVisibility(\n            visible = playerSettingsUiState.pauseOverlayEnabled'
old = runtime.read_text().split(opening, 1)[1].split(closing, 1)[0]
body = opening + old
edit(runtime, body, '''        androidx.compose.runtime.CompositionLocalProvider(LocalCaptionBand provides captionBand) {
''' + '\n'.join('    ' + line if line else '' for line in body.rstrip().splitlines()) + '\n        }\n\n')
edit(runtime, '            modifier = panelModifier,\n        )\n        Box(modifier = videoModifier)', '            modifier = controlArea,\n        )\n        Box(modifier = videoModifier)')

controls = common / 'FoldControls.kt'
edit(controls, 'import androidx.compose.foundation.horizontalScroll', 'import androidx.compose.foundation.horizontalScroll\nimport androidx.compose.foundation.verticalScroll')
edit(controls, '    Column(\n        modifier = modifier\n            .fillMaxSize()', '''    val captionLayout = com.nuvio.app.FoldOptions.subtitles
    val controlsScroll = rememberScrollState()
    Column(
        modifier = modifier
            .fillMaxSize()''')
anchor = '            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))\n            .padding(horizontal = 16.dp + horizontalSafePadding, vertical = 14.dp),'
edit(controls, anchor, '''            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .then(if (captionLayout) Modifier.verticalScroll(controlsScroll) else Modifier)
            .padding(horizontal = 16.dp + horizontalSafePadding, vertical = if (captionLayout) 6.dp else 14.dp),''')
edit(controls, '            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 72.dp, max = 132.dp),', '''            modifier = if (captionLayout) Modifier.fillMaxWidth().height(76.dp)
                else Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 72.dp, max = 132.dp),''')

presenter = android / 'SubtitleCuePresenter.kt'
edit(presenter, '    private var canStyle = true', '''    private var canStyle = true
    var tabletopText = false''')
edit(presenter, 'if (!canStyle || !style().usesStyledOverlay)', 'if (!canStyle || (!tabletopText && !style().usesStyledOverlay))')
engine = android / 'PlayerEngine.android.kt'
# The outer box spans the player only in tabletop caption mode. AndroidView
# keeps the original video modifier, so the subtitle strip can never resize video.
edit(engine, '''    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),''', '''    val belowHinge = LocalCaptionBand.current != null
    Box(modifier = if (belowHinge) Modifier.fillMaxSize() else modifier) {
        AndroidView(
            modifier = if (belowHinge) modifier else Modifier.fillMaxSize(),''', 2)
anchor = '                sidecarController.bindSubtitleView(playerView.subtitleView)'
edit(engine, anchor, anchor + '''
                if (subtitlePresenter.tabletopText != belowHinge) {
                    subtitlePresenter.tabletopText = belowHinge
                    playerView.subtitleView?.setCues(subtitlePresenter.refresh())
                }''')
edit(engine, 'StyledSubtitleOverlay(subtitlePresenter.cues, currentSubtitleStyle)', 'FoldSubtitleOverlay(subtitlePresenter.cues, currentSubtitleStyle)')
edit(engine, 'StyledSubtitleOverlay(view.subtitleCues, view.subtitleStyle)', 'FoldSubtitleOverlay(view.subtitleCues, view.subtitleStyle)')
edit(engine, '                view.applyResizeMode(resizeMode)', '                view.applyResizeMode(resizeMode)\n                view.setLowerCaptionMode(belowHinge)')
anchor = '    private var styledSubtitleVisible = false'
edit(engine, anchor, anchor + '''
    @Volatile private var useLowerCaptions = false

    fun setLowerCaptionMode(enabled: Boolean) {
        if (enabled == useLowerCaptions) return
        useLowerCaptions = enabled
        updateStyledSubtitle()
    }
''')
edit(engine, 'val styled = style.usesStyledOverlay && SubtitleRendering.supportsTextOverlay(codec)',
     'val styled = (useLowerCaptions || style.usesStyledOverlay) && SubtitleRendering.supportsTextOverlay(codec)')
