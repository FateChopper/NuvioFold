package com.nuvio.app.foldable.screens

import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktAuthStorage
import com.nuvio.app.foldable.PayloadCipher
import com.nuvio.app.foldable.TraktUserKeyStorage
import com.nuvio.app.foldable.TraktUserKeys
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
 * Answers Trakt's token revoke locally and holds it until [release], so a screenshot can show the card waiting for
 * it. Every other request goes through. As in TraktKeysCardTest, the client is swapped by reflection: the provider
 * has no test hook (code review r012 R1-1).
 */
internal class HeldTraktRevoke : AutoCloseable {
    private val sent = CountDownLatch(1)
    private val released = CountDownLatch(1)
    private val real = AddonHttpClientProvider.get()

    init {
        useHttpClient(
            real.newBuilder().addInterceptor { chain ->
                val request = chain.request()
                if (request.url.encodedPath != REVOKE_PATH) return@addInterceptor chain.proceed(request)
                sent.countDown()
                released.await(HOLD_LIMIT_S, TimeUnit.SECONDS)
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }.build(),
        )
    }

    /** Waits until the app has sent the revoke. */
    fun awaitSent(): Boolean = sent.await(HOLD_LIMIT_S, TimeUnit.SECONDS)

    fun release() = released.countDown()

    override fun close() {
        release()
        useHttpClient(real)
    }

    private fun useHttpClient(client: OkHttpClient) {
        AddonHttpClientProvider::class.java.getDeclaredField("client").apply { isAccessible = true }
            .set(AddonHttpClientProvider, client)
    }

    private companion object {
        const val REVOKE_PATH = "/oauth/revoke"
        const val HOLD_LIMIT_S = 10L
    }
}
