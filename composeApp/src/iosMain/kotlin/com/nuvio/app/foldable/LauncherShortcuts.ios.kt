package com.nuvio.app.foldable

/** Home Screen quick actions are not offered on iOS. */
internal actual object LauncherShortcuts {
    actual fun publish(shortcuts: List<TitleShortcut>) = Unit
}
