package com.nuvio.app.foldable.screens

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.window.layout.FoldingFeature.State
import com.nuvio.app.App
import com.nuvio.app.AppEnvironment
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.library.LibraryDisplaySettingsRepository
import com.nuvio.app.features.library.LibraryLayoutMode
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.settings.NavBarStyle
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.features.updater.AndroidAppUpdaterPlatform
import com.nuvio.app.foldable.LocalTraktDisconnect
import com.nuvio.app.foldable.disconnectTraktAndAwait
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.TabsRoute
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment

/**
 * One server per Robolectric sandbox: repositories are process-wide singletons and cache what they loaded.
 * Sandboxes of other API levels share the JVM, so each level has its own port.
 */
internal val fixtures by lazy { FixtureAddon(port = FIXTURE_PORT + Build.VERSION.SDK_INT - 32) }

/**
 * Starts the app shell on Home (or [route]) the way a cold start does, then taps the nav-bar [tab], if any.
 * The hinge starts in [posture]. Repositories outlive a test, so the default [navBarStyle] is put back afterwards.
 * [traktDisconnect] is the disconnect the Trakt keys card waits for. With [withAddon] false the app starts with no addon
 * at all, as a first run does. [overlay], if any, is drawn over the app in its theme, the way the app's own menus are.
 */
internal fun FoldWindow.showApp(
    route: AppRoute = TabsRoute,
    tab: String? = null,
    navBarStyle: NavBarStyle = NavBarStyle.ADAPTIVE,
    posture: State? = device.posture.state,
    traktDisconnect: suspend () -> Unit = ::disconnectTraktAndAwait,
    withAddon: Boolean = true,
    overlay: (@Composable () -> Unit)? = null,
) {
    initializeAppPlatforms()
    if (withAddon) installFixtureAddon() else clearInstalledAddons()
    ThemeSettingsRepository.setNavBarStyle(navBarStyle)
    try {
        show(posture) {
            CompositionLocalProvider(LocalTraktDisconnect provides traktDisconnect) { App(initialRoute = route, bypassAppGate = true) }
            overlay?.let { AppEnvironment(it) }
        }
        advance(APP_SETTLE_MS)
        tab?.let {
            tap(it)
            advance(TAB_SETTLE_MS)
        }
    } finally {
        ThemeSettingsRepository.setNavBarStyle(NavBarStyle.ADAPTIVE)
    }
}

/**
 * Runs [block] with [FixtureAddon.libraryItems] saved and the Library in [layout]; both are undone afterwards.
 * Saved in reverse with distinct timestamps, so "Recently Added" lists them in fixture order on every window.
 */
internal fun withSavedLibrary(layout: LibraryLayoutMode, block: () -> Unit) {
    val saved = fixtures.libraryItems()
    saved.asReversed().forEach {
        LibraryRepository.save(it)
        Thread.sleep(2) // save() stamps the wall clock in ms
    }
    LibraryDisplaySettingsRepository.setLayoutMode(layout)
    try {
        block()
    } finally {
        LibraryDisplaySettingsRepository.setLayoutMode(LibraryLayoutMode.HORIZONTAL)
        saved.forEach { LibraryRepository.remove(it.id) }
    }
}

/** The platform hooks from MainActivity.onCreate that the app shell needs before its first frame. */
internal fun initializeAppPlatforms() {
    AndroidAppUpdaterPlatform.initialize(RuntimeEnvironment.getApplication())
}

internal fun installFixtureAddon() {
    if (AddonRepository.uiState.value.addons.none { it.manifestUrl == fixtures.manifestUrl }) {
        runBlocking { AddonRepository.addAddon(fixtures.manifestUrl) }
    }
}

/**
 * Removes every installed addon (an earlier test of this JVM may have installed the fixture) and fails if one stays:
 * `removeAddon` is a silent no-op on a secondary profile that uses the primary's addons (r016 review minor 5).
 */
internal fun clearInstalledAddons() {
    AddonRepository.uiState.value.addons.forEach { AddonRepository.removeAddon(it.manifestUrl) }
    val left = AddonRepository.uiState.value.addons.map { it.manifestUrl }
    check(left.isEmpty()) { "addons still installed after removing them all: $left" }
}

private const val FIXTURE_PORT = 47_805
private const val APP_SETTLE_MS = 4_000L
private const val TAB_SETTLE_MS = 2_000L
