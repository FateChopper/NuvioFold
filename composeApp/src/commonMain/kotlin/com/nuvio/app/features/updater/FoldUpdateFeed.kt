// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.updater

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

internal object FoldUpdateFeed {
    const val API = "https://api.github.com/repos/FateChopper/NuvioMax/"
    const val LIMIT = 256L * 1024 * 1024
    private const val RELEASES = "https://github.com/FateChopper/NuvioMax/releases"
    private const val N = "(?:0|[1-9][0-9]{0,7})"
    private val version = Regex("$N\\.$N\\.$N(?:-(?:alpha|beta)\\.[1-9][0-9]{0,7})?")
    private val json = Json { ignoreUnknownKeys = true }

    // The Android Full initializer installs this check. Other targets never prefetch.
    var unmetered: () -> Boolean = { false }

    fun fileName(tag: String) = "NuvioMax-$tag-arm64-v8a.apk"

    fun accepts(tag: String, name: String, url: String): Boolean =
        version.matches(tag) && name == fileName(tag) &&
            url == "$RELEASES/download/$tag/$name"

    fun select(body: String, channel: UpdateChannel, abis: List<String>): AppUpdate? {
        if ("arm64-v8a" !in abis) return null
        // An incomplete release must not hide an older, usable APK.
        val items = when (val payload = json.parseToJsonElement(body)) {
            is JsonArray -> payload
            is JsonObject -> listOf(payload)
            else -> return null
        }
        val rows = items.mapNotNull { item ->
            try {
                json.decodeFromJsonElement<GitHubReleaseDto>(item)
            } catch (_: SerializationException) {
                null
            }
        }
        // The existing prerelease channel includes alphas, betas, and final releases.
        // ReleaseSelector compares numeric identifiers, independent of upload order.
        return ReleaseSelector.eligibleReleases(rows, channel).firstNotNullOfOrNull { release ->
            val tag = release.tagName ?: return@firstNotNullOfOrNull null
            if (release.prerelease != VersionUtils.isPrerelease(tag)) return@firstNotNullOfOrNull null
            val apk = release.assets.singleOrNull {
                it.state == "uploaded" && (it.size ?: 0L) in 1L..LIMIT &&
                    accepts(tag, it.name, it.browserDownloadUrl)
            } ?: return@firstNotNullOfOrNull null
            AppUpdate(
                tag = tag,
                title = release.name?.takeIf { it.isNotBlank() } ?: tag,
                notes = release.body.orEmpty(),
                releaseUrl = "$RELEASES/tag/$tag",
                assetName = apk.name,
                assetUrl = apk.browserDownloadUrl,
                assetSizeBytes = apk.size,
            )
        }
    }
}
