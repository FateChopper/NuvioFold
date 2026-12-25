package com.nuvio.app.foldable.screens

import androidx.window.layout.FoldingFeature.Orientation
import androidx.window.layout.FoldingFeature.State

/** Where the hinge is and how far it is bent. Null [state] means the window has no folding feature. */
enum class Posture(val state: State?) {
    Flat(State.FLAT),
    Book(State.HALF_OPENED),
    Tabletop(State.HALF_OPENED),
    None(null),
}

/**
 * One window of the device matrix in PIPELINE.md. The hinge axis is physical, so tabletop on a book-style
 * foldable (Z Fold, Pixel Fold inner screens) is the rotated window: the hinge is horizontal only after rotating.
 */
enum class FoldDevice(
    val widthDp: Int,
    val heightDp: Int,
    val posture: Posture,
    val hinge: Orientation? = null,
) {
    FoldCover(360, 800, Posture.None),
    FoldInnerFlat(840, 900, Posture.Flat, Orientation.VERTICAL),
    FoldInnerBook(840, 900, Posture.Book, Orientation.VERTICAL),
    FoldInnerTabletop(900, 840, Posture.Tabletop, Orientation.HORIZONTAL),
    PixelFoldInnerFlat(900, 760, Posture.Flat, Orientation.VERTICAL),
    PixelFoldInnerTabletop(760, 900, Posture.Tabletop, Orientation.HORIZONTAL),
    FlipFlat(412, 915, Posture.Flat, Orientation.HORIZONTAL),
    FlipTabletop(412, 915, Posture.Tabletop, Orientation.HORIZONTAL),
    Phone(360, 640, Posture.None),

    /** Z Fold 6 inner screen in a portrait split: a Medium window that shows the rail (600–839 dp). */
    FoldInnerPortraitMedium(673, 841, Posture.None),

    /** A non-foldable phone held landscape ([Phone] turned sideways), to watch the grid's column formula away from foldables. */
    PhoneLandscape(640, 360, Posture.None),

    /** Pixel Fold inner screen bent like a book (900 × 760 dp, vertical hinge); only [FoldMenuDialogMatrixTest] shoots it. */
    PixelFoldInnerBook(900, 760, Posture.Book, Orientation.VERTICAL),
    ;

    /** The window as the app first lays it out. */
    val window: DeviceWindow
        get() = DeviceWindow(widthDp, heightDp, hinge)

    /**
     * The window the player gets: LockPlayerToLandscape forces landscape unless the device is half-opened, so
     * portrait windows that are not half-opened are turned sideways (and their hinge with them).
     */
    val playerWindow: DeviceWindow
        get() = if (posture.state != State.HALF_OPENED && heightDp > widthDp) window.rotated() else window

    /** Kebab-case name used in screenshot file names, e.g. `fold-inner-tabletop`. */
    val fileName: String
        get() = name.replace(Regex("(?<=[a-z])(?=[A-Z])"), "-").lowercase()

    companion object {
        /** The windows of the screen, mini-player, first-run and classic-nav matrices: every device but [PixelFoldInnerBook]. */
        val matrix: List<FoldDevice> = entries - PixelFoldInnerBook
    }
}

/** A window size in dp and its hinge axis, if any; [locale] (e.g. `de`) switches the app's language, English when null. */
data class DeviceWindow(val widthDp: Int, val heightDp: Int, val hinge: Orientation?, val locale: String? = null) {
    /** Robolectric resource qualifiers for this window, rendered at 2x so text stays legible in the PNGs. */
    val qualifiers: String
        get() = listOfNotNull(locale, "w${widthDp}dp-h${heightDp}dp-${if (widthDp > heightDp) "land" else "port"}-xhdpi")
            .joinToString("-")

    fun rotated() = copy(
        widthDp = heightDp,
        heightDp = widthDp,
        hinge = when (hinge) {
            Orientation.VERTICAL -> Orientation.HORIZONTAL
            Orientation.HORIZONTAL -> Orientation.VERTICAL
            else -> null
        },
    )
}
