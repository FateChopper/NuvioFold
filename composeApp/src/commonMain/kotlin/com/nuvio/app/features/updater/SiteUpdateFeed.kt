// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.updater

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Builds offered on the project website. Each file is an asset of the GitHub release named after its version. */
internal object SiteUpdateFeed {
    const val URL = "https://fatechopper.github.io/NuvioMax/site/update.json"
    private const val FILES = "https://github.com/FateChopper/NuvioMax/releases/download/"
    private const val SCHEMA = 1
    private val fileName = Regex("NuvioMax-[A-Za-z0-9._-]{1,80}\\.apk")
    private val digest = Regex("[0-9a-f]{64}")
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Feed(val schema: Int, val builds: List<Build>)

    @Serializable
    private data class Build(
        val app: String,
        val version: String,
        val code: Long,
        val abi: String,
        val file: String,
        val size: Long,
        val sha256: String,
        val notes: String = "",
    )

    fun accepts(update: AppUpdate): Boolean = update.sha256 != null &&
        fileName.matches(update.assetName) && update.assetUrl == "$FILES${update.tag}/${update.assetName}"

    /** The newest build for this exact app: a test copy and the main app never share an update. */
    fun select(body: String, appId: String, channel: UpdateChannel, abis: List<String>): AppUpdate? {
        val feed = json.decodeFromString<Feed>(body)
        if (feed.schema != SCHEMA) return null
        return feed.builds.filter {
            it.app == appId && it.abi in abis && it.size in 1L..FoldUpdateFeed.LIMIT &&
                fileName.matches(it.file) && digest.matches(it.sha256) &&
                VersionUtils.parse(it.version) != null &&
                (channel == UpdateChannel.BETA || !VersionUtils.isPrerelease(it.version))
        }.maxByOrNull { it.code }?.let {
            AppUpdate(
                tag = it.version,
                title = it.version,
                notes = it.notes,
                releaseUrl = null,
                assetName = it.file,
                assetUrl = "$FILES${it.version}/${it.file}",
                assetSizeBytes = it.size,
                versionCode = it.code,
                sha256 = it.sha256,
            )
        }
    }
}
