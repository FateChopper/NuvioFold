# Testers

They install NUVIO MAX on every system it is made for and use it as a person would. They take the files from the [website](https://fatechopper.github.io/NuvioMax/), so what is tested is what people get.

The workflow [Testers](../../.github/workflows/testers.yml) runs them on GitHub's machines. That is free for a public repository. Every six hours it looks at the website, and tests a version it hasn't seen before.

## What a tester does

1. Downloads the app and compares its checksum with the one the website announces.
2. Installs it. On Windows with the installer, on a Mac from the disk image.
3. Starts it and looks at the size of its window.
4. Opens every page.
5. Adds an add-on by typing its link, without a click first, and looks for its films on Home.
6. Searches, opens a film and plays it.
7. Closes the app, starts it again, and looks whether the add-on and the film's place are still there.
8. Uninstalls it on Windows, and looks for what is left behind.

The add-on is a pretend one with invented films, `pretend.py`. It notes what the app asks for. That is how a tester knows that a search or a film really worked.

## Where

| System | Which |
| --- | --- |
| Linux | Ubuntu 24.04 and 26.04, Debian 13, Fedora with X11 and with Wayland, Arch, openSUSE Tumbleweed |
| Windows | Server 2022, which is built like Windows 10, Server 2025, which is built like Windows 11, and Windows 11 on ARM |
| Mac | macOS 15 and 26 on Apple silicon, macOS 15 on Intel |
| Android TV | 11 and 14 |
| Android phone | 11 with everything. 14, 15 and a foldable with 15 only install and start the app |

## Reading the result

Open a run of the workflow. Its summary has a table with a line for each tester and what went wrong. Every tester's pictures and logs are in the files at the bottom of the page.

To test files before they are published, start the workflow by hand with the number of a run of "NUVIO MAX for TV and desktop". It is the last part of that run's address.

On a computer of your own:

```sh
pip install pillow
python3 tools/testers/desktop.py "My computer" results                          # the published version
TEST_FILE=NUVIO-MAX-x86_64.AppImage python3 tools/testers/desktop.py "Mine" results   # a file you have
```

This presses keys, so leave the computer alone meanwhile. On Windows and Mac it installs the app, and removes it at the end.

## What they can't tell

- These machines have no graphics card, no sound and no real screen. Smoothness, HDR, sound and heat need a real device.
- The published Android apps are for ARM only. GitHub's emulators are PCs, and only Android 11, 14 and newer translate ARM for them. Older Android versions aren't tested.
- On Android TV a film also plays with subtitles for over a minute, because the app listens to the sound then to line them up. These emulators are faster at that than a cheap TV.
- Android TV is tested with the newest build of the workflow "NUVIO MAX for TV and desktop", which also has a part for PCs, and with the published file on Android 11. The published file's 64-bit part ends at once on GitHub's emulator, which translates ARM. That may be the emulator's fault, so try it on a real 64-bit TV.
- GitHub's Macs and Windows on ARM draw without a graphics card, which takes seconds for each picture. There the testers wait longer, use a small window and turn off the costly effects. On Windows on ARM the test ends after the pages, without a film. GitHub's own programs open windows over the app there, so the tester keeps them away and fails if one stays in front. Windows also asks whether the app may use the network when the Add-ons page opens. The tester takes a picture of that and says no.
- On phones and foldables with Android 14 and 15 GitHub's emulator breaks down inside the app, or already during the installation, so there the test ends after the start. A red result there may be the emulator's fault. The step that folds and unfolds the phone during a film is written, but hasn't been reached yet.
- There is no app for iPhone and iPad yet. GitHub's Macs have an iPhone simulator, so a tester can be added when there is one.
- Accounts, real add-ons, debrid services and downloads aren't tried.
