package com.nuvio.app.foldable.dock

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.foldable.foldPane
import com.nuvio.app.foldable.glass.FoldGlassSurface
import com.nuvio.app.foldable.glass.FoldGlassTokens
import com.nuvio.app.foldable.motion.recedeWithBack
import com.nuvio.app.foldable.motion.rememberBackSwipe
import dev.chrisbanes.haze.HazeState
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.fold_dock_left
import nuvio.composeapp.generated.resources.fold_dock_right
import nuvio.composeapp.generated.resources.fold_hand_done
import nuvio.composeapp.generated.resources.fold_hand_message
import nuvio.composeapp.generated.resources.fold_hand_title
import org.jetbrains.compose.resources.stringResource

/** True inside tab content while the side dock replaces the top floating bar, so headers need no room for that bar. */
internal val LocalFoldSideDockShown = staticCompositionLocalOf { false }

private val CardStyle = FoldGlassTokens.E3.copy(cornerRadius = 32.dp)
private val OptionShape = RoundedCornerShape(22.dp)

/**
 * Asked once, the first time the app shows on an open fold: which hand holds it. Tapping a hand moves the dock at once, so
 * the owner sees the answer before keeping it. Back keeps the side shown. Bent, the card keeps to one pane.
 */
@Composable
internal fun FoldHandPrompt(
    side: FoldDockSide,
    onSideChosen: (FoldDockSide) -> Unit,
    onDone: () -> Unit,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
) {
    val backSwipe = rememberBackSwipe(enabled = true, onBack = onDone)
    val title = stringResource(Res.string.fold_hand_title)
    val bookPosture = LocalFoldPosture.current?.let { it.isHalfOpened && it.orientation == FoldPosture.Orientation.Vertical } == true
    val outerSide = if (LocalLayoutDirection.current == LayoutDirection.Ltr) FoldDockSide.Right else FoldDockSide.Left
    Box(
        modifier = modifier
            .fillMaxSize()
            // The page behind waits; the dock, drawn below this, is only being placed.
            .pointerInput(Unit) { detectTapGestures {} }
            .semantics { paneTitle = title }
            .foldPane()
            // Room for the dock on both sides, so that the card stays put while the dock changes sides. In book posture the
            // card has the end pane, and only that pane's outer edge can get the dock.
            .padding(foldDockContentPadding(outerSide))
            .then(if (bookPosture) Modifier else Modifier.padding(foldDockContentPadding(outerSide.other))),
        contentAlignment = Alignment.Center,
    ) {
        FoldGlassSurface(CardStyle, hazeState, Modifier.recedeWithBack(backSwipe).widthIn(max = 400.dp)) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall.copy(lineBreak = LineBreak.Heading),
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource(Res.string.fold_hand_message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = FoldGlassTokens.SecondaryContentAlpha),
                        textAlign = TextAlign.Center,
                    )
                }
                // Left stays on the left in right-to-left languages too: these are hands, not reading order.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(Modifier.height(IntrinsicSize.Max).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        HandOption(FoldDockSide.Left, stringResource(Res.string.fold_dock_left), side, onSideChosen, Modifier.weight(1f).fillMaxHeight())
                        HandOption(FoldDockSide.Right, stringResource(Res.string.fold_dock_right), side, onSideChosen, Modifier.weight(1f).fillMaxHeight())
                    }
                }
                Button(
                    onClick = onDone,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                ) {
                    Text(stringResource(Res.string.fold_hand_done), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun HandOption(
    option: FoldDockSide,
    label: String,
    current: FoldDockSide,
    onSideChosen: (FoldDockSide) -> Unit,
    modifier: Modifier,
) {
    val selected = option == current
    val fill by animateColorAsState(Color.White.copy(alpha = if (selected) 0.16f else 0.05f))
    val edge by animateColorAsState(Color.White.copy(alpha = if (selected) 0.85f else 0.14f))
    Column(
        modifier = modifier
            .clip(OptionShape)
            .background(fill)
            .border(1.5.dp, edge, OptionShape)
            .selectable(selected = selected, role = Role.RadioButton) { onSideChosen(option) }
            .padding(vertical = 16.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OpenPhone(dockOnLeft = option == FoldDockSide.Left)
        Text(label, style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.SemiBold)
    }
}

private val FoldDockSide.other get() = if (this == FoldDockSide.Left) FoldDockSide.Right else FoldDockSide.Left

/** An open fold in outline, with its crease and the dock on one side. */
@Composable
private fun OpenPhone(dockOnLeft: Boolean) = Canvas(Modifier.size(width = 84.dp, height = 88.dp)) {
    val line = 1.5.dp.toPx()
    val outline = Color.White.copy(alpha = 0.7f)
    drawRoundRect(outline, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(12.dp.toPx()), Stroke(line))
    drawLine(outline.copy(alpha = 0.28f), Offset(size.width / 2, line), Offset(size.width / 2, size.height - line), 1.dp.toPx())
    val dockWidth = 9.dp.toPx()
    val inset = 6.dp.toPx()
    val left = if (dockOnLeft) inset else size.width - inset - dockWidth
    val top = size.height * 0.34f
    val capsule = 27.dp.toPx()
    drawRoundRect(Color.White, Offset(left, top), Size(dockWidth, capsule), CornerRadius(dockWidth / 2))
    drawCircle(Color.White, dockWidth / 2, Offset(left + dockWidth / 2, top + capsule + 2.dp.toPx() + dockWidth / 2))
}
