package com.nuvio.app.features.profiles

import android.app.Application
import android.content.Context
import androidx.startup.AppInitializer
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.network.ServerCapabilities
import com.nuvio.app.core.network.ServerConfiguration
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.russhwolf.settings.SettingsInitializer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ProfileCreationTest {
    @Test
    fun failedProfileReadDoesNotOverwriteThePrimaryProfile() = withTestAccount { account ->
        ProfileRepository.pullProfiles()
        assertTrue(ProfileRepository.state.value.profiles.isEmpty())

        val created = ProfileRepository.createProfile(name = "New viewer", avatarColorHex = "#43A047", avatarId = "new-avatar")

        assertEquals(ProfileCreationResult.Failed, created)
        assertEquals(listOf(PrimaryProfile), account.profiles)
        assertEquals(0, account.pushCount)
    }

    @Test
    fun successfulRefreshAfterAFailedReadCreatesASeparateProfile() = withTestAccount { account ->
        ProfileRepository.pullProfiles()
        assertTrue(ProfileRepository.state.value.profiles.isEmpty())
        account.rejectProfileReads = false

        val created = ProfileRepository.createProfile(name = "New viewer", avatarColorHex = "#43A047", avatarId = "new-avatar")

        assertEquals(ProfileCreationResult.Created, created)
        assertEquals(listOf(PrimaryProfile, NewProfile), account.profiles)
        assertEquals(1, account.pushCount)
    }

    @Test
    fun emptyAccountCanCreateItsFirstProfile() = withTestAccount(emptyList()) { account ->
        account.rejectProfileReads = false

        val created = ProfileRepository.createProfile(name = "New viewer", avatarColorHex = "#43A047", avatarId = "new-avatar")

        assertEquals(ProfileCreationResult.Created, created)
        assertEquals(listOf(NewProfile.copy(profileIndex = 1)), account.profiles)
        assertEquals(1, account.pushCount)
    }

    @Test
    fun creationReportsTheLimitWhenAnotherDeviceFillsTheLastSlot() {
        val profiles = (1..MAX_PROFILES).map { index ->
            PrimaryProfile.copy(profileIndex = index, name = "Viewer $index")
        }
        withTestAccount(profiles.dropLast(1)) { account ->
            account.rejectProfileReads = false
            ProfileRepository.pullProfiles()
            assertEquals(MAX_PROFILES - 1, ProfileRepository.state.value.profiles.size)
            account.addProfile(profiles.last())

            val created = ProfileRepository.createProfile(name = "New viewer", avatarColorHex = "#43A047")

            assertEquals(ProfileCreationResult.LimitReached, created)
            assertEquals(profiles, account.profiles)
            assertEquals(0, account.pushCount)
        }
    }

    @Test
    fun creationReportsWhenSignInIsRequired() = withTestAccount { account ->
        AuthRepository.prepareForServerSwitch().getOrThrow()

        val result = ProfileRepository.createProfile(name = "New viewer", avatarColorHex = "#43A047")

        assertEquals(ProfileCreationResult.SignInRequired, result)
        assertEquals(listOf(PrimaryProfile), account.profiles)
        assertEquals(0, account.pushCount)
    }

    @Test
    fun failedWriteLeavesTheExistingProfileUntouched() = withTestAccount { account ->
        account.rejectProfileReads = false
        account.rejectProfileWrites = true

        val result = ProfileRepository.createProfile(name = "New viewer", avatarColorHex = "#43A047")

        assertEquals(ProfileCreationResult.Failed, result)
        assertEquals(listOf(PrimaryProfile), account.profiles)
    }

    @Test
    fun aProfileDeletedOnAnotherDeviceLosesItsMomentsOnTheNextPull() {
        val second = PrimaryProfile.copy(profileIndex = 2, name = "Second viewer")
        withTestAccount(listOf(PrimaryProfile, second)) { account ->
            val context = RuntimeEnvironment.getApplication()
            PlayerSettingsStorage.initialize(context)
            val settings = context.getSharedPreferences("nuvio_player_settings", Context.MODE_PRIVATE)
            settings.edit().putString("fold_moments_1", Moments).putString("fold_moments_2", Moments).commit()
            account.rejectProfileReads = false
            ProfileRepository.pullProfiles()
            assertEquals(Moments, settings.getString("fold_moments_2", null), "a listed profile keeps its moments")

            account.removeProfile(2)
            ProfileRepository.pullProfiles()

            assertEquals(null, settings.getString("fold_moments_2", null), "the deleted profile's moments are pruned")
            assertEquals(Moments, settings.getString("fold_moments_1", null))
        }
    }

    @Test
    fun anEmptyOrFailedPullKeepsEveryProfilesMoments() {
        val second = PrimaryProfile.copy(profileIndex = 2, name = "Second viewer")
        withTestAccount(listOf(PrimaryProfile, second)) { account ->
            val context = RuntimeEnvironment.getApplication()
            PlayerSettingsStorage.initialize(context)
            val settings = context.getSharedPreferences("nuvio_player_settings", Context.MODE_PRIVATE)
            val slots = 1..MAX_PROFILES
            settings.edit().apply { slots.forEach { putString("fold_moments_$it", Moments) } }.commit()

            ProfileRepository.pullProfiles()
            slots.forEach { assertEquals(Moments, settings.getString("fold_moments_$it", null), "a failed pull keeps slot $it") }

            account.rejectProfileReads = false
            account.removeProfile(2)
            account.removeProfile(1)
            assertTrue(account.profiles.isEmpty())
            ProfileRepository.pullProfiles()

            slots.forEach { assertEquals(Moments, settings.getString("fold_moments_$it", null), "an empty pull keeps slot $it") }
            settings.edit().apply { slots.forEach { remove("fold_moments_$it") } }.commit()
        }
    }

    /** N6: fingerprint unlock lasts only while the server lists the profile with a PIN; an empty pull keeps it. */
    @Test
    fun aPullTurnsFingerprintUnlockOffForProfilesWithoutAPinOrGone() {
        val locked = PrimaryProfile.copy(profileIndex = 2, name = "Locked viewer", pinEnabled = true)
        withTestAccount(listOf(PrimaryProfile, locked)) { account ->
            val context = RuntimeEnvironment.getApplication()
            ProfilePinCacheStorage.initialize(context)
            (1..MAX_PROFILES).forEach { ProfilePinCacheStorage.saveBiometricUnlock(it, true) }
            account.rejectProfileReads = false
            val pruned = withRecordedUnlockKeys { keys ->
                ProfileRepository.pullProfiles()
                keys.deleted.toSet()
            }
            assertEquals((listOf(1) + (3..MAX_PROFILES)).toSet(), pruned, "R6: the prune deletes exactly those slots' keys")
            assertTrue(ProfilePinCacheStorage.loadBiometricUnlock(2), "the PIN profile keeps fingerprint unlock")
            (listOf(1) + (3..MAX_PROFILES)).forEach {
                assertTrue(!ProfilePinCacheStorage.loadBiometricUnlock(it), "slot $it has no PIN, so no fingerprint unlock")
            }

            account.removeProfile(1)
            account.removeProfile(2)
            ProfileRepository.pullProfiles()
            assertTrue(ProfilePinCacheStorage.loadBiometricUnlock(2), "an empty pull changes nothing")

            account.addProfile(PrimaryProfile)
            ProfileRepository.pullProfiles()
            assertTrue(!ProfilePinCacheStorage.loadBiometricUnlock(2), "a profile gone from the server loses it")
        }
    }

    /** R6: both PIN clears and the server delete (through the pull prune) remove the key-store key. */
    @Test
    fun clearingAPinOrDeletingAProfileDeletesItsUnlockKey() {
        val locked = PrimaryProfile.copy(profileIndex = 2, name = "Locked viewer", pinEnabled = true)
        val third = PrimaryProfile.copy(profileIndex = 3, name = "Third viewer", pinEnabled = true)
        withTestAccount(listOf(PrimaryProfile, locked, third)) { account ->
            ProfilePinCacheStorage.initialize(RuntimeEnvironment.getApplication())
            withRecordedUnlockKeys { keys ->
                ProfilePinCacheStorage.saveBiometricUnlock(2, true)
                ProfilePinCacheStorage.saveBiometricUnlock(3, true)

                assertTrue(ProfileRepository.clearPin(2, "1234").unlocked)
                assertTrue(2 in keys.deleted, "clear-PIN deletes slot 2's key")
                assertTrue(3 !in keys.deleted)

                keys.deleted.clear()
                ProfileRepository.clearPinWithPassword(3, "test-password")
                assertTrue(3 in keys.deleted, "clear-PIN-with-password deletes slot 3's key")

                ProfilePinCacheStorage.saveBiometricUnlock(3, true)
                keys.deleted.clear()
                account.rejectProfileReads = false
                ProfileRepository.deleteProfile(3)
                assertTrue(account.profiles.none { it.profileIndex == 3 })
                assertTrue(3 in keys.deleted, "the server delete's pull prune deletes slot 3's key")
                assertTrue(!ProfilePinCacheStorage.loadBiometricUnlock(3))
            }
        }
    }

    private fun withTestAccount(
        initialProfiles: List<NuvioProfile> = listOf(PrimaryProfile),
        test: suspend (TestAccount) -> Unit,
    ): Unit = runBlocking {
        assumeTrue(AppFeaturePolicy.customServerConnectionsEnabled)
        val context = RuntimeEnvironment.getApplication()
        AppInitializer.getInstance(context).initializeComponent(SettingsInitializer::class.java)
        AuthStorage.initialize(context)
        ProfileStorage.initialize(context)
        ServerConfigurationStorage.initialize(context)
        ProfileStorage.savePayload("")
        ProfileRepository.clearInMemory()

        val account = TestAccount(initialProfiles)
        MockWebServer().use { server ->
            server.dispatcher = account
            server.start()
            val configuration = ServerConfiguration(
                backendUrl = server.url("/").toString().trimEnd('/'),
                publishableKey = "test-publishable-key",
                capabilities = ServerCapabilities(emailPasswordAuth = true, tvLogin = false),
                isCustom = true,
            )
            assertTrue(ServerConfigurationRepository.saveCustom(configuration))
            SupabaseProvider.reset()
            try {
                AuthRepository.reinitialize()
                AuthRepository.signInWithEmail("profiles@example.test", "test-password").getOrThrow()
                val auth = withTimeout(5_000) { AuthRepository.state.first { it is AuthState.Authenticated } }
                assertEquals(TestUserId, (auth as AuthState.Authenticated).userId)
                ProfileRepository.ensureLoaded(auth.userId)
                test(account)
            } finally {
                AuthRepository.prepareForServerSwitch().getOrThrow()
                SupabaseProvider.reset()
                ServerConfigurationRepository.useOfficial()
                ProfileRepository.clearInMemory()
            }
        }
    }

    private class TestAccount(initialProfiles: List<NuvioProfile>) : Dispatcher() {
        @Volatile var profiles = initialProfiles
            private set
        @Volatile var pushCount = 0
            private set
        @Volatile var rejectProfileReads = true
        @Volatile var rejectProfileWrites = false

        fun addProfile(profile: NuvioProfile) {
            profiles = profiles + profile
        }

        fun removeProfile(profileIndex: Int) {
            profiles = profiles.filterNot { it.profileIndex == profileIndex }
        }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.requestUrl?.encodedPath
            if (path == "/auth/v1/token") {
                return json(
                    """{"access_token":"test-access","refresh_token":"test-refresh","expires_in":3600,"token_type":"bearer","user":$UserJson}""",
                )
            }
            if (request.getHeader("Authorization") != "Bearer test-access") {
                return json("""{"message":"Test session required"}""").setResponseCode(401)
            }
            return when (path) {
                "/auth/v1/user" -> json(UserJson)
                "/rest/v1/rpc/sync_pull_profiles" -> if (rejectProfileReads) {
                    json("""{"code":"XX000","message":"Profile read failed"}""").setResponseCode(500)
                } else {
                    json(Json.encodeToString(profiles))
                }
                "/rest/v1/rpc/clear_profile_pin", "/rest/v1/rpc/clear_profile_pin_with_account_password" -> json("null")
                "/rest/v1/rpc/sync_delete_profile_data" -> {
                    val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    val index = checkNotNull(body["p_profile_id"]).toString().toInt()
                    removeProfile(index)
                    json("null")
                }
                "/rest/v1/rpc/sync_push_profiles" -> if (rejectProfileWrites) {
                    json("""{"code":"XX000","message":"Profile write failed"}""").setResponseCode(500)
                } else {
                    val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    val incoming = checkNotNull(body["p_profiles"]).jsonArray.map {
                        Json.decodeFromJsonElement(NuvioProfile.serializer(), it).copy(userId = TestUserId)
                    }
                    profiles = (profiles + incoming).associateBy { it.profileIndex }.values.sortedBy { it.profileIndex }
                    pushCount++
                    json("null")
                }
                else -> json("""{"message":"Unexpected test request"}""").setResponseCode(404)
            }
        }

        private fun json(body: String) = MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody(body)
    }

    private companion object {
        const val Moments = """{"tt1":[1000]}"""
        const val TestUserId = "00000000-0000-4000-8000-000000000015"
        const val UserJson = """{"id":"$TestUserId","aud":"authenticated","email":"profiles@example.test","created_at":"2026-01-01T00:00:00Z"}"""
        val PrimaryProfile = NuvioProfile(
            userId = TestUserId,
            profileIndex = 1,
            name = "Primary viewer",
            avatarId = "primary-avatar",
        )
        val NewProfile = NuvioProfile(
            userId = TestUserId,
            profileIndex = 2,
            name = "New viewer",
            avatarColorHex = "#43A047",
            avatarId = "new-avatar",
        )
    }
}
