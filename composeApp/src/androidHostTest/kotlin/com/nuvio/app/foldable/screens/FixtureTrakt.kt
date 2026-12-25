package com.nuvio.app.foldable.screens

import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktAuthStorage
import com.nuvio.app.foldable.PayloadCipher
import com.nuvio.app.foldable.TraktUserKeyStorage
import com.nuvio.app.foldable.TraktUserKeys
import kotlinx.coroutines.CompletableDeferred
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Fake Trakt app keys for the screenshots. Nothing in the matrix ever holds a real key. */
internal const val FAKE_TRAKT_CLIENT_ID = "fake-client-id"
internal const val FAKE_TRAKT_CLIENT_SECRET = "fake-client-secret"

/** Stands in for the Keystore cipher, which Robolectric lacks; [failing] is a Keystore that cannot encrypt. */
internal class FixtureCipher(private val failing: Boolean = false) : PayloadCipher {
    override fun encrypt(plain: String) = if (failing) throw IllegalStateException("keystore unavailable") else plain.reversed()
    override fun decrypt(stored: String) = stored.reversed()
}

/**
 * Runs [block] with the Trakt key storage on [cipher] and no keys saved, then clears the keys and any Trakt token,
 * since the repositories outlive one test.
 */
internal fun withTraktKeyStorage(cipher: PayloadCipher, block: () -> Unit) {
    val context = RuntimeEnvironment.getApplication()
    TraktAuthStorage.initialize(context)
    TraktUserKeyStorage.initialize(context, cipher)
    TraktUserKeys.clear()
    TraktAuthRepository.onUserKeysChanged()
    try {
        block()
    } finally {
        TraktUserKeys.clear()
        TraktAuthStorage.removeProfile(ProfileRepository.activeProfileId)
        TraktAuthRepository.onProfileChanged(ProfileRepository.activeProfileId)
    }
}

/** A stored (fake) token for the active profile, so the Trakt card reports connected. */
internal fun connectTraktWithFakeToken() {
    val profileId = ProfileRepository.activeProfileId
    TraktAuthStorage.savePayload(profileId, """{"accessToken":"fake-access","refreshToken":"fake-refresh"}""")
    TraktAuthRepository.onProfileChanged(profileId)
}

/**
 * Stands in for the Trakt disconnect (provide [disconnectAndAwait] as `LocalTraktDisconnect`) and holds it until
 * [release], so a screenshot can show the card waiting for it. No request is sent.
 */
internal class HeldTraktDisconnect : AutoCloseable {
    private val started = CountDownLatch(1)
    private val released = CompletableDeferred<Unit>()

    suspend fun disconnectAndAwait() {
        started.countDown()
        released.await()
    }

    /** Waits until the card has started the disconnect. */
    fun awaitStarted(): Boolean = started.await(HOLD_LIMIT_S, TimeUnit.SECONDS)

    fun release() {
        released.complete(Unit)
    }

    override fun close() = release()

    private companion object {
        const val HOLD_LIMIT_S = 10L
    }
}
