#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Exercise version selection from the exact mobile source being released."""
from pathlib import Path
from tempfile import TemporaryDirectory
from subprocess import run
from zipfile import ZipFile
import sys


def suite(load):
    feed = load('FoldUpdateFeed.kt')
    # Use typed rows in place of JSON parsing. Compile the app's own tag, path,
    # channel and candidate selection code against the actual version utilities.
    header = feed[feed.index('internal object FoldUpdateFeed'):feed.index('    fun select(')]
    header = '\n'.join(line for line in header.splitlines() if 'private val json' not in line)
    select = feed[feed.index('        return ReleaseSelector.eligibleReleases'):]
    models = load('AppUpdaterRepository.kt').split('internal class NoChannelReleaseException')[0]
    models = models[models.index('internal data class GitHubReleaseDto'):]
    import re
    models = re.sub(r'@Serializable|@SerialName\("[^"]+"\) ', '', models)
    updater = load('AppUpdater.kt')
    update = updater[updater.index('data class AppUpdate('):updater.index('data class AppUpdaterUiState(')]
    return models + update + header + """
    fun selectRows(rows: List<GitHubReleaseDto>, channel: UpdateChannel): AppUpdate? {
""" + select + """
fun main() {
    val previews = UpdateChannel.BETA
    val stable = UpdateChannel.STABLE
    val feed = FoldUpdateFeed
    fun item(tag: String): GitHubReleaseDto {
        val file = feed.fileName(tag)
        val url = "https://github.com/FateChopper/NuvioFold/releases/download/$tag/$file"
        return GitHubReleaseDto(tagName = tag, prerelease = "-" in tag,
            assets = listOf(GitHubAssetDto(file, url, size=9216L, state="uploaded")))
    }
    val tags = listOf("1.2.0-alpha.3", "1.2.0-alpha.4", "1.2.0-alpha.5", "1.2.0-alpha.6", "1.2.0-alpha.7", "1.2.0-alpha.10", "1.2.0-beta.1", "1.2.0", "1.2.1-alpha.1")
    for ((a, b) in tags.zipWithNext()) {
        check(VersionUtils.isRemoteNewer(b, a))
        check(!VersionUtils.isRemoteNewer(a, b) && !VersionUtils.isRemoteNewer(b, b))
        check(feed.selectRows(listOf(item(a), item(b)), previews)?.tag == b)
    }
    val rows = tags.map(::item).reversed()
    check(UpdateChannel.defaultForVersion(tags.first()) == previews)
    check(UpdateChannel.defaultForVersion("1.2.0") == stable)
    check(feed.selectRows(rows, stable)?.tag == "1.2.0")
    check(feed.selectRows(rows, previews)?.tag == "1.2.1-alpha.1")
    val newer = item("1.3.0")
    val asset = newer.assets.single()
    val bad = listOf(newer.copy(draft=true), newer.copy(prerelease=true), newer.copy(assets=emptyList()),
        newer.copy(assets=listOf(asset,asset)), newer.copy(assets=listOf(asset.copy(size=0L))),
        newer.copy(assets=listOf(asset.copy(browserDownloadUrl="https://example.org/file.apk"))),
        item("1.3.0-alpha.01"))
    for (invalid in bad) check(feed.selectRows(listOf(invalid) + rows, previews)?.tag == tags.last())
    println("Verified preview, stable and numeric progression. Rejected seven invalid release cases.")
}
"""


if __name__ == '__main__':
    with ZipFile(sys.argv[1]) as archive, TemporaryDirectory() as folder:
        def load(name):
            hits = [s for s in archive.namelist() if s.endswith('/commonMain/kotlin/com/nuvio/app/features/updater/'+name)]
            if len(hits) != 1:
                raise ValueError(name)
            return archive.read(hits[0]).decode()
        base = Path(folder)
        for name in ('VersionUtils.kt','ReleaseSelector.kt','UpdateChannel.kt'):
            (base / name).write_text(load(name))
        (base/'Transitions.kt').write_text('package com.nuvio.app.features.updater\n' + suite(load))
        run(['kotlinc', *map(str,base.glob('*.kt')), '-include-runtime', '-d', str(base/'updates.jar')], check=True)
        run(['java', '-jar', str(base/'updates.jar')], check=True)
