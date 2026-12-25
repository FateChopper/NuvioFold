package com.nuvio.app.features.friends

import com.nuvio.app.core.network.FriendsConfig
import com.nuvio.app.core.network.createApiHttpClient
import com.nuvio.app.core.network.readBoundedResponseBody
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal class FriendsException(val problem: FriendsProblem) : Exception(problem.name)

/** The calls server/friends.sql offers. [token] proves who asks, so nothing here logs a request. */
internal class FriendsApi(
    private val url: String = FriendsConfig.URL,
    private val key: String = FriendsConfig.KEY,
    client: () -> HttpClient = ::createApiHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val http by lazy(client)

    suspend fun start(token: String, name: String, avatarUrl: String?, avatarColor: String?): FriendsSnapshot =
        snapshot("start", token) {
            put("p_name", name)
            put("p_avatar_url", avatarUrl)
            put("p_avatar_color", avatarColor)
        }

    suspend fun sync(token: String): FriendsSnapshot = snapshot("sync", token)

    suspend fun request(token: String, code: String): FriendsSnapshot = snapshot("request", token) { put("p_code", code) }

    suspend fun answer(token: String, person: String, accept: Boolean): FriendsSnapshot = snapshot("answer", token) {
        put("p_person", person)
        put("p_accept", accept)
    }

    suspend fun remove(token: String, person: String): FriendsSnapshot = snapshot("remove", token) { put("p_person", person) }

    suspend fun block(token: String, person: String, blocked: Boolean): FriendsSnapshot = snapshot("block", token) {
        put("p_person", person)
        put("p_blocked", blocked)
    }

    suspend fun setSharing(token: String, sharing: Boolean): FriendsSnapshot = snapshot("set_sharing", token) { put("p_sharing", sharing) }

    suspend fun newCode(token: String): FriendsSnapshot = snapshot("new_code", token)

    suspend fun watching(token: String, media: FriendMedia, finished: Boolean) {
        call("watching", token) {
            putMedia(media)
            put("p_finished", finished)
        }
    }

    suspend fun shared(token: String): List<FriendMedia> =
        decode { json.decodeFromJsonElement(call("shared", token).getValue("activity")) }

    suspend fun unshare(token: String, media: FriendMedia) {
        call("unshare", token) {
            put("p_type", media.type)
            put("p_id", media.id)
        }
    }

    /** Returns the ids of the friends who got the invite. */
    suspend fun invite(token: String, people: List<String>, partyCode: String, media: FriendMedia): Set<String> {
        val answer = call("invite", token) {
            putJsonArray("p_people") { people.forEach { add(it) } }
            put("p_party_code", partyCode)
            putMedia(media)
        }
        return decode { answer.getValue("invited").jsonArray.mapTo(HashSet()) { it.jsonPrimitive.content } }
    }

    suspend fun answerInvite(token: String, invite: String, accept: Boolean): FriendsSnapshot = snapshot("invite_answer", token) {
        put("p_invite", invite)
        put("p_accept", accept)
    }

    suspend fun delete(token: String) {
        call("delete", token)
    }

    private fun JsonObjectBuilder.putMedia(media: FriendMedia) = putJsonObject("p_media") {
        put("type", media.type)
        put("id", media.id)
        put("title", media.title)
        put("poster", media.poster)
        put("season", media.season)
        put("episode", media.episode)
    }

    private suspend fun snapshot(function: String, token: String, params: JsonObjectBuilder.() -> Unit = {}): FriendsSnapshot {
        val answer = call(function, token, params)
        return decode { json.decodeFromJsonElement(answer) }
    }

    private suspend fun call(function: String, token: String, params: JsonObjectBuilder.() -> Unit = {}): JsonObject {
        val body = try {
            http.preparePost("$url/rest/v1/rpc/friends_$function") {
                header("apikey", key)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("p_token", token); params() }.toString())
            }.execute { response ->
                if (!response.status.isSuccess()) throw FriendsException(FriendsProblem.Network)
                readBoundedResponseBody(response.bodyAsChannel(), response.contentLength())
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: FriendsException) {
            throw error
        } catch (_: Exception) {
            throw FriendsException(FriendsProblem.Network)
        }
        val answer = decode { json.parseToJsonElement(body).jsonObject }
        (answer["error"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.let { throw FriendsException(friendsProblemOf(it)) }
        return answer
    }

    /** An answer that isn't what the service sends, such as a paused project's page, reads as no connection. */
    private inline fun <T> decode(block: () -> T): T = try {
        block()
    } catch (_: SerializationException) {
        throw FriendsException(FriendsProblem.Network)
    } catch (_: IllegalArgumentException) {
        throw FriendsException(FriendsProblem.Network)
    } catch (_: NoSuchElementException) {
        throw FriendsException(FriendsProblem.Network)
    }
}
