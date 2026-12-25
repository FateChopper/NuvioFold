package com.nuvio.app.foldable

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.TraktAuthStorage
import com.nuvio.app.features.trakt.TraktConfig
import com.nuvio.app.features.trakt.TraktConnectionMode
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
    fun `removing keys while connected waits for the disconnect, and still clears them after the card is gone`() {
        TraktUserKeys.save("fake-client-id", FakeSecret)
        connectTrakt()
        val cardShown = showCardUntilRemoved()

        compose.onNodeWithText("Remove keys").performClick()
        compose.onNodeWithText("Disconnect").performClick()

        assertHeldWithBusyCue("Remove keys")
        assertNotNull(TraktUserKeys.keys.value, "The keys changed before the disconnect finished")
        assertEquals("fake-client-id", disconnect.clientIdSeen)

        cardShown.value = false
        compose.waitForIdle()
        disconnect.release.complete(Unit)

        compose.waitUntil(5_000) { TraktUserKeys.keys.value == null }
    }

    /** The Save form shows only without user keys, so the disconnect must still see the build's id, not the typed one. */
    @Test
    fun `saving keys while connected waits for the disconnect, and still saves them after the card is gone`() {
        connectTrakt()
        val cardShown = showCardUntilRemoved()

        field("Client ID").performTextInput("new-client-id")
        field("Client Secret").performTextInput(FakeSecret)
        compose.onNodeWithText("Save keys").performClick()
        compose.onNodeWithText("Disconnect").performClick()

        assertHeldWithBusyCue("Save keys")
        assertNull(TraktUserKeys.keys.value, "The keys changed before the disconnect finished")
        assertEquals(TraktConfig.CLIENT_ID, disconnect.clientIdSeen)

        cardShown.value = false
        compose.waitForIdle()
        disconnect.release.complete(Unit)

        compose.waitUntil(5_000) { TraktUserKeys.keys.value != null }
        assertEquals(TraktAppKeys("new-client-id", FakeSecret), TraktUserKeys.keys.value)
    }

    @Test
    fun `the busy cue takes the saved line's place, so the card keeps its height`() {
        TraktUserKeys.save("fake-client-id", FakeSecret)
        connectTrakt()
        compose.setContent { NuvioTheme { TraktKeysCard(Modifier.testTag(CardTag), disconnect::run) } }
        val savedHeight = cardHeight()

        withHeldRemove {
            val busyHeight = cardHeight()
            assertTrue(abs(busyHeight - savedHeight) <= 1, "The card is $busyHeight px busy, $savedHeight px saved")
            compose.onNodeWithText("Keys saved on this device").assertDoesNotExist()
        }
    }

    /** M3's disabled outline is 10 % of `outlineVariant`; while busy, Remove keeps at least a disabled label's 38 %. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w400dp-h800dp-mdpi")
    fun `the disabled Remove button keeps a visible outline while busy`() {
        TraktUserKeys.save("fake-client-id", FakeSecret)
        connectTrakt()
        var outline = Color.Unspecified
        compose.setContent {
            NuvioTheme {
                outline = MaterialTheme.colorScheme.outlineVariant
                TraktKeysCard(Modifier, disconnect::run)
            }
        }

        withHeldRemove {
            val button = compose.onNodeWithText("Remove keys").captureToImage().toPixelMap()
            val middle = button.height / 2
            val card = button[8, middle]
            val edge = (0..2).maxOf { x -> contrast(button[x, middle], card) }
            val strength = edge / contrast(outline, card)
            assertTrue(strength >= 0.38f - 0.03f, "The disabled outline shows at ${(strength * 100).toInt()} % of the enabled one")
        }
    }

    private fun contrast(a: Color, b: Color) = maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue))

    /** Runs [check] while Remove keys → Disconnect is held by [disconnect], then lets the removal finish. */
    private fun withHeldRemove(check: () -> Unit) {
        compose.onNodeWithText("Remove keys").performClick()
        compose.onNodeWithText("Disconnect").performClick()
        try {
            assertHeldWithBusyCue("Remove keys")
            check()
        } finally {
            disconnect.release.complete(Unit)
            compose.waitUntil(5_000) { TraktUserKeys.keys.value == null }
        }
    }

    private fun cardHeight() = compose.onNodeWithTag(CardTag).fetchSemanticsNode().size.height

    /** Stands in for the Trakt disconnect: records the client id it sees, then waits for [release]. */
    private class HeldDisconnect {
        val release = CompletableDeferred<Unit>()
        var clientIdSeen: String? = null

        suspend fun run() {
            clientIdSeen = TraktCredentials.clientId
            release.await()
        }
    }

    private val disconnect = HeldDisconnect()

    /** Shows the card with [disconnect] until the returned state is set to false. */
    private fun showCardUntilRemoved(): MutableState<Boolean> {
        val shown = mutableStateOf(true)
        compose.setContent { NuvioTheme { if (shown.value) TraktKeysCard(Modifier, disconnect::run) } }
        return shown
    }

    private fun assertHeldWithBusyCue(button: String) {
        compose.waitUntil(5_000) { disconnect.clientIdSeen != null }
        compose.onNodeWithText("Disconnecting Trakt…").assertIsDisplayed()
        compose.onNodeWithText(button).assertIsNotEnabled()
    }

    /** A stored token for [ProfileId], so the Trakt state reports connected. The token values are fakes. */
    private fun connectTrakt() {
        TraktAuthStorage.initialize(context)
        TraktAuthStorage.savePayload(ProfileId, """{"accessToken":"fake-access","refreshToken":"fake-refresh"}""")
        TraktAuthRepository.onProfileChanged(ProfileId)
        assertEquals(TraktConnectionMode.CONNECTED, TraktAuthRepository.uiState.value.mode)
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
        const val CardTag = "trakt-keys-card"
    }
}
