// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.updater

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SiteUpdateFeedTest {
    private val testApp = "com.nuviomax.mobile"
    private val sha = "0123456789abcdef".repeat(4)

    private fun build(
        round: Int,
        app: String = testApp,
        version: String = "1.2.0-alpha.8.r$round",
        file: String = "NuvioMax-round-$round.apk",
        abi: String = "arm64-v8a",
        size: Long = 70_098_075,
        sha256: String = sha,
    ) = """{"app":"$app","version":"$version","code":${180 + round},"abi":"$abi","file":"$file",
        "size":$size,"sha256":"$sha256","notes":"What changed","later":1}"""

    private fun select(vararg builds: String, schema: Int = 1, channel: UpdateChannel = UpdateChannel.BETA) =
        SiteUpdateFeed.select(
            """{"schema":$schema,"builds":[${builds.joinToString()}]}""", testApp, channel, listOf("arm64-v8a"),
        )

    @Test fun newestCodeWinsEvenWhenTheNameSortsLower() {
        assertFalse(VersionUtils.isRemoteNewer("1.2.0-alpha.8.r100", "1.2.0-alpha.8.r26"))
        val update = select(build(26), build(100), build(99))
        assertEquals(280L, update?.versionCode)
        assertEquals("https://github.com/FateChopper/NuvioMax/releases/download/1.2.0-alpha.8.r100/NuvioMax-round-100.apk", update?.assetUrl)
        assertEquals("What changed", update?.notes)
        assertTrue(SiteUpdateFeed.accepts(requireNotNull(update)))
    }

    @Test fun onlyBuildsForThisAppAndDevice() {
        assertNull(select(build(26, app = "com.nuviomax.tv")))
        assertNull(select(build(26, abi = "x86_64")))
        assertNull(select())
    }

    @Test fun stableChannelSkipsTestBuilds() {
        assertNull(select(build(26), channel = UpdateChannel.STABLE))
        assertEquals("1.2.0", select(build(26, version = "1.2.0"), channel = UpdateChannel.STABLE)?.tag)
    }

    @Test fun rejectsUnusableEntries() {
        val bad = listOf(
            build(27, file = "../NuvioMax-1.apk"),
            build(27, file = "NuvioMax-a/b.apk"),
            build(27, file = "https://example.com/NuvioMax-1.apk"),
            build(27, size = 0),
            build(27, size = FoldUpdateFeed.LIMIT + 1),
            build(27, sha256 = sha.uppercase()),
            build(27, version = "round 27"),
        )
        for (entry in bad) assertEquals(206L, select(entry, build(26))?.versionCode)
        assertNull(select(build(26), schema = 2))
    }

    @Test fun acceptsOnlyItsOwnFiles() {
        val update = requireNotNull(select(build(26)))
        assertFalse(SiteUpdateFeed.accepts(update.copy(sha256 = null)))
        assertFalse(SiteUpdateFeed.accepts(update.copy(assetUrl = "https://example.com/${update.assetName}")))
    }
}
