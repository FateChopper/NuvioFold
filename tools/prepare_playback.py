# SPDX-License-Identifier: GPL-3.0-only
"""Add an isolated local demo entry point to a disposable x86 test build only."""
import sys
from pathlib import Path
from shutil import copyfile

root = Path(sys.argv[1])
activity = root/'composeApp/src/androidMain/kotlin/com/nuvio/app/MainActivity.kt'
copyfile(Path(__file__).with_name('FixtureHome.kt'), activity.parent/'FixtureHome.kt')

code = activity.read_text()
# Alpha 8 wraps the app in the posture provider; give the entry point its own line.
code = code.replace('                ProvideFoldPosture { App() }\n',
                    '                ProvideFoldPosture {\n                App()\n                }\n')
assert code.count('                App()\n') == 1
assert code.count('        var loadingAnimation = false') == 1
assets = root / 'androidApp/src/main/assets'
assets.mkdir(parents=True, exist_ok=True)
copyfile(Path(sys.argv[2]).with_name("lake.png"), assets/"lake.png")
copyfile(sys.argv[2], assets / 'moonrise.mkv')
code = code.replace('        var loadingAnimation = false', '''        // Test builds run on a clean emulator with no sign-in. This path is
        // never added by prepare-nuvio.py or shipped in release APKs.
        val fixture = intent?.getStringExtra("homeFixture")
        val artFile = java.io.File(filesDir, "lake.png")
        if (fixture != null) {
            FoldOptions.change("stillHome", true)
            if (fixture.startsWith("search")) {
                val primary = fixture == "searchA"
                com.nuvio.app.features.profiles.ProfileRepository.selectProfile(if (primary) 1 else 2)
                com.nuvio.app.features.search.SearchHistoryRepository.apply {
                    onProfileChanged()
                    for (i in 1..8) recordSearch("Trail $i")
                    recordSearch(if (primary) "Moonrise" else "Moonlight")
                }
            }
            assets.open("lake.png").use { input -> artFile.outputStream().use { input.copyTo(it) } }
        }
        val lakeDemo = intent?.getBooleanExtra("tabletopDemo", false) == true
        val sample = java.io.File(filesDir, "moonrise.mkv")
        if (lakeDemo) {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                android.graphics.RuntimeShader(com.nuvio.app.core.ui.glass.GlassBarShader)
                android.util.Log.i("FoldProof", "Compiled the live dock shader")
            }
            if (!sample.isFile) assets.open("moonrise.mkv").use { input ->
                sample.outputStream().use { output -> input.copyTo(output) }
            }
            check(FoldOptions.clearRim)
            check(!FoldOptions.largeCaptions && !FoldOptions.lowCaptions)
            FoldOptions.change("subtitles", true)
            com.nuvio.app.features.player.PlayerSettingsRepository.apply {
                ensureLoaded()
                setAndroidExoChaptersEnabled(true)
                setPreferredSubtitleLanguage("en")
                setSubtitleStyle(com.nuvio.app.features.player.SubtitleStyleState.DEFAULT.copy(useForcedSubtitles = false))
            }
        }
        var loadingAnimation = false''')
code = code.replace('                App()\n','''                if (fixture != null) {
                    AppEnvironment { FixtureHome(fixture, android.net.Uri.fromFile(artFile).toString()) }
                } else if (!lakeDemo) {
                    App()
                } else AppEnvironment {
                    androidx.compose.foundation.layout.BoxWithConstraints {
                        val mid = maxHeight / 2f
                        CompositionLocalProvider(
                            com.nuvio.app.core.ui.LocalFold provides com.nuvio.app.core.ui.Fold(mid, mid)
                        ) {
                            com.nuvio.app.features.player.PlayerScreen(
                                profileId = 1,
                                title = "Moonrise",
                                sourceUrl = if (intent?.getBooleanExtra("rangeFixture", false) == true)
                                    "http://127.0.0.1:19861/moonrise.mkv" else android.net.Uri.fromFile(sample).toString(),
                                providerName = "Local",
                                streamTitle = "Moonrise",
                                streamSubtitle = null,
                                sourceFilename = "moonrise.mkv",
                                onBack = { this@MainActivity.finish() },
                                parentMetaId = "local:moonrise",
                                parentMetaType = "movie",
                            )
                        }
                    }
                }
''')
activity.write_text(code)

# A build-only probe distinguishes a real hardware draw from a gradient fallback.
lens = activity.parent / 'features/player/AndroidPlayerLens.kt'
code = lens.read_text()
marker = '        canvas.drawRect(0f, 0f, w, h, paint)'
assert code.count(marker) == 1
code = code.replace('private var failed = false', 'private var failed = false\nprivate var firstLight = true')
lens.write_text(code.replace(marker, marker + '''
        if (firstLight) {
            firstLight = false
            android.util.Log.i("FoldProof", "Drew the player lens on a hardware canvas")
        }'''))
