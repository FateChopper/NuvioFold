package com.nuvio.app.foldable.screens

import com.nuvio.app.features.themestore.SkinRepository
import com.nuvio.app.features.themestore.Skins
import com.nuvio.app.foldable.FoldProfileStorage
import androidx.startup.AppInitializer
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.ProfileStorage
import com.russhwolf.settings.SettingsInitializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The account state of a fresh install of this build: no saved guest, no cached profiles, and the default server,
 * which has no account backend in open-source builds. [AuthRepository] restarts as the app's first frame would.
 */
internal fun freshInstall() {
    val context = RuntimeEnvironment.getApplication()
    AppInitializer.getInstance(context).initializeComponent(SettingsInitializer::class.java)
    AuthStorage.initialize(context)
    ServerConfigurationStorage.initialize(context)
    ProfileStorage.initialize(context)
    ServerConfigurationRepository.useOfficial()
    AuthStorage.clearAnonymousUserId()
    ProfileRepository.clearInMemory()
    AuthRepository.reinitialize()
}

/** Runs [block] signed in as a guest ("Continue without account"), then goes back to a fresh install. */
internal fun asGuest(block: () -> Unit) {
    freshInstall()
    AuthRepository.signInAnonymously()
    try {
        block()
    } finally {
        freshInstall()
    }
}

/** As after the first launch: a theme is picked, so its page is not over Home. */
internal fun pickTheme() {
    FoldProfileStorage.initialize(RuntimeEnvironment.getApplication())
    SkinRepository.pickFirst(Skins.decode(null))
}

/** Collects every toast the app shows while open, such as "Cannot reach servers". */
internal class ToastRecorder : AutoCloseable {
    private val scope = CoroutineScope(Dispatchers.Default)
    val messages: MutableList<String> = CopyOnWriteArrayList()

    init {
        scope.launch { NuvioToastController.currentToast.filterNotNull().collect { messages += it.message } }
    }

    override fun close() = scope.cancel()
}
