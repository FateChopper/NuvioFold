package com.nuvio.app.features.friends

import com.nuvio.app.core.network.FriendsConfig
import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.party.PartyMedia
import com.nuvio.app.features.profiles.AvatarRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.foldable.FoldProfileStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * The active profile's friends. Each profile is its own person here, known to the server by a random token that is kept
 * on this device and wiped at sign-out.
 */
internal object FriendsRepository {
    private const val BaseKey = "fold_friends_token"
    private val TokenPattern = Regex("^[0-9a-f]{64}$")

    internal var api = FriendsApi()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** One call at a time, so an older answer never replaces a newer one. */
    private val calls = Mutex()
    private val mutableState = MutableStateFlow(FriendsUiState())
    val state: StateFlow<FriendsUiState> = mutableState.asStateFlow()

    /** Whether the friends page is on screen, which updates it more often. */
    internal val pageOpen = MutableStateFlow(false)

    val available: Boolean get() = FriendsConfig.URL.isNotEmpty() && FriendsConfig.KEY.isNotEmpty()

    /** The active profile's key, to carry its friends to another device. */
    val key: String? get() = mutableState.value.profileId?.let(::storedToken)

    fun activate(profileId: Int) {
        DiscordRepository.activate(profileId)
        if (mutableState.value.profileId == profileId) return
        mutableState.value = FriendsUiState(profileId = profileId, joined = storedToken(profileId) != null)
    }

    /** Keeps friends, activity and invites current while the app is on screen. Runs until cancelled. */
    suspend fun follow() {
        if (!available) return
        val joined = state.map { it.profileId.takeIf { _ -> it.joined } }.distinctUntilChanged()
        combine(AppForegroundMonitor.events(), joined, pageOpen) { visibility, profile, open ->
            if (visibility == AppVisibility.Foreground && profile != null) open else null
        }.collectLatest { open ->
            if (open == null) return@collectLatest
            if (!open) delay(StartDelay)
            while (true) {
                refresh()
                delay(if (open) PageInterval else AppInterval)
            }
        }
    }

    suspend fun refresh(): FriendsProblem? = update { token ->
        val (name, avatarUrl, avatarColor) = profileCard()
        val me = mutableState.value.snapshot?.me
        // A renamed profile, or a new picture, reaches friends with the next update.
        if (me != null && (me.name != name || me.avatarUrl != avatarUrl || me.avatarColor != avatarColor)) {
            api.start(token, name, avatarUrl, avatarColor)
        } else {
            api.sync(token)
        }
    }

    /** Makes the friends profile. With a [key] from another device, takes over that one and its friends. */
    @OptIn(ExperimentalUuidApi::class)
    suspend fun join(sharing: Boolean, key: String? = null): FriendsProblem? {
        val profileId = mutableState.value.profileId ?: return FriendsProblem.Invalid
        val moved = key?.trim()?.lowercase()
        if (moved != null && !TokenPattern.matches(moved)) return FriendsProblem.Invalid
        // Two version 4 ids hold 244 bits from the platform's secure random source.
        val token = moved ?: (Uuid.random().toHexString() + Uuid.random().toHexString())
        return calls.withLock {
            attempt(profileId) {
                var snapshot = if (moved != null) api.sync(token) else profileCard().let { api.start(token, it.name, it.avatarUrl, it.avatarColor) }
                if (moved == null && sharing) snapshot = api.setSharing(token, true)
                FoldProfileStorage.save(ProfileScopedKey.of(BaseKey, profileId), token)
                snapshot
            }
        }
    }

    suspend fun request(code: String): FriendsProblem? = update { api.request(it, normalizeFriendCode(code)) }

    suspend fun answer(person: String, accept: Boolean): FriendsProblem? = update { api.answer(it, person, accept) }

    suspend fun remove(person: String): FriendsProblem? = update { api.remove(it, person) }

    suspend fun block(person: String, blocked: Boolean): FriendsProblem? = update { api.block(it, person, blocked) }

    suspend fun setSharing(sharing: Boolean): FriendsProblem? = update { api.setSharing(it, sharing) }

    suspend fun newCode(): FriendsProblem? = update { api.newCode(it) }

    suspend fun answerInvite(invite: String, accept: Boolean): FriendsProblem? = update { api.answerInvite(it, invite, accept) }

    /** What friends see of this profile now, or null when it couldn't be read. */
    suspend fun shared(): List<FriendMedia>? = key?.let { token -> runCatchingFriends { api.shared(token) } }

    suspend fun unshare(media: FriendMedia): Boolean = key?.let { token -> runCatchingFriends { api.unshare(token, media) } } != null

    /** Tells friends what is playing, if this profile shares. Returns whether it was sent. */
    suspend fun report(media: PartyMedia, finished: Boolean): Boolean {
        val current = mutableState.value
        if (current.snapshot?.me?.sharing != true) return false
        val shown = media.toFriendMedia()?.takeUnless { isPrivate(media) } ?: return false
        val token = key ?: return false
        return runCatchingFriends { api.watching(token, shown, finished) } != null
    }

    private fun isPrivate(media: PartyMedia): Boolean = isPrivateTitle(
        media,
        hidden = WatchProgressRepository.uiState.value.hiddenContentIds,
        adultAddonUrls = AddonRepository.uiState.value.addons.filter { it.manifest?.behaviorHints?.adult == true }.map { it.manifestUrl },
    )

    suspend fun invite(person: String, partyCode: String, media: PartyMedia): FriendsProblem? {
        val token = key ?: return FriendsProblem.Unknown
        val shown = media.toFriendMedia() ?: return FriendsProblem.Invalid
        return try {
            val invited = api.invite(token, listOf(person), partyCode, shown)
            if (person !in invited) return FriendsProblem.NotFound
            mutableState.update { it.copy(invited = it.invited + (partyCode to it.invited[partyCode].orEmpty() + invited)) }
            null
        } catch (error: FriendsException) {
            error.problem
        }
    }

    /** Deletes this profile from the server, then from the device. */
    suspend fun leave(): FriendsProblem? {
        val profileId = mutableState.value.profileId ?: return null
        val token = storedToken(profileId) ?: return null
        return calls.withLock {
            try {
                api.delete(token)
                drop(profileId)
                null
            } catch (error: FriendsException) {
                error.problem
            }
        }
    }

    /** A deleted profile leaves the friends service too, so friends don't keep seeing it. */
    fun forgetProfile(profileIndex: Int) {
        DiscordRepository.forgetProfile(profileIndex)
        val token = storedToken(profileIndex) ?: return
        drop(profileIndex)
        if (available) scope.launch { runCatchingFriends { api.delete(token) } }
    }

    /** Sign-out: memory goes here, and the platform wipe removes the stored tokens. */
    fun clearLocalState() {
        DiscordRepository.clearLocalState()
        mutableState.value = FriendsUiState()
    }

    private suspend fun update(call: suspend (token: String) -> FriendsSnapshot): FriendsProblem? {
        val profileId = mutableState.value.profileId ?: return FriendsProblem.Unknown
        return calls.withLock {
            // Read inside the lock: leaving may have dropped it while this waited.
            val token = storedToken(profileId) ?: return@withLock FriendsProblem.Unknown
            attempt(profileId) { call(token) }
        }
    }

    /** Runs [call] and shows its answer, unless another profile became active meanwhile. */
    private suspend fun attempt(profileId: Int, call: suspend () -> FriendsSnapshot): FriendsProblem? = try {
        val snapshot = call()
        change(profileId) { it.copy(joined = true, snapshot = snapshot, problem = null) }
        null
    } catch (error: FriendsException) {
        when (error.problem) {
            // The server no longer knows this profile, because it was deleted from another device.
            FriendsProblem.Unknown -> if (storedToken(profileId) != null) drop(profileId)
            FriendsProblem.Network -> change(profileId) { it.copy(problem = error.problem) }
            else -> Unit
        }
        error.problem
    }

    private fun drop(profileId: Int) {
        FoldProfileStorage.save(ProfileScopedKey.of(BaseKey, profileId), null)
        change(profileId) { FriendsUiState(profileId = profileId) }
    }

    private fun change(profileId: Int, transform: (FriendsUiState) -> FriendsUiState) =
        mutableState.update { if (it.profileId == profileId) transform(it) else it }

    private fun storedToken(profileId: Int): String? =
        FoldProfileStorage.load(ProfileScopedKey.of(BaseKey, profileId))?.takeIf(TokenPattern::matches)

    private suspend fun <T : Any> runCatchingFriends(block: suspend () -> T): T? = try {
        block()
    } catch (_: FriendsException) {
        null
    }

    private data class ProfileCard(val name: String, val avatarUrl: String?, val avatarColor: String?)

    private suspend fun profileCard(): ProfileCard {
        val profile = ProfileRepository.state.value.activeProfile
        return ProfileCard(
            name = profile?.name?.filterNot(Char::isISOControl)?.trim()?.take(40)?.trim()?.ifEmpty { null } ?: "Nuvio",
            // A supporter picture only has signed links that run out within a day, so friends see the initial instead.
            avatarUrl = profile?.takeUnless { AvatarRepository.avatars.value.any { avatar -> avatar.id == it.avatarId && avatar.memberOnly } }
                ?.let { AvatarRepository.shareableImageUrl(it) }
                ?.takeIf { it.startsWith("https://") && it.length <= 512 && it.none { char -> char == '?' || char == '#' } },
            avatarColor = profile?.avatarColorHex?.takeIf { ColorPattern.matches(it) },
        )
    }

    private val ColorPattern = Regex("^#[0-9A-Fa-f]{6}$")
    private val PageInterval = 20.seconds
    private val AppInterval = 60.seconds

    /** Leaves the first seconds of the app to the page that is opening. */
    private val StartDelay = 5.seconds
}
