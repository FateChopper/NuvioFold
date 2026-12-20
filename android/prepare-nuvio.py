# SPDX-License-Identifier: GPL-3.0-only
"""Apply the Fold lab integration to a disposable, pinned NuvioMobile checkout."""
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
edit('iosApp/Configuration/Version.xcconfig','CURRENT_PROJECT_VERSION=167','CURRENT_PROJECT_VERSION=170')
edit('iosApp/Configuration/Version.xcconfig','MARKETING_VERSION=1.1.0-beta.9','MARKETING_VERSION=1.2.0-alpha.3')
# Only the lab package can update the lab. Android enforces the active certificate.
guard='composeApp/src/androidFull/kotlin/com/nuvio/app/features/updater/FoldInstallGuard.kt'
edit(guard,'private const val PACKAGE = "com.nuviofold.app"','private const val PACKAGE = "com.nuviofold.alpha3"')
edit(guard,'    private const val CERT = "8384a7d624351c329e3444300f7168c5ca78dbf649fb7e88ff8e38031fb65b99"\n','')
edit(guard,'current.signer() == CERT && incoming.signer() == CERT','current.signer() == incoming.signer()')
# The production arm64 and emulator x86_64 variants use the same sources.
edit('androidApp/build.gradle.kts','include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")','include("arm64-v8a", "x86_64")')

edit('androidApp/build.gradle.kts','applicationId = "com.nuviofold.lab"', 'applicationId = "com.nuviofold.alpha3"')
edit('androidApp/src/main/res/values/fold_lab_name.xml','Nuvio Fold Lab','Nuvio Fold Alpha 3')
for step in ('motion_integration.py', 'fold_ui.py', 'fold_subtitles.py', 'scrub_preview.py', 'tabletop_quick.py'):
    run([sys.executable,str(here/step),str(root)],cwd=root,check=True)
