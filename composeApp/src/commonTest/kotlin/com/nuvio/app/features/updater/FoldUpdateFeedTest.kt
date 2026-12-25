// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.updater

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FoldUpdateFeedTest {
    private val arm = listOf("arm64-v8a")
    private fun row(tag: String): String {
        val name = FoldUpdateFeed.fileName(tag)
        val url = "https://github.com/FateChopper/NuvioMax/releases/download/$tag/$name"
        return """{"tag_name":"$tag","draft":false,"prerelease":${tag.contains('-')},
            "assets":[{"state":"uploaded","size":1234,"name":"$name","browser_download_url":"$url"}]}"""
    }

    @Test fun prereleaseDefaultsAndVersionOrder() {
        val versions = listOf(
            "1.2.0-alpha.2", "1.2.0-alpha.9", "1.2.0-alpha.10", "1.2.0-beta.1",
            "1.2.0-beta.10", "1.2.0", "1.2.1-alpha.1", "1.10.0",
        )
        for ((older, newer) in versions.zipWithNext()) {
            assertTrue(VersionUtils.isRemoteNewer(newer, older))
            assertFalse(VersionUtils.isRemoteNewer(older, newer))
            assertFalse(VersionUtils.isRemoteNewer(older, older))
        }
        assertEquals(UpdateChannel.BETA, UpdateChannel.defaultForVersion("1.2.0-alpha.3"))
        assertEquals(UpdateChannel.STABLE, UpdateChannel.defaultForVersion("1.2.0"))
    }

    @Test fun channelAndVersion() {
        val alpha = row("1.2.0-alpha.10")
        val beta = row("1.1.0-beta.10")
        val stable = row("1.1.0")
        val rows = """[$stable,${row("1.2.0-alpha.9")},$beta,$alpha]"""
        assertEquals("1.2.0-alpha.10", FoldUpdateFeed.select(rows, UpdateChannel.BETA, arm)?.tag)
        assertEquals("1.1.0", FoldUpdateFeed.select(rows, UpdateChannel.STABLE, arm)?.tag)
        assertNull(FoldUpdateFeed.select(alpha, UpdateChannel.STABLE, arm))
        assertNull(FoldUpdateFeed.select(beta, UpdateChannel.STABLE, arm))
        assertNull(FoldUpdateFeed.select("[]", UpdateChannel.BETA, arm))
    }

    @Test fun skipInvalidAndIncompletePreviews() {
        val good = row("1.2.0-alpha.10")
        val invalid = listOf(
            good.replace("prerelease\":true", "prerelease\":false"),
            good.replace("draft\":false", "draft\":true"),
            good.replace("uploaded", "new"),
            good.replace(".apk\"", ".apk?download=1\""),
            row("1.2.0-alpha.0"), row("1.2.0-alpha.01"), row("1.2.0-alpha.1.1"),
            row("1.2.0-rc.1"), row("1.2.0-BETA.1"), row("1.2.0-alpha.3+local"),
            """{"tag_name":"3.0.0","assets":[{"name":"incomplete.apk"}]}""",
        )
        val fallback = row("1.2.0-alpha.9")
        for (bad in invalid) {
            assertNull(FoldUpdateFeed.select(bad, UpdateChannel.BETA, arm))
            assertEquals("1.2.0-alpha.9", FoldUpdateFeed.select("[$bad,$fallback]", UpdateChannel.BETA, arm)?.tag)
        }
    }

    @Test fun rejectIncompatibleOrIncompleteAssets() {
        val good = row("1.1.1")
        assertNull(FoldUpdateFeed.select(good, UpdateChannel.STABLE, listOf("x86_64")))
        for (bad in listOf(good.replace("github.com", "example.com"), good.replace("uploaded", "new"),
            good.replace("1234", "0"), good.replace("1234", "268435457"), good.replace("arm64", "x86"),
            good.replace("draft\":false", "draft\":true"), row("1.01.1"), row("v1.1.1"))) {
            assertNull(FoldUpdateFeed.select(bad, UpdateChannel.STABLE, arm))
        }
    }
}
