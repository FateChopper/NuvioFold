package com.nuvio.app.foldable.player

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.foldable.glass.FoldGlassTokens
import com.nuvio.app.foldable.glass.foldGlassPanel

private val SlotWidth = 86.dp
private val BarInset = 7.dp

/** One item of the tabletop's tools bar. [checked] makes it a switch; [lit] puts it on a brighter piece of glass. */
internal class FoldTool(
    val label: String,
    val description: String,
    val painter: Painter? = null,
    val detail: String? = null,
    val lit: Boolean = false,
    val checked: Boolean? = null,
    val enabled: Boolean = true,
    val tint: Color = Color.White,
    val onLongClick: (() -> Unit)? = null,
    val onClick: () -> Unit,
)

/** [tools] on one piece of glass, spread over it while they fit; more of them scroll, with one cut to show it. */
@Composable
internal fun FoldToolsBar(tools: List<FoldTool>, glass: FoldPlayerGlass, height: Dp, scroll: ScrollState, modifier: Modifier = Modifier) {
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 2f)
    BoxWithConstraints(
        modifier.fillMaxWidth().height(height + 40.dp * (scale - 1f)).foldPlayerGlass(glass, corner = height / 2).padding(BarInset),
    ) {
        val slot = SlotWidth * scale
        val fits = maxWidth / slot
        val width = if (tools.size <= fits) maxWidth / tools.size else maxWidth / ((fits - 0.5f).toInt() + 0.5f)
        Row(Modifier.fillMaxHeight().horizontalScroll(scroll)) {
            tools.forEach { Tool(it, glass.solid, Modifier.width(width).fillMaxHeight()) }
        }
    }
}

@Composable
private fun Tool(tool: FoldTool, solid: Boolean, modifier: Modifier) {
    val action = if (tool.checked == null) {
        Modifier.combinedClickable(tool.enabled, role = Role.Button, onLongClick = tool.onLongClick, onClick = tool.onClick)
    } else {
        Modifier.toggleable(tool.checked, role = Role.Switch) { tool.onClick() }
    }
    val bead = if (tool.lit) Modifier.foldGlassPanel(FoldGlassTokens.Bead, solid, alpha = 0f) else Modifier.clip(CircleShape)
    Column(
        modifier.then(bead).then(action).semantics {
            contentDescription = tool.description
            if (tool.checked != null && tool.detail != null) stateDescription = tool.detail
        }.padding(horizontal = 4.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        val tint = if (tool.enabled) tool.tint else Color.White.copy(alpha = 0.7f)
        Column(Modifier.clearAndSetSemantics { }, horizontalAlignment = Alignment.CenterHorizontally) {
            if (tool.painter != null) Icon(tool.painter, null, Modifier.size(24.dp), tint)
            ToolText(tool.label, tint, Modifier.padding(top = 3.dp))
            if (tool.detail != null) ToolText(tool.detail, tint, Modifier)
        }
    }
}

@Composable
private fun ToolText(text: String, color: Color, modifier: Modifier) = Text(
    text,
    modifier,
    color = color,
    style = MaterialTheme.nuvioTypeScale.labelSm.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
    textAlign = TextAlign.Center,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)
