# SPDX-License-Identifier: GPL-3.0-only
"""Apply the Nuvio Fold integration to a disposable, pinned NuvioMobile checkout."""
import sys
from pathlib import Path
from shutil import copyfile
from subprocess import run
root=Path(sys.argv[1]).resolve()
here=Path(__file__).resolve().parent
for name in ("NuvioFold-lab.patch","NuvioFold-updater.patch",
             "buffered-timeline.patch","research-feature.patch","research-performance.patch"):
    run(["git","apply","--check",str(here/name)],cwd=root,check=True)
    run(["git","apply",str(here/name)],cwd=root,check=True)
def edit(file,pattern,new):
    p=root/file
    text=p.read_text()
    if text.count(pattern)!=1:
        raise SystemExit(f"Expected one integration point in {file}")
    p.write_text(text.replace(pattern,new))
base="composeApp/src/androidMain/kotlin/com/nuvio/app/"
copyfile(here/'FoldPosture.kt',root/base/'FoldPosture.kt')
anchor='                LocalLaunchIcon provides launchIcon,'
edit(base+'MainActivity.kt',anchor,'                com.nuvio.app.core.ui.LocalFold provides rememberTabletopFold(this@MainActivity),\n'+anchor)
anchor='                implementation(libs.androidx.activity.compose)'
edit('composeApp/build.gradle.kts',anchor,anchor+'\n                implementation("androidx.window:window:1.4.0")')
import hashlib, ssl, re
version = dict(line.split('=', 1) for line in (here/'version.properties').read_text().splitlines())
tag, code = version['VERSION'], version['CODE']
assert re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+(?:-(?:alpha|beta)\.[1-9][0-9]*)?', tag)
assert code.isdecimal() and 170 <= int(code) <= 2100000000
edit('iosApp/Configuration/Version.xcconfig','CURRENT_PROJECT_VERSION=167',f'CURRENT_PROJECT_VERSION={code}')
edit('iosApp/Configuration/Version.xcconfig','MARKETING_VERSION=1.1.0-beta.9',f'MARKETING_VERSION={tag}')
# APK signing is separate from Gradle. Never put the release key on CI.
edit('androidApp/build.gradle.kts', 'signingConfig = signingConfigs.getByName("release")','signingConfig = null')
edit('androidApp/build.gradle.kts','include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")','include("arm64-v8a", "x86_64")')
guard=(root/'composeApp/src/androidFull/kotlin/com/nuvio/app/features/updater/FoldInstallGuard.kt').read_text()
cert = hashlib.sha256(ssl.PEM_cert_to_DER_cert((here/'fold-release.pem').read_text())).hexdigest()
assert f'private const val CERT = "{cert}"' in guard
assert 'private const val PACKAGE = "com.nuviofold.mobile"' in guard
assert 'applicationId = "com.nuviofold.mobile"' in (root/'androidApp/build.gradle.kts').read_text()
assert 'current.signer() == CERT && incoming.signer() == CERT' in guard
for step in ('motion_integration.py', 'fold_ui.py', 'fold_subtitles.py', 'scrub_preview.py', 'tabletop_quick.py', 'liquid_nav.py', 'liquid_controls.py', 'browse_performance.py', 'fold_browse.py', 'compact_popups.py', 'shelf_motion.py', 'caption_options.py', 'resume_cards.py', 'player_polish.py'):
    run([sys.executable,str(here/step),str(root)],cwd=root,check=True)
# Apply shared component changes after the Fold-specific transformations.
run(["git","apply","--whitespace=error",str(here/"app-polish.patch")],cwd=root,check=True)
run(["git","apply","--whitespace=error",str(here/"moments.patch")],cwd=root,check=True)
for step in ('hero_refine.py', 'shelf_refine.py', 'discover_refine.py', 'player_refine.py'):
    run([sys.executable, str(here / step), str(root)], cwd=root, check=True)
# Alpha 8: the foldable line (r017) merged onto the Alpha 7 tree, applied last.
run(["git","apply","--whitespace=error",str(here/"NuvioFold-foldable.patch")],cwd=root,check=True)
# AI search: describe what to watch, answered by the phone's own Gemini Nano.
# Google's closed-source library is only built in with NUVIO_PHONE_AI=true (-Pnuvio.phoneAi=true); otherwise it is hidden.
run(["git","apply","--whitespace=error",str(here/"ai-search.patch")],cwd=root,check=True)
