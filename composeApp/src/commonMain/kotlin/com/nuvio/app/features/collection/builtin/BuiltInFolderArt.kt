package com.nuvio.app.features.collection.builtin

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.features.collection.CollectionFolder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.collection_trending_tag
import org.jetbrains.compose.resources.stringResource

/**
 * The app's own drawing for a built-in folder: three colours and a simple motif. Everything is drawn here, so nothing
 * is downloaded and no studio's or film's artwork ships with the app.
 */
internal class FolderArt(val deep: Color, val mid: Color, val light: Color, val motif: Motif)

internal enum class Motif {
    Burst, Peaks, Bubbles, Arcs, Blinds, Lens, Curtain, Moon, Forest, Keyhole, Hearts, Planet, Spiral, Mesas, Rain, Pages,
    Stripes, Grid, Beam, Road, Tree, Snow,
}

/** The drawing for this folder, unless its owner chose a picture or an emoji for it. */
internal fun CollectionFolder.builtInArt(): FolderArt? {
    val builtIn = builtInFolder(id) ?: return null
    val keepsCover = coverImageUrl.isNullOrBlank() && focusGifUrl.isNullOrBlank() && coverEmoji == builtIn.emoji
    return if (keepsCover) FolderArts[id] else null
}

private fun art(deep: Long, mid: Long, light: Long, motif: Motif) = FolderArt(Color(deep), Color(mid), Color(light), motif)

internal val FolderArts: Map<String, FolderArt> = mapOf(
    "trending-movies" to art(0xFF4F0A2A, 0xFFE2384D, 0xFFFFC857, Motif.Burst),
    "trending-series" to art(0xFF150F4D, 0xFF4F46E5, 0xFF7FF0D2, Motif.Grid),
    "trending-new-movies" to art(0xFF4A0D12, 0xFFB3252E, 0xFFFFD9B0, Motif.Curtain),
    "trending-new-series" to art(0xFF06394A, 0xFF1593A5, 0xFFFFF0A8, Motif.Bubbles),
    "trending-soon" to art(0xFF140B33, 0xFF5A35A8, 0xFFFFB38A, Motif.Road),
    "trending-best" to art(0xFF3B2A08, 0xFFB98A21, 0xFFFFF0BF, Motif.Beam),
    "season-christmas-movies" to art(0xFF0A3323, 0xFF1C7A4A, 0xFFFF5A4F, Motif.Tree),
    "season-christmas-family" to art(0xFF5C0F16, 0xFFC4303A, 0xFFFFF3E2, Motif.Snow),
    "season-christmas-romance" to art(0xFF1B2A55, 0xFF5B7FC4, 0xFFFFFFFF, Motif.Snow),
    "season-christmas-classics" to art(0xFF2D1B10, 0xFF8A5A2B, 0xFFFFE3A3, Motif.Tree),
    "season-christmas-together" to art(0xFF0E3F4F, 0xFF2C93A0, 0xFFFFE08A, Motif.Bubbles),
    "season-christmas-fire" to art(0xFF4A1207, 0xFFC4511C, 0xFFFFD27A, Motif.Hearts),
    "season-christmas-magic" to art(0xFF1D1450, 0xFF5B4BB8, 0xFFFFE9A6, Motif.Moon),
    "season-valentine-romance" to art(0xFF5B0A2E, 0xFFE03A6B, 0xFFFFD0C8, Motif.Hearts),
    "season-valentine-comedy" to art(0xFF8A2A3A, 0xFFFF7D7D, 0xFFFFF2C2, Motif.Arcs),
    "season-valentine-drama" to art(0xFF3A0618, 0xFF97163F, 0xFFFFA9A0, Motif.Curtain),
    "season-valentine-classics" to art(0xFF2A1720, 0xFF80505F, 0xFFF7E3D3, Motif.Beam),
    "season-awards-best" to art(0xFF33240A, 0xFFAD7F1E, 0xFFFFF1C4, Motif.Beam),
    "season-awards-drama" to art(0xFF3A0A1E, 0xFF9B1F42, 0xFFFFB6A3, Motif.Curtain),
    "season-awards-true" to art(0xFF1D2B3A, 0xFF4E6E8E, 0xFFF3E9D2, Motif.Pages),
    "season-awards-documentary" to art(0xFF15261E, 0xFF3F6B52, 0xFFE9DFB8, Motif.Lens),
    "season-blockbusters-action" to art(0xFF5A1A05, 0xFFF0641E, 0xFFFFE066, Motif.Burst),
    "season-blockbusters-space" to art(0xFF081338, 0xFF2F55D4, 0xFFA5F0FF, Motif.Planet),
    "season-blockbusters-family" to art(0xFF0B5A73, 0xFF22B1C9, 0xFFFFE27A, Motif.Peaks),
    "season-blockbusters-laughs" to art(0xFF7A2E00, 0xFFFFA22B, 0xFFFFF3C0, Motif.Mesas),
    "season-halloween-movies" to art(0xFF1C0B2E, 0xFF5D2A8C, 0xFFFF8A1F, Motif.Moon),
    "season-halloween-horror" to art(0xFF0C0708, 0xFF6B0F14, 0xFFF0452F, Motif.Forest),
    "season-halloween-family" to art(0xFF3D1A02, 0xFFD9701A, 0xFFFFF0C9, Motif.Bubbles),
    "season-halloween-mystery" to art(0xFF0B1A14, 0xFF2C5C46, 0xFFC8F28A, Motif.Keyhole),
    "season-halloween-classics" to art(0xFF141414, 0xFF55505A, 0xFFEDE6F2, Motif.Blinds),
    "genre-action" to art(0xFF5A0F12, 0xFFD8432B, 0xFFFFC145, Motif.Burst),
    "genre-comedy" to art(0xFF8A3A00, 0xFFF39B1F, 0xFFFFE9A8, Motif.Arcs),
    "genre-scifi" to art(0xFF0B1238, 0xFF3E4BC4, 0xFF8FE3FF, Motif.Planet),
    "genre-thriller" to art(0xFF10181F, 0xFF1F5C63, 0xFFE6F2C4, Motif.Spiral),
    "genre-drama" to art(0xFF3A0A1E, 0xFF9B1F42, 0xFFFFB6A3, Motif.Curtain),
    "genre-animation" to art(0xFF28105E, 0xFF7A3FF2, 0xFFFF8AD0, Motif.Bubbles),
    "genre-horror" to art(0xFF0C0708, 0xFF6B0F14, 0xFFF0452F, Motif.Forest),
    "genre-romance" to art(0xFF5B0F3A, 0xFFE0457B, 0xFFFFC2B8, Motif.Hearts),
    "genre-adventure" to art(0xFF0E3B3A, 0xFF2F8F6B, 0xFFFFD27A, Motif.Peaks),
    "genre-crime" to art(0xFF11141C, 0xFF39465F, 0xFFF2C879, Motif.Blinds),
    "genre-fantasy" to art(0xFF1B1147, 0xFF5E3FA8, 0xFFFFE2A0, Motif.Moon),
    "genre-mystery" to art(0xFF0D1F2D, 0xFF27566B, 0xFFFFCF70, Motif.Keyhole),
    "genre-family" to art(0xFF0B4A6F, 0xFF27A3C9, 0xFFFFD95A, Motif.Bubbles),
    "genre-documentary" to art(0xFF15261E, 0xFF3F6B52, 0xFFE9DFB8, Motif.Lens),
    "genre-war" to art(0xFF23230F, 0xFF6A6432, 0xFFE8B25A, Motif.Beam),
    "genre-western" to art(0xFF5C1F0B, 0xFFC9582A, 0xFFFFD08A, Motif.Mesas),
    "mood-feel-good" to art(0xFFB24A12, 0xFFFF9D3C, 0xFFFFF0B8, Motif.Arcs),
    "mood-edge" to art(0xFF180B33, 0xFF6A1FB0, 0xFFFFD23F, Motif.Burst),
    "mood-mind" to art(0xFF0A2540, 0xFF0F7C8A, 0xFFB8FFE4, Motif.Spiral),
    "mood-date" to art(0xFF3D0C2E, 0xFFB3305F, 0xFFFFD2A6, Motif.Hearts),
    "mood-scare" to art(0xFF050608, 0xFF25303A, 0xFFF5F0C8, Motif.Beam),
    "mood-epic" to art(0xFF1C2350, 0xFF6C5BB5, 0xFFFFB88A, Motif.Peaks),
    "mood-cry" to art(0xFF10233F, 0xFF3C6796, 0xFFCBE6FF, Motif.Rain),
    "mood-true" to art(0xFF33241A, 0xFF8A6546, 0xFFF6E7CC, Motif.Pages),
    "decade-2020" to art(0xFF111133, 0xFF5B4BFF, 0xFF7CF5D6, Motif.Bubbles),
    "decade-2010" to art(0xFF0C2B45, 0xFF1E88C9, 0xFFFFE066, Motif.Lens),
    "decade-2000" to art(0xFF1D2A35, 0xFF5E8296, 0xFFE4F6FF, Motif.Planet),
    "decade-1990" to art(0xFF07403F, 0xFF12A08E, 0xFFFF6FA8, Motif.Stripes),
    "decade-1980" to art(0xFF1E0A4A, 0xFFC02BA5, 0xFFFFA24D, Motif.Grid),
    "decade-1970" to art(0xFF4A1E0A, 0xFFC4561C, 0xFFFFC65C, Motif.Arcs),
    "decade-classics" to art(0xFF161616, 0xFF5B5750, 0xFFEFE7D6, Motif.Beam),
    "studio-420" to art(0xFF4B0A0E, 0xFFC2202B, 0xFFFFD9C7, Motif.Pages),
    "studio-3" to art(0xFF0C3C66, 0xFF3C95D6, 0xFFFFF2B0, Motif.Bubbles),
    "studio-41077" to art(0xFF101010, 0xFF4A4A4A, 0xFFF4F1EA, Motif.Stripes),
    "studio-10342" to art(0xFF1E4D3A, 0xFF62A86F, 0xFFF3F0C2, Motif.Peaks),
    "studio-174" to art(0xFF0F2352, 0xFF33599F, 0xFFF0CF7A, Motif.Arcs),
    "studio-2" to art(0xFF121C56, 0xFF4458C0, 0xFFE3E9FF, Motif.Moon),
    "studio-33" to art(0xFF07142B, 0xFF1F5B8F, 0xFFBFE8FF, Motif.Planet),
    "studio-1" to art(0xFF0D2016, 0xFF2E6E47, 0xFFD6F5C9, Motif.Beam),
    "network-49" to art(0xFF17101F, 0xFF4F3A6B, 0xFFE9DDF7, Motif.Grid),
    "network-213" to art(0xFF1C0507, 0xFF97121B, 0xFFFF8B7A, Motif.Curtain),
    "network-2552" to art(0xFF1B1D22, 0xFF59606E, 0xFFF1F4FA, Motif.Lens),
    "franchise-10" to art(0xFF07070F, 0xFF2B2F63, 0xFFFFE071, Motif.Planet),
    "franchise-119" to art(0xFF1D2413, 0xFF66743A, 0xFFF2D08B, Motif.Peaks),
    "franchise-1241" to art(0xFF1A1236, 0xFF5A3C78, 0xFFFFD98A, Motif.Moon),
    "franchise-726871" to art(0xFF6A2F12, 0xFFD98440, 0xFFFFE0AE, Motif.Mesas),
    "franchise-86311" to art(0xFF14204A, 0xFF5146A8, 0xFF9FE6FF, Motif.Burst),
    "franchise-263" to art(0xFF0A0E16, 0xFF27405F, 0xFFF3C26B, Motif.Blinds),
    "franchise-2344" to art(0xFF020D07, 0xFF0E5A33, 0xFF8CFFB4, Motif.Rain),
    "franchise-328" to art(0xFF1E2A10, 0xFF557A2B, 0xFFFFB04A, Motif.Forest),
    "franchise-645" to art(0xFF101114, 0xFF444A55, 0xFFF2EBDD, Motif.Lens),
    "franchise-404609" to art(0xFF12081F, 0xFF7A1E78, 0xFF67E8FF, Motif.Blinds),
    "franchise-87359" to art(0xFF3B0C0A, 0xFFB5321C, 0xFFFFD66B, Motif.Stripes),
    "franchise-9485" to art(0xFF0B1530, 0xFF1C4FA8, 0xFFFF8A3C, Motif.Road),
    "franchise-84" to art(0xFF3E2410, 0xFF9C6428, 0xFFFFDB94, Motif.Keyhole),
    "franchise-264" to art(0xFF1A0E44, 0xFF5B35C9, 0xFFFFAA3D, Motif.Grid),
    "franchise-8091" to art(0xFF050A08, 0xFF1F3B30, 0xFFB9F27C, Motif.Spiral),
    "franchise-10194" to art(0xFF2A74B8, 0xFF6DB9EC, 0xFFFFFFFF, Motif.Bubbles),
)

/**
 * A built-in folder's cover with its [title] on it. [tilt], from -1 to 1 on both axes, is read while drawing: the motif
 * slides over its background as the card tips, so it reads as standing in front of it.
 */
@Composable
internal fun BuiltInFolderCover(
    art: FolderArt,
    title: String?,
    modifier: Modifier = Modifier,
    tilt: () -> Offset = { Offset.Zero },
    liveCover: String? = null,
    isHot: Boolean = false,
) {
    Box(modifier.clipToBounds()) {
        Canvas(Modifier.fillMaxSize()) { drawFolderArt(art, tilt()) }
        if (liveCover != null) {
            AsyncImage(
                model = liveCover,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // A little larger than the tile, to slide under the finger like the drawings do.
                        scaleX = 1.08f
                        scaleY = 1.08f
                        translationX = tilt().x * size.minDimension * 0.03f
                        translationY = tilt().y * size.minDimension * 0.03f
                    }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0.3f to Color.Transparent, 1f to art.deep.scrim()))
                    },
                contentScale = ContentScale.Crop,
            )
        }
        if (isHot) {
            Text(
                stringResource(Res.string.collection_trending_tag),
                Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
            )
        }
        if (title != null) {
            BasicText(
                text = title,
                modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 11.dp),
                style = MaterialTheme.typography.titleLarge.copy(
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.02).em,
                    lineHeight = 1.05.em,
                ),
                autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 22.sp, stepSize = 1.sp),
                maxLines = title.count { it == ' ' }.plus(1).coerceAtMost(3), // shrinks a long word instead of breaking it
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun DrawScope.drawFolderArt(art: FolderArt, tilt: Offset) {
    drawRect(Brush.linearGradient(listOf(art.mid, art.deep), start = Offset(size.width * 0.2f, 0f), end = Offset(size.width * 0.8f, size.height)))
    val reach = size.minDimension
    val near = tilt * (reach * 0.07f)
    val far = tilt * (reach * 0.03f)
    when (art.motif) {
        Motif.Burst -> burst(art, near)
        Motif.Peaks -> peaks(art, near, far)
        Motif.Bubbles -> bubbles(art, near, far)
        Motif.Arcs -> arcs(art, near)
        Motif.Blinds -> blinds(art, near, far)
        Motif.Lens -> lens(art, near, far)
        Motif.Curtain -> curtain(art, near)
        Motif.Moon -> moon(art, near, far)
        Motif.Forest -> forest(art, near, far)
        Motif.Keyhole -> keyhole(art, near, far)
        Motif.Hearts -> hearts(art, near, far)
        Motif.Planet -> planet(art, near, far)
        Motif.Spiral -> spiral(art, near)
        Motif.Mesas -> mesas(art, near, far)
        Motif.Rain -> rain(art, near, far)
        Motif.Pages -> pages(art, near, far)
        Motif.Stripes -> stripes(art, near)
        Motif.Grid -> grid(art, near, far)
        Motif.Beam -> beam(art, near, far)
        Motif.Road -> road(art, near, far)
        Motif.Tree -> tree(art, near, far)
        Motif.Snow -> snow(art, near, far)
    }
    // Keeps the white title readable on the light motifs.
    drawRect(Brush.verticalGradient(0.42f to Color.Transparent, 1f to art.deep.scrim()))
}

private fun Color.scrim(): Color = Color(red * 0.35f, green * 0.35f, blue * 0.35f, 0.88f)

/** A place on the art, from 0 to 1 on both axes. */
private fun DrawScope.at(x: Float, y: Float, shift: Offset = Offset.Zero) = Offset(size.width * x, size.height * y) + shift

private fun DrawScope.shape(color: Color, points: List<Offset>) {
    drawPath(
        Path().apply {
            points.forEachIndexed { index, point -> if (index == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y) }
            close()
        },
        color,
    )
}

/** A fir in three layers with a star on top, snow falling behind it. */
private fun DrawScope.tree(art: FolderArt, near: Offset, far: Offset) {
    stars(Color.White, count = 26, far)
    val unit = size.minDimension
    val top = Offset(size.width * 0.62f, size.height * 0.16f) + near
    repeat(3) { layer ->
        val y = top.y + unit * 0.17f * layer
        val half = unit * (0.17f + 0.085f * layer)
        val green = lerp(art.mid, Color.White, 0.42f - 0.1f * layer)
        shape(green, listOf(Offset(top.x, y), Offset(top.x + half, y + unit * 0.3f), Offset(top.x - half, y + unit * 0.3f)))
    }
    listOf(-0.07f to 0.22f, 0.08f to 0.3f, -0.13f to 0.42f, 0.03f to 0.5f, 0.17f to 0.54f).forEachIndexed { index, (x, y) ->
        drawCircle(if (index % 2 == 0) art.light else Color.White, unit * 0.022f, top + Offset(unit * x, unit * y))
    }
    drawCircle(Color.White.copy(alpha = 0.25f), unit * 0.1f, top)
    drawCircle(Color(0xFFFFE08A), unit * 0.04f, top)
}

/** Snowflakes: six arms, two of them large. */
private fun DrawScope.snow(art: FolderArt, near: Offset, far: Offset) {
    stars(art.light, count = 30, far)
    val unit = size.minDimension
    listOf(Triple(0.68f, 0.36f, 0.27f), Triple(0.3f, 0.3f, 0.13f), Triple(0.92f, 0.74f, 0.12f)).forEach { (x, y, radius) ->
        val center = at(x, y, near)
        val r = unit * radius
        repeat(6) { arm ->
            val angle = PI.toFloat() / 3 * arm
            val along = Offset(cos(angle), sin(angle))
            drawLine(art.light, center, center + along * r, strokeWidth = r * 0.09f, cap = StrokeCap.Round)
            listOf(-1, 1).forEach { side ->
                val twig = angle + side * PI.toFloat() / 4
                val from = center + along * (r * 0.58f)
                drawLine(art.light, from, from + Offset(cos(twig), sin(twig)) * (r * 0.3f), strokeWidth = r * 0.07f, cap = StrokeCap.Round)
            }
        }
    }
}

/** Scattered dots that are the same every time. */
private fun DrawScope.stars(color: Color, count: Int, shift: Offset) {
    repeat(count) { index ->
        val x = (index * 0.618034f + 0.13f) % 1f
        val y = (index * 0.381966f * 1.7f + 0.07f) % 0.7f
        drawCircle(color.copy(alpha = 0.35f + 0.5f * ((index * 7) % 5) / 5f), size.minDimension * (0.006f + 0.005f * (index % 3)), at(x, y, shift))
    }
}

private fun DrawScope.burst(art: FolderArt, near: Offset) {
    val center = at(0.62f, 0.36f, near)
    val reach = size.maxDimension * 1.4f
    val rays = 14
    repeat(rays) { index ->
        val from = 2 * PI * index / rays
        val to = from + PI / rays
        shape(
            art.light.copy(alpha = 0.26f), listOf(center,
            center + Offset(cos(from).toFloat(), sin(from).toFloat()) * reach,
            center + Offset(cos(to).toFloat(), sin(to).toFloat()) * reach))
    }
    val r = size.minDimension
    val star = Path().apply {
        repeat(24) { index ->
            val radius = r * if (index % 2 == 0) 0.34f else 0.2f
            val angle = PI * index / 12 + 0.2
            val point = center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * radius
            if (index == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
        }
        close()
    }
    drawPath(star, art.light)
    drawCircle(art.mid, r * 0.11f, center)
}

private fun DrawScope.peaks(art: FolderArt, near: Offset, far: Offset) {
    drawCircle(art.light, size.minDimension * 0.17f, at(0.68f, 0.27f, far))
    shape(art.light.copy(alpha = 0.35f), listOf(at(-0.2f, 1f, far), at(0.2f, 0.42f, far), at(0.42f, 0.62f, far), at(0.74f, 0.36f, far), at(1.2f, 0.8f, far), at(1.2f, 1f, far)))
    shape(art.mid.copy(alpha = 0.95f), listOf(at(-0.2f, 1.1f, near * 0.7f), at(0.02f, 0.7f, near * 0.7f), at(0.4f, 0.46f, near * 0.7f), at(0.78f, 0.78f, near * 0.7f), at(1.2f, 0.6f, near * 0.7f), at(1.2f, 1.1f, near * 0.7f)))
    shape(Color.White.copy(alpha = 0.75f), listOf(at(0.4f, 0.46f, near * 0.7f), at(0.27f, 0.542f, near * 0.7f), at(0.36f, 0.56f, near * 0.7f), at(0.42f, 0.53f, near * 0.7f), at(0.5f, 0.544f, near * 0.7f)))
    shape(art.deep, listOf(at(-0.2f, 1.2f, near), at(-0.2f, 0.8f, near), at(0.22f, 0.7f, near), at(0.6f, 0.9f, near), at(1.2f, 0.74f, near), at(1.2f, 1.2f, near)))
}

private fun DrawScope.bubbles(art: FolderArt, near: Offset, far: Offset) {
    val r = size.minDimension
    drawCircle(art.deep.copy(alpha = 0.5f), r * 0.42f, at(0.12f, 0.2f, far))
    drawCircle(art.light, r * 0.27f, at(0.66f, 0.3f, near))
    drawCircle(art.mid.copy(alpha = 0.75f), r * 0.2f, at(0.44f, 0.46f, near * 0.6f))
    drawCircle(Color.White.copy(alpha = 0.85f), r * 0.07f, at(0.3f, 0.22f, near * 1.4f))
    drawCircle(art.light.copy(alpha = 0.6f), r * 0.11f, at(0.9f, 0.56f, near * 1.2f))
    drawCircle(Color.White.copy(alpha = 0.35f), r * 0.05f, at(0.58f, 0.21f, near))
}

private fun DrawScope.arcs(art: FolderArt, near: Offset) {
    val r = size.minDimension
    val center = at(0.5f, 0.56f)
    val colors = listOf(art.light, art.mid, art.deep, art.light.copy(alpha = 0.85f))
    colors.forEachIndexed { index, color ->
        drawCircle(color, r * (0.62f - index * 0.14f), center + near * (index * 0.35f))
    }
    drawCircle(Color.White, r * 0.08f, center + near * 1.4f)
}

private fun DrawScope.blinds(art: FolderArt, near: Offset, far: Offset) {
    drawCircle(Brush.radialGradient(listOf(art.light.copy(alpha = 0.9f), Color.Transparent), at(0.72f, 0.28f, far), size.minDimension * 0.75f), size.minDimension * 0.75f, at(0.72f, 0.28f, far))
    val slat = size.height * 0.055f
    rotate(-14f) {
        repeat(14) { index ->
            drawRect(art.deep, Offset(-size.width * 0.5f, slat * 2 * index - size.height * 0.15f) + near, Size(size.width * 2, slat))
        }
    }
}

private fun DrawScope.lens(art: FolderArt, near: Offset, far: Offset) {
    val r = size.minDimension
    val center = at(0.58f, 0.36f)
    drawCircle(art.light, r * 0.4f, center + far)
    drawCircle(art.deep, r * 0.35f, center + far)
    drawCircle(art.mid, r * 0.27f, center + near * 0.6f)
    drawCircle(art.deep, r * 0.18f, center + near)
    drawCircle(art.light, r * 0.06f, center + near * 1.5f + Offset(-r * 0.07f, -r * 0.07f))
}

private fun DrawScope.curtain(art: FolderArt, near: Offset) {
    val folds = 7
    val width = size.width / folds
    repeat(folds + 2) { index ->
        val left = (index - 1) * width + near.x * (0.4f + 0.2f * (index % 3))
        drawRect(
            Brush.horizontalGradient(listOf(art.deep, art.mid, art.light.copy(alpha = 0.55f), art.mid, art.deep), left, left + width),
            Offset(left, 0f),
            Size(width + 1f, size.height),
        )
    }
    val spot = at(0.5f, 0.42f, near)
    drawCircle(Brush.radialGradient(listOf(art.light.copy(alpha = 0.65f), Color.Transparent), spot, size.minDimension * 0.5f), size.minDimension * 0.5f, spot)
}

private fun DrawScope.moon(art: FolderArt, near: Offset, far: Offset) {
    stars(art.light, 22, far)
    val r = size.minDimension * 0.27f
    val center = at(0.6f, 0.32f, near)
    drawCircle(Brush.radialGradient(listOf(art.light.copy(alpha = 0.35f), Color.Transparent), center, r * 2.1f), r * 2.1f, center)
    val moon = Path().apply { addOval(Rect(center, r)) }
    val bite = Path().apply { addOval(Rect(center + Offset(-r * 0.5f, -r * 0.22f), r * 0.86f)) }
    drawPath(Path.combine(PathOperation.Difference, moon, bite), art.light)
    drawOval(art.mid.copy(alpha = 0.8f), at(-0.3f, 0.66f, near), Size(size.width, size.height * 0.5f))
    drawOval(art.deep, at(0.2f, 0.72f, near * 1.3f), Size(size.width * 1.2f, size.height * 0.5f))
}

private fun DrawScope.forest(art: FolderArt, near: Offset, far: Offset) {
    drawCircle(art.light, size.minDimension * 0.24f, at(0.56f, 0.34f, far))
    repeat(3) { layer ->
        val shift = far + (near - far) * (layer / 2f)
        val color = lerp(art.mid, art.deep, 0.35f + layer * 0.32f)
        val count = 5 - layer
        repeat(count + 2) { index ->
            val x = (index - 0.5f + layer * 0.3f) / count
            val top = 0.38f + layer * 0.12f + 0.07f * ((index * 3 + layer) % 3)
            val half = 0.11f + layer * 0.03f
            shape(color, listOf(at(x, top, shift), at(x + half, 1.1f, shift), at(x - half, 1.1f, shift)))
        }
    }
}

private fun DrawScope.keyhole(art: FolderArt, near: Offset, far: Offset) {
    val r = size.minDimension
    val center = at(0.55f, 0.33f)
    drawCircle(art.mid, r * 0.44f, center + far)
    drawCircle(art.light, r * 0.44f, center + far, style = Stroke(r * 0.025f))
    drawCircle(art.light, r * 0.15f, center + near)
    shape(art.light, listOf(center + near + Offset(-r * 0.06f, r * 0.08f), center + near + Offset(r * 0.06f, r * 0.08f), center + near + Offset(r * 0.13f, r * 0.34f), center + near + Offset(-r * 0.13f, r * 0.34f)))
}

private fun DrawScope.hearts(art: FolderArt, near: Offset, far: Offset) {
    val r = size.minDimension * 0.27f
    val left = at(0.5f, 0.36f, far) - Offset(r * 0.5f, 0f)
    val right = at(0.5f, 0.36f, near) + Offset(r * 0.5f, 0f)
    drawCircle(art.light, r, left)
    drawCircle(art.mid, r, right)
    val a = Path().apply { addOval(Rect(left, r)) }
    val b = Path().apply { addOval(Rect(right, r)) }
    drawPath(Path.combine(PathOperation.Intersect, a, b), Color.White)
}

private fun DrawScope.planet(art: FolderArt, near: Offset, far: Offset) {
    stars(art.light, 26, far)
    val r = size.minDimension * 0.25f
    val center = at(0.56f, 0.35f, near)
    val ring = Size(r * 3.5f, r * 0.95f)
    val ringAt = center - Offset(ring.width / 2, ring.height / 2)
    rotate(-18f, center) {
        drawArc(art.light.copy(alpha = 0.7f), 180f, 180f, false, ringAt, ring, style = Stroke(r * 0.13f))
        drawCircle(Brush.linearGradient(listOf(art.light, art.mid, art.deep), center - Offset(r, r), center + Offset(r, r)), r, center)
        drawArc(art.light, 0f, 180f, false, ringAt, ring, style = Stroke(r * 0.13f, cap = StrokeCap.Butt))
    }
}

private fun DrawScope.spiral(art: FolderArt, near: Offset) {
    val r = size.minDimension
    val center = at(0.55f, 0.36f)
    val turns = 4.5f
    val steps = 180
    val path = Path()
    repeat(steps + 1) { index ->
        val t = index / steps.toFloat()
        val angle = t * turns * 2 * PI
        // The middle of the spiral leans further than its rim, like looking into a well.
        val point = center + near * (1.6f * (1 - t)) + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (r * 0.62f * t)
        if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
    }
    drawPath(path, art.light.copy(alpha = 0.9f), style = Stroke(r * 0.045f, cap = StrokeCap.Round))
}

private fun DrawScope.mesas(art: FolderArt, near: Offset, far: Offset) {
    drawCircle(art.light, size.minDimension * 0.25f, at(0.42f, 0.36f, far))
    val back = near * 0.6f
    shape(art.mid, listOf(at(0.5f, 1.1f, back), at(0.58f, 0.5f, back), at(0.62f, 0.46f, back), at(0.86f, 0.46f, back), at(0.9f, 0.52f, back), at(1.05f, 1.1f, back)))
    shape(art.mid.copy(alpha = 0.85f), listOf(at(-0.2f, 1.1f, back), at(-0.2f, 0.6f, back), at(0.12f, 0.6f, back), at(0.2f, 1.1f, back)))
    shape(art.deep, listOf(at(-0.2f, 1.2f, near), at(-0.2f, 0.78f, near), at(0.3f, 0.7f, near), at(0.7f, 0.76f, near), at(1.2f, 0.68f, near), at(1.2f, 1.2f, near)))
}

private fun DrawScope.rain(art: FolderArt, near: Offset, far: Offset) {
    val columns = 11
    repeat(columns) { column ->
        val depth = (column * 5) % 3
        val shift = far + (near - far) * (depth / 2f)
        repeat(5) { row ->
            val x = (column + 0.5f) / columns
            val y = (row * 0.24f + (column * 0.37f) % 0.24f) - 0.06f
            drawLine(
                art.light.copy(alpha = 0.25f + depth * 0.3f),
                at(x, y, shift),
                at(x, y + 0.07f + depth * 0.035f, shift),
                strokeWidth = size.minDimension * (0.01f + depth * 0.008f),
                cap = StrokeCap.Round,
            )
        }
    }
}

private fun DrawScope.pages(art: FolderArt, near: Offset, far: Offset) {
    val sheet = Size(size.minDimension * 0.42f, size.minDimension * 0.56f)
    val center = at(0.6f, 0.38f)
    listOf(art.deep to 16f, art.mid to 4f, art.light to -9f).forEachIndexed { index, (color, angle) ->
        val middle = center + far + (near - far) * (index / 2f)
        rotate(angle, middle) {
            drawRect(color, middle - Offset(sheet.width / 2, sheet.height / 2), sheet)
            if (index == 2) {
                repeat(4) { line ->
                    drawRect(
                        art.mid.copy(alpha = 0.55f),
                        middle + Offset(-sheet.width * 0.34f, -sheet.height * 0.3f + line * sheet.height * 0.16f),
                        Size(sheet.width * if (line == 3) 0.4f else 0.68f, sheet.height * 0.05f),
                    )
                }
            }
        }
    }
}

private fun DrawScope.stripes(art: FolderArt, near: Offset) {
    val band = size.maxDimension * 0.11f
    rotate(-32f) {
        listOf(art.light, art.mid, Color.White.copy(alpha = 0.85f), art.deep, art.light.copy(alpha = 0.6f)).forEachIndexed { index, color ->
            drawRect(color, Offset(-size.width, size.height * 0.16f + index * band) + near * (0.4f + index * 0.25f), Size(size.width * 3, band * 0.72f))
        }
    }
}

private fun DrawScope.grid(art: FolderArt, near: Offset, far: Offset) {
    val horizon = 0.56f
    val sun = at(0.5f, horizon - 0.14f, far)
    val r = size.minDimension * 0.27f
    drawCircle(Brush.verticalGradient(listOf(art.light, art.mid), sun.y - r, sun.y + r), r, sun)
    drawRect(art.deep, at(-0.2f, horizon), Size(size.width * 1.4f, size.height))
    val line = art.light.copy(alpha = 0.75f)
    val stroke = size.minDimension * 0.008f
    val vanishing = at(0.5f, horizon) + Offset(near.x, 0f)
    for (index in -7..7) drawLine(line, vanishing + Offset(index * size.width * 0.035f, 0f), at(0.5f + index * 0.3f, 1.1f), stroke)
    repeat(6) { index -> at(0f, horizon + 0.5f * (index / 5f) * (index / 5f)).let { drawLine(line, it, it + Offset(size.width, 0f), stroke) } }
}

private fun DrawScope.beam(art: FolderArt, near: Offset, far: Offset) {
    val lamp = at(0.08f, 0.16f)
    val end = at(0.98f, 0.62f, near)
    val spread = size.minDimension * 0.42f
    drawPath(
        Path().apply {
            moveTo(lamp.x, lamp.y)
            lineTo(end.x, end.y - spread)
            lineTo(end.x - spread * 0.5f, end.y + spread)
            close()
        },
        Brush.linearGradient(listOf(art.light, art.light.copy(alpha = 0.12f)), lamp, end),
    )
    drawCircle(art.light, size.minDimension * 0.075f, lamp)
    stars(art.light, 9, far)
}

private fun DrawScope.road(art: FolderArt, near: Offset, far: Offset) {
    val top = at(0.56f, 0.34f, far)
    drawCircle(Brush.radialGradient(listOf(art.light, Color.Transparent), top, size.minDimension * 0.6f), size.minDimension * 0.6f, top)
    shape(art.deep, listOf(at(-0.3f, 1.1f, near), top + Offset(-size.width * 0.02f, 0f), top + Offset(size.width * 0.02f, 0f), at(1.3f, 1.1f, near)))
    repeat(4) { index ->
        val from = 0.12f + index * 0.22f
        val to = from + 0.05f + index * 0.03f
        val foot = at(0.5f, 1.1f, near)
        drawLine(art.light, top + (foot - top) * from, top + (foot - top) * to, size.minDimension * (0.008f + index * 0.011f))
    }
}
