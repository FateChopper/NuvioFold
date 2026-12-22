package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsNotEnabled
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktAuthStorage
import com.nuvio.app.features.trakt.TraktConnectionMode
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TraktKeysCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() = useCipher(ReversingCipher)

    @After
    fun tearDown() {
        realHttpClient?.let(::useHttpClient)
        TraktAuthStorage.removeProfile(ProfileId)
        TraktAuthRepository.onProfileChanged(ProfileId)
        useCipher(ReversingCipher)
    }

    @Test
    fun `saving both keys configures Trakt, and removing them unconfigures it`() {
        showCard()

        enterKeys()
        compose.onNodeWithText("Save keys").performClick()

        assertTrue(TraktAuthRepository.uiState.value.credentialsConfigured)
        compose.onNodeWithText("Keys saved on this device").assertExists()

        compose.onNodeWithText("Remove keys").performClick()

        assertFalse(TraktAuthRepository.uiState.value.credentialsConfigured)
        compose.onNodeWithText("Save keys").assertExists()
    }

    @Test
    fun `a storage that cannot save shows the error and leaves Trakt unconfigured`() {
        useCipher(FailingCipher)
        showCard()

        enterKeys()
        compose.onNodeWithText("Save keys").performClick()

        compose.onNodeWithText("Couldn't save the keys on this device").assertExists()
        assertFalse(TraktAuthRepository.uiState.value.credentialsConfigured)
    }

    @Test
    fun `the secret field shows a mask, not the secret`() {
        showCard()

        field("Client Secret").performTextInput(FakeSecret)

        val shown = field("Client Secret").fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        assertFalse(FakeSecret in shown, "The field shows \"$shown\"")
        assertTrue(shown.isNotEmpty() && shown.all { it == shown.first() }, "The field shows \"$shown\"")
    }

    @Test
    fun `removing keys while connected waits for the revoke, which still carries the old client id`() {
        TraktUserKeys.save("fake-client-id", FakeSecret)
        connectTrakt()
        val revokeBody = CountDownLatch(1)
        val releaseRevoke = CountDownLatch(1)
        var revokeRequest: String? = null
        stubRevoke { body ->
            revokeRequest = body
            revokeBody.countDown()
            releaseRevoke.await(10, TimeUnit.SECONDS)
        }
        showCard()

        compose.onNodeWithText("Remove keys").performClick()
        compose.onNodeWithText("Disconnect").performClick()

        assertTrue(revokeBody.await(10, TimeUnit.SECONDS), "No revoke was sent")
        compose.waitForIdle()
        assertNotNull(TraktUserKeys.keys.value, "The keys changed before the revoke finished")
        assertEquals(TraktConnectionMode.CONNECTED, TraktAuthRepository.uiState.value.mode)
        compose.onNodeWithText("Remove keys").assertIsNotEnabled()

        releaseRevoke.countDown()
        compose.waitUntil(10_000) { TraktUserKeys.keys.value == null }

        assertEquals(TraktConnectionMode.DISCONNECTED, TraktAuthRepository.uiState.value.mode)
        assertTrue("\"client_id\":\"fake-client-id\"" in revokeRequest.orEmpty(), "The revoke did not use the old client id")
        compose.onNodeWithText("Save keys").assertExists()
    }

    /** A stored token for [ProfileId], so the Trakt state reports connected. The token values are fakes. */
    private fun connectTrakt() {
        TraktAuthStorage.initialize(context)
        TraktAuthStorage.savePayload(ProfileId, """{"accessToken":"fake-access","refreshToken":"fake-refresh"}""")
        TraktAuthRepository.onProfileChanged(ProfileId)
        assertEquals(TraktConnectionMode.CONNECTED, TraktAuthRepository.uiState.value.mode)
    }

    private var realHttpClient: OkHttpClient? = null

    /** Answers the Trakt revoke locally, after [onRevoke] returns, so no request leaves the test. */
    private fun stubRevoke(onRevoke: (body: String) -> Unit) {
        val real = AddonHttpClientProvider.get().also { realHttpClient = it }
        useHttpClient(
            real.newBuilder().addInterceptor { chain ->
                val request = chain.request()
                check(request.url.encodedPath == "/oauth/revoke") { "Unexpected request to ${request.url.encodedPath}" }
                onRevoke(Buffer().also { request.body?.writeTo(it) }.readUtf8())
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

    private fun useHttpClient(client: OkHttpClient) {
        AddonHttpClientProvider::class.java.getDeclaredField("client").apply { isAccessible = true }
            .set(AddonHttpClientProvider, client)
    }

    private fun useCipher(cipher: PayloadCipher) {
        TraktUserKeyStorage.initialize(context, cipher)
        TraktUserKeys.clear()
        TraktAuthRepository.onUserKeysChanged()
    }

    private fun showCard() = compose.setContent { NuvioTheme { TraktKeysCard(Modifier) } }

    private fun enterKeys() {
        field("Client ID").performTextInput("fake-client-id")
        field("Client Secret").performTextInput(FakeSecret)
    }

    private fun field(label: String): SemanticsNodeInteraction =
        compose.onNode(hasSetTextAction() and hasText(label))

    private object ReversingCipher : PayloadCipher {
        override fun encrypt(plain: String) = plain.reversed()
        override fun decrypt(stored: String) = stored.reversed()
    }

    private object FailingCipher : PayloadCipher {
        override fun encrypt(plain: String): String = throw IllegalStateException("keystore unavailable")
        override fun decrypt(stored: String): String = throw IllegalStateException("keystore unavailable")
    }

    private companion object {
        const val FakeSecret = "fake-client-secret"
        const val ProfileId = 1
    }
}
