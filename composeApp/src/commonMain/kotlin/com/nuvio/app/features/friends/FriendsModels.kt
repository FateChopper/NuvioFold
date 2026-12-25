package com.nuvio.app.features.friends

import com.nuvio.app.core.network.FriendsConfig
import com.nuvio.app.features.party.PartyMedia
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.pow

/** A title as friends see it. [ago] is in seconds, measured by the server. */
@Serializable
internal data class FriendMedia(
    val type: String,
    val id: String,
    val title: String,
    val poster: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val finished: Boolean = false,
    val ago: Long = 0,
) {
    val key: String get() = "$type:$id"

    /** A playing title is reported again every few minutes, so an older report means it stopped. */
    val isPlaying: Boolean get() = !finished && ago < PlayingWithinSeconds
}

@Serializable
internal data class Friend(
    val id: String,
    val name: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("avatar_color") val avatarColor: String? = null,
    val sharing: Boolean = false,
    /** Watch parties the two joined together. */
    val parties: Int = 0,
    @SerialName("seen_ago") val seenAgo: Long? = null,
    val activity: List<FriendMedia> = emptyList(),
) {
    val isOnline: Boolean get() = seenAgo != null && seenAgo < OnlineWithinSeconds
}

@Serializable
internal data class FriendsMe(
    val id: String,
    val name: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("avatar_color") val avatarColor: String? = null,
    val code: String,
    val sharing: Boolean = false,
)

@Serializable
internal data class FriendInvite(
    val id: String,
    val from: Friend,
    @SerialName("party_code") val partyCode: String,
    val type: String,
    @SerialName("media_id") val mediaId: String,
    val title: String,
    val poster: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
)

@Serializable
internal data class FriendsSnapshot(
    val me: FriendsMe,
    val friends: List<Friend> = emptyList(),
    val received: List<Friend> = emptyList(),
    val sent: List<Friend> = emptyList(),
    val blocked: List<Friend> = emptyList(),
    val invites: List<FriendInvite> = emptyList(),
)

internal data class FriendsUiState(
    val profileId: Int? = null,
    /** This profile has made a friends profile on this device. */
    val joined: Boolean = false,
    val snapshot: FriendsSnapshot? = null,
    /** Why the last update failed. What was loaded before stays on screen. */
    val problem: FriendsProblem? = null,
    /** Who was invited from this device, by party code. */
    val invited: Map<String, Set<String>> = emptyMap(),
)

internal enum class FriendsProblem { Network, NotFound, OwnCode, AlreadyFriends, Full, RateLimited, Unknown, Invalid }

internal fun friendsProblemOf(error: String): FriendsProblem = when (error) {
    "not_found" -> FriendsProblem.NotFound
    "own_code" -> FriendsProblem.OwnCode
    "already_friends" -> FriendsProblem.AlreadyFriends
    "full" -> FriendsProblem.Full
    "rate_limited" -> FriendsProblem.RateLimited
    "unknown" -> FriendsProblem.Unknown
    else -> FriendsProblem.Invalid
}

// Friend codes --------------------------------------------------------------------------------------------------------

internal const val FriendCodeLength = 8
private const val FriendCodeAlphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

internal fun normalizeFriendCode(input: String): String = input.uppercase().filter { it in FriendCodeAlphabet }.take(FriendCodeLength)

internal fun formatFriendCode(code: String): String = code.chunked(FriendCodeLength / 2).joinToString("-")

/** The page behind this link opens the app. The code follows a #, so the web server never receives it. */
internal fun friendLink(code: String): String = "${FriendsConfig.LINK}#$code"

// What may leave the device -------------------------------------------------------------------------------------------

private val PublicId = Regex("^(tt[0-9]{5,12}|(tmdb|tvdb|kitsu|mal|anilist):[0-9]{1,12})$")
private val PosterHosts = setOf(
    "image.tmdb.org", "images.metahub.space", "live.metahub.space", "m.media-amazon.com", "artworks.thetvdb.com",
    "media.kitsu.app", "media.kitsu.io", "s4.anilist.co", "cdn.myanimelist.net",
)

/**
 * A poster link only when a public catalogue serves it. Custom poster services put the person's own key in the link, and
 * a link of a friend's choosing would tell its server who looks at it, so this is checked both when sending and showing.
 */
internal fun publicPoster(url: String?): String? = url?.takeIf {
    it.length <= 512 && it.startsWith("https://") && it.none { char -> char == '?' || char == '#' || char == '@' || char == '\\' || char.isWhitespace() } &&
        it.removePrefix("https://").substringBefore('/') in PosterHosts
}

/** This title as friends may see it. Null for playlists, home servers, files and anything else without a public id. */
internal fun PartyMedia.toFriendMedia(): FriendMedia? {
    val type = when (metaType.lowercase()) {
        "movie", "film" -> "movie"
        "series", "show", "tvshow", "anime" -> "series"
        else -> return null
    }
    if (!PublicId.matches(metaId) || title.isBlank()) return null
    return FriendMedia(type, metaId, title.trim().take(200), publicPoster(poster), season, episode)
}

/** Titles this person hid, and whatever plays from an add-on that calls itself adult, are never shared. */
internal fun isPrivateTitle(media: PartyMedia, hidden: Set<String>, adultAddonUrls: List<String>): Boolean =
    // The player names an add-on "addon:<manifest id>:<manifest url>".
    media.metaId in hidden || adultAddonUrls.any { media.source?.addonId?.endsWith(":$it") == true }

/** The poster to show: the one sent along, or the public one for an IMDb id. */
internal fun posterOf(id: String, poster: String?): String? =
    publicPoster(poster) ?: id.takeIf { it.startsWith("tt") && PublicId.matches(it) }?.let { "https://images.metahub.space/poster/medium/$it/img" }

// Recommendations -----------------------------------------------------------------------------------------------------

internal data class FriendPick(val media: FriendMedia, val friends: List<Friend>)

/**
 * What to watch next, from what friends watch. A title counts for more when several friends watch it, when they did
 * recently, and when a friend's taste overlaps with [seen], the ids this person has started or watched. Those are left out.
 */
internal fun pickFromFriends(friends: List<Friend>, seen: Set<String>, limit: Int = 20): List<FriendPick> {
    class Tally(val media: FriendMedia, val friends: MutableList<Friend> = mutableListOf(), var score: Double = 0.0)

    val tallies = LinkedHashMap<String, Tally>()
    friends.forEach { friend ->
        val shared = friend.activity.count { it.id in seen }
        val taste = 1 + 0.25 * shared.coerceAtMost(6)
        friend.activity.filter { it.id !in seen }.forEach { media ->
            val tally = tallies.getOrPut(media.key) { Tally(media) }
            tally.friends += friend
            tally.score += taste * 0.5.pow(media.ago.coerceAtLeast(0) / HalfLifeSeconds)
        }
    }
    return tallies.values.sortedWith(compareByDescending<Tally> { it.score }.thenBy { it.media.ago })
        .take(limit)
        .map { FriendPick(it.media, it.friends) }
}

/** Why a friend is suggested for a party, strongest reason first. */
internal enum class PartyReason { WatchingThis, WatchedTogether, Online, None }

internal data class PartySuggestion(val friend: Friend, val reason: PartyReason)

/** Friends in the order they are worth inviting to a party that watches [mediaId]. */
internal fun suggestForParty(friends: List<Friend>, mediaId: String): List<PartySuggestion> = friends
    .map { friend ->
        val following = friend.activity.any { it.id == mediaId && !(it.type == "movie" && it.finished) }
        val score = (if (friend.isOnline) 4 else 0) + (if (following) 3 else 0) + friend.parties.coerceAtMost(4) * 0.5
        val reason = when {
            following -> PartyReason.WatchingThis
            friend.isOnline -> PartyReason.Online
            friend.parties > 0 -> PartyReason.WatchedTogether
            else -> PartyReason.None
        }
        PartySuggestion(friend, reason) to score
    }
    .sortedByDescending { it.second }
    .map { it.first }

private const val PlayingWithinSeconds = 10 * 60L
private const val OnlineWithinSeconds = 3 * 60L
private const val HalfLifeSeconds = 5.0 * 24 * 60 * 60
