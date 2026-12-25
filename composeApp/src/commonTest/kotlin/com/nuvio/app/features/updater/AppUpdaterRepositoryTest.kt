package com.nuvio.app.features.updater

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppUpdaterRepositoryTest {
    private fun row(tag: String, branch: String = "main", title: String = tag): String {
        val name = "NuvioMax-$tag-arm64-v8a.apk"
        val url = "https://github.com/FateChopper/NuvioMax/releases/download/$tag/$name"
        return """{"tag_name":"$tag","target_commitish":"$branch","name":"$title",
            "prerelease":${tag.contains('-')},"assets":[{"name":"$name","state":"uploaded",
            "size":1234,"browser_download_url":"$url"}]}"""
    }

    @Test
    fun bothChannelsUseAVersionSortedReleaseList() {
        assertEquals("releases?per_page=100", AppUpdaterRepository.releasePath(UpdateChannel.STABLE))
        assertEquals("releases?per_page=100", AppUpdaterRepository.releasePath(UpdateChannel.BETA))
        val broken = row("1.11.0").replace("uploaded", "new")
        val body = """[${row("1.9.1")},$broken,${row("1.10.0")}]"""
        assertEquals("1.10.0", select(body, UpdateChannel.STABLE)?.tag)
    }

    @Test
    fun stableAcceptsReleasesFromAnyBranch() {
        listOf("main", "master", "cmp-rewrite", "1234567").forEach { branch ->
            assertEquals("1.1.0", select(row("1.1.0", branch), UpdateChannel.STABLE)?.tag)
        }
    }

    @Test
    fun stableRejectsLegacyBetaNamesEvenIfGithubMarksThemStable() {
        val response = row("1.1.0", title = "Beta 1.1.0 Hotfix")
        assertNull(select(response, UpdateChannel.STABLE))
    }

    @Test
    fun betaSkipsReleasesWithoutAnApkAndSortsByVersion() {
        val broken = row("1.2.0").replace(".apk", ".ipa")
        val body = """[${row("1.1.0-beta.9")},$broken,${row("1.1.0-beta.10")}]"""
        assertEquals("1.1.0-beta.10", select(body, UpdateChannel.BETA)?.tag)
    }

    @Test
    fun betaReceivesFinalPromotion() {
        val body = """[${row("1.1.0-beta.10")},${row("1.1.0")}]"""
        assertEquals("1.1.0", select(body, UpdateChannel.BETA)?.tag)
    }

    @Test
    fun apkMustMatchTheFoldRepositoryAndSupportedAbi() {
        val body = row("1.1.0")
        assertEquals("NuvioMax-1.1.0-arm64-v8a.apk", select(body, UpdateChannel.STABLE)?.assetName)
        assertNull(AppUpdaterRepository.selectUpdate(body, UpdateChannel.STABLE, listOf("armeabi-v7a")))
        assertNull(select(body.replace("FateChopper", "another-owner"), UpdateChannel.STABLE))
        assertNull(select(body.replace("arm64-v8a", "universal"), UpdateChannel.STABLE))
    }

    private fun select(response: String, channel: UpdateChannel): AppUpdate? =
        AppUpdaterRepository.selectUpdate(response, channel, listOf("arm64-v8a"))
}
