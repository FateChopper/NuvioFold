# Starts the portable app with a test video, takes a picture and fails if it stopped or didn't play.
# Usage: dev/check-windows.ps1 ZIP FOLDER     Runs on GitHub's Windows machine, which has no graphics card, with Mesa.
param([string]$zip, [string]$out, [string]$symbols = 'none')
$ErrorActionPreference = 'Stop'
$mesa = '26.3.3'
New-Item -ItemType Directory -Force check, $out | Out-Null
Expand-Archive $zip check -Force
curl.exe -sSfL -o check/mesa.7z "https://github.com/pal1000/mesa-dist-win/releases/download/$mesa/mesa3d-$mesa-release-msvc.7z"
7z x -y -ocheck/mesa check/mesa.7z | Out-Null
Copy-Item check/mesa/x64/*.dll 'check/NUVIO MAX/'
$server = Start-Process python -ArgumentList "$PSScriptRoot/serve.py" -PassThru -WindowStyle Hidden
curl.exe -sSf -o NUL --retry 20 --retry-delay 1 --retry-connrefused http://127.0.0.1:7010/sample.mp4
$env:NUVIO_MAX_HOME = (Resolve-Path check).Path + '\home'
$env:NUVIO_MAX_PLAYER_LOG = (Resolve-Path $out).Path + '\windows-player.log'
$env:GALLIUM_DRIVER = 'llvmpipe'
$app = Start-Process 'check/NUVIO MAX/NUVIO MAX.exe' -ArgumentList 'http://127.0.0.1:7010/sample.mp4' -PassThru -RedirectStandardError "$out/windows-log.txt"
# This machine draws slowly, so the picture is taken a while after the first frame.
foreach ($second in 1..40) {
    if ($app.HasExited) { break }
    if ((Test-Path "$out/windows-player.log") -and (Select-String -Quiet 'first video frame' "$out/windows-player.log")) { break }
    Start-Sleep 1
}
Start-Sleep 5
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
$area = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
$picture = New-Object System.Drawing.Bitmap $area.Width, $area.Height
[System.Drawing.Graphics]::FromImage($picture).CopyFromScreen(0, 0, 0, 0, $picture.Size)
$picture.Save("$PWD/$out/windows-playing.png")
$small = New-Object System.Drawing.Bitmap $picture, 800, ([int](800 * $area.Height / $area.Width))
$small.Save("$PWD/check/small.jpg", [System.Drawing.Imaging.ImageFormat]::Jpeg)
# A small copy in the log, for looking without downloading.
Write-Output "PICTURE $([Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD/check/small.jpg")))"
Get-Content "$out/windows-log.txt"
if (Test-Path "$out/windows-player.log") { Get-Content "$out/windows-player.log" | Select-String 'VO:|\[e\]|first video frame|Suspected' | Select-Object -First 20 }
$stopped = $app.HasExited
if ($stopped -and (Test-Path $symbols)) {
    # Runs it again in a debugger, with function names. GitHub's gdb.exe loses quotes, so the commands are in a file.
    Copy-Item -Recurse 'check/NUVIO MAX' check/debug
    Copy-Item $symbols check/debug/debug.exe
    Set-Content check/gdb.txt 'set args http://127.0.0.1:7010/sample.mp4', 'run', 'bt 40', 'info registers rip rax rcx', 'x/6i $rip', 'info sharedlibrary'
    & C:\mingw64\bin\gdb.exe --batch -x check/gdb.txt check/debug/debug.exe 2>&1 | Where-Object { "$_" -notmatch '^\[(New|Thread)' } | Select-Object -Last 150
}
Stop-Process -Id $server.Id
if ($stopped) { throw "The app stopped with $($app.ExitCode)" }
Stop-Process -Id $app.Id
# A page of a site, in the web view of Windows. The first start of one takes a while.
$page = Start-Process 'check/NUVIO MAX/NUVIO MAX.exe' -ArgumentList 'https://www.youtube.com/@YouTube' -PassThru -RedirectStandardError "$out/windows-site-log.txt"
Start-Sleep 30
$picture = New-Object System.Drawing.Bitmap $area.Width, $area.Height
[System.Drawing.Graphics]::FromImage($picture).CopyFromScreen(0, 0, 0, 0, $picture.Size)
$picture.Save("$PWD/$out/windows-site.png")
(New-Object System.Drawing.Bitmap $picture, 800, ([int](800 * $area.Height / $area.Width))).Save("$PWD/check/site.jpg", [System.Drawing.Imaging.ImageFormat]::Jpeg)
Write-Output "PICTURE $([Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD/check/site.jpg")))"
Get-Content "$out/windows-site-log.txt"
if ($page.HasExited) { throw "The app stopped with $($page.ExitCode) on a page of a site" }
Stop-Process -Id $page.Id
if (Select-String -Quiet "The page doesn't open" "$out/windows-site-log.txt") { throw "The web view didn't open" }
if (-not (Test-Path "$out/windows-player.log") -or -not (Select-String -Quiet 'first video frame' "$out/windows-player.log")) { throw "The video didn't play" }
