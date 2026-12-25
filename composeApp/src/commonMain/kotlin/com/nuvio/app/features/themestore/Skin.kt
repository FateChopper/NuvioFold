package com.nuvio.app.features.themestore

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.glass.FoldAmbienceLight
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.skin_binge_description
import nuvio.composeapp.generated.resources.skin_binge_tagline
import nuvio.composeapp.generated.resources.skin_blue_description
import nuvio.composeapp.generated.resources.skin_blue_tagline
import nuvio.composeapp.generated.resources.skin_glass_description
import nuvio.composeapp.generated.resources.skin_glass_tagline
import nuvio.composeapp.generated.resources.skin_group_consoles
import nuvio.composeapp.generated.resources.skin_group_nuvio
import nuvio.composeapp.generated.resources.skin_group_streaming
import nuvio.composeapp.generated.resources.skin_handheld_description
import nuvio.composeapp.generated.resources.skin_handheld_tagline
import nuvio.composeapp.generated.resources.skin_nuvio_description
import nuvio.composeapp.generated.resources.skin_nuvio_tagline
import nuvio.composeapp.generated.resources.skin_plaza_description
import nuvio.composeapp.generated.resources.skin_plaza_tagline
import nuvio.composeapp.generated.resources.skin_storybook_description
import nuvio.composeapp.generated.resources.skin_storybook_tagline
import org.jetbrains.compose.resources.StringResource

/** The colours of one version of a skin. Text colours keep 4.5:1 on [background], [surface] and [card] (SkinContrastTest). */
@Immutable
internal data class SkinPalette(
    val name: String,
    val background: Color,
    val surface: Color,
    val card: Color,
    val ink: Color,
    val inkSoft: Color,
    val accent: Color,
    val onAccent: Color,
    val accentAlt: Color,
    val border: Color,
    /** The far end of a page's background gradient. */
    val backgroundEnd: Color = background,
    val light: Boolean = false,
)

internal enum class SkinTypeface { App, Glass, Rounded, Plain, Condensed, Source, Commissioner }

/** How a skin moves between tabs. Each one but [Dock] has a narrow and a wide form in SkinNavigation.kt. */
internal enum class SkinNavigationKind { Dock, SplitCapsule, HeaderTabs, PillTabs, Rail, GlossyButtons, RoundButtons }

/** Which Home a skin shows. [Nuvio] is the app's own HomeScreen. */
internal enum class SkinHomeKind { Nuvio, Panes, Billboard, Wide, Worlds, TileGrid, TileRow }

internal enum class SkinGroup(val title: StringResource) {
    Nuvio(Res.string.skin_group_nuvio),
    Consoles(Res.string.skin_group_consoles),
    Streaming(Res.string.skin_group_streaming),
}

/**
 * One theme of the theme store: colours, type, shapes, navigation and Home. The rest of the app follows through the theme
 * tokens (SkinTheme.kt). [id] is stored, so it never changes.
 *
 * Without [palettes] the skin takes its colours from Settings → Appearance, as the app does by itself.
 */
@Immutable
internal data class Skin(
    val id: String,
    val name: String,
    val group: SkinGroup,
    val tagline: StringResource,
    val description: StringResource,
    val palettes: List<SkinPalette> = emptyList(),
    val typeface: SkinTypeface = SkinTypeface.App,
    val navigation: SkinNavigationKind = SkinNavigationKind.Dock,
    val home: SkinHomeKind = SkinHomeKind.Nuvio,
    /** False draws every glass surface solid, in the theme's own colours. */
    val glass: Boolean = false,
    val cardCorner: Dp = 24.dp,
    val buttonCorner: Dp = 16.dp,
    val posterCorner: Dp = 12.dp,
    /** The lights behind every page of a glass skin; the app's own when null. */
    val lights: List<FoldAmbienceLight>? = null,
) {
    /** For pages that are always dark: title pages, the player and what leads to it. */
    val darkPalette: SkinPalette? get() = palettes.firstOrNull { !it.light }
}

/** The skin in use and which of its palettes. */
@Immutable
internal data class SkinChoice(val skin: Skin, val palette: SkinPalette?) {
    fun dark(): SkinChoice = if (palette?.light == true) copy(palette = skin.darkPalette) else this
}

internal val LocalSkin = staticCompositionLocalOf { SkinChoice(Skins.Nuvio, null) }

internal object Skins {
    val Nuvio = Skin(
        id = "nuvio",
        name = "Nuvio",
        group = SkinGroup.Nuvio,
        tagline = Res.string.skin_nuvio_tagline,
        description = Res.string.skin_nuvio_description,
        glass = true,
    )

    val LiquidGlass = Skin(
        id = "liquid-glass",
        name = "Liquid Glass",
        group = SkinGroup.Nuvio,
        tagline = Res.string.skin_glass_tagline,
        description = Res.string.skin_glass_description,
        palettes = listOf(
            SkinPalette(
                name = "Aurora",
                background = Color(0xFF14245C),
                surface = Color(0xFF23306B),
                card = Color(0xFF2B3A7A),
                ink = Color.White,
                inkSoft = Color(0xFFD9DEF5),
                accent = Color(0xFF8FE3FF),
                onAccent = Color(0xFF06223A),
                accentAlt = Color(0xFFFFA8D9),
                border = Color(0x55FFFFFF),
            ),
        ),
        typeface = SkinTypeface.Glass,
        navigation = SkinNavigationKind.SplitCapsule,
        home = SkinHomeKind.Panes,
        glass = true,
        cardCorner = 32.dp,
        buttonCorner = 28.dp,
        posterCorner = 20.dp,
        lights = listOf(
            FoldAmbienceLight(Color(0xFF0B7C9E), Offset(0.95f, 0.02f), 0.62f),
            FoldAmbienceLight(Color(0xFF2E55D4), Offset(0.10f, 0.22f), 0.60f),
            FoldAmbienceLight(Color(0xFF9A2F9E), Offset(0.88f, 0.52f), 0.58f),
            FoldAmbienceLight(Color(0xFFB23A5E), Offset(0.08f, 0.82f), 0.55f),
            FoldAmbienceLight(Color(0xFF5B34B8), Offset(0.62f, 1.00f), 0.55f),
        ),
    )

    val Plaza = Skin(
        id = "plaza",
        name = "Plaza",
        group = SkinGroup.Consoles,
        tagline = Res.string.skin_plaza_tagline,
        description = Res.string.skin_plaza_description,
        palettes = listOf(
            SkinPalette(
                name = "Daylight",
                background = Color(0xFFF7FAFC),
                backgroundEnd = Color(0xFFCFE6F1),
                surface = Color.White,
                card = Color(0xFFEAF2F7),
                ink = Color(0xFF33424E),
                inkSoft = Color(0xFF55656F),
                accent = Color(0xFF00759A),
                onAccent = Color.White,
                accentAlt = Color(0xFF9BD9EE),
                border = Color(0xFFC3D3DD),
                light = true,
            ),
            SkinPalette(
                name = "Night",
                background = Color(0xFF16232E),
                backgroundEnd = Color(0xFF0B4058),
                surface = Color(0xFF223542),
                card = Color(0xFF2A414F),
                ink = Color(0xFFF2F8FB),
                inkSoft = Color(0xFFB9CBD6),
                accent = Color(0xFF5FD0F0),
                onAccent = Color(0xFF06222E),
                accentAlt = Color(0xFF2F7E9A),
                border = Color(0xFF45606F),
            ),
        ),
        typeface = SkinTypeface.Rounded,
        navigation = SkinNavigationKind.GlossyButtons,
        home = SkinHomeKind.TileGrid,
        cardCorner = 26.dp,
        buttonCorner = 24.dp,
        posterCorner = 18.dp,
    )

    val Handheld = Skin(
        id = "handheld",
        name = "Handheld",
        group = SkinGroup.Consoles,
        tagline = Res.string.skin_handheld_tagline,
        description = Res.string.skin_handheld_description,
        palettes = listOf(
            SkinPalette(
                name = "White",
                background = Color(0xFFEBEBEB),
                surface = Color(0xFFF7F7F7),
                card = Color(0xFFFDFDFD),
                ink = Color(0xFF2D2D2D),
                inkSoft = Color(0xFF5E5E5E),
                accent = Color(0xFF2B50D8),
                onAccent = Color.White,
                accentAlt = Color(0xFF13B9D6),
                border = Color(0xFFCDCDCD),
                light = true,
            ),
            SkinPalette(
                name = "Black",
                background = Color(0xFF2D2D2D),
                surface = Color(0xFF383838),
                card = Color(0xFF434343),
                ink = Color.White,
                inkSoft = Color(0xFFC6C6C6),
                accent = Color(0xFF00FFCB),
                onAccent = Color(0xFF06312A),
                accentAlt = Color(0xFF22C3E6),
                border = Color(0xFF5A5A5A),
            ),
        ),
        typeface = SkinTypeface.Plain,
        navigation = SkinNavigationKind.RoundButtons,
        home = SkinHomeKind.TileRow,
        cardCorner = 4.dp,
        buttonCorner = 4.dp,
        posterCorner = 2.dp,
    )

    val BingeNight = Skin(
        id = "binge-night",
        name = "Binge Night",
        group = SkinGroup.Streaming,
        tagline = Res.string.skin_binge_tagline,
        description = Res.string.skin_binge_description,
        palettes = listOf(
            SkinPalette(
                name = "Black",
                background = Color.Black,
                surface = Color(0xFF181818),
                card = Color(0xFF262626),
                ink = Color.White,
                inkSoft = Color(0xFFB8B8B8),
                accent = Color(0xFFE32636),
                onAccent = Color.White,
                accentAlt = Color(0xFF7A0F18),
                border = Color(0xFF3D3D3D),
            ),
        ),
        typeface = SkinTypeface.Condensed,
        navigation = SkinNavigationKind.HeaderTabs,
        home = SkinHomeKind.Billboard,
        cardCorner = 6.dp,
        buttonCorner = 4.dp,
        posterCorner = 4.dp,
    )

    val BlueHour = Skin(
        id = "blue-hour",
        name = "Blue Hour",
        group = SkinGroup.Streaming,
        tagline = Res.string.skin_blue_tagline,
        description = Res.string.skin_blue_description,
        palettes = listOf(
            SkinPalette(
                name = "Dusk",
                background = Color(0xFF0D1722),
                surface = Color(0xFF182838),
                card = Color(0xFF22364A),
                ink = Color.White,
                inkSoft = Color(0xFFAFBFCD),
                accent = Color(0xFF3DA9FF),
                onAccent = Color(0xFF04192B),
                accentAlt = Color(0xFF1B5E95),
                border = Color(0xFF30465A),
            ),
        ),
        typeface = SkinTypeface.Source,
        navigation = SkinNavigationKind.PillTabs,
        home = SkinHomeKind.Wide,
        cardCorner = 12.dp,
        buttonCorner = 8.dp,
        posterCorner = 8.dp,
    )

    val Storybook = Skin(
        id = "storybook",
        name = "Storybook",
        group = SkinGroup.Streaming,
        tagline = Res.string.skin_storybook_tagline,
        description = Res.string.skin_storybook_description,
        palettes = listOf(
            SkinPalette(
                name = "Midnight",
                background = Color(0xFF0B1238),
                backgroundEnd = Color(0xFF2A1A5E),
                surface = Color(0xFF1B2556),
                card = Color(0xFF263168),
                ink = Color(0xFFF9F9FF),
                inkSoft = Color(0xFFC2C8EA),
                accent = Color(0xFF9CC4FF),
                onAccent = Color(0xFF0A1740),
                accentAlt = Color(0xFFE3A7FF),
                border = Color(0xFF4A568F),
            ),
        ),
        typeface = SkinTypeface.Commissioner,
        navigation = SkinNavigationKind.Rail,
        home = SkinHomeKind.Worlds,
        cardCorner = 20.dp,
        buttonCorner = 28.dp,
        posterCorner = 14.dp,
    )

    val all: List<Skin> = listOf(Nuvio, LiquidGlass, Plaza, Handheld, BingeNight, BlueHour, Storybook)

    /** The choice stored as `<skin>/<palette>`. Anything unknown is the app's own look. */
    fun decode(stored: String?): SkinChoice {
        val skin = all.firstOrNull { it.id == stored?.substringBefore('/') } ?: Nuvio
        val palette = skin.palettes.firstOrNull { it.name == stored?.substringAfter('/', "") } ?: skin.palettes.firstOrNull()
        return SkinChoice(skin, palette)
    }

    fun encode(choice: SkinChoice): String = listOfNotNull(choice.skin.id, choice.palette?.name).joinToString("/")
}
