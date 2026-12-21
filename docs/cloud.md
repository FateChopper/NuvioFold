# Nuvio Fold development in GitHub

The working branch is [alpha-6](https://github.com/FateChopper/NuvioFold/tree/alpha-6). The [Alpha 5 release](https://github.com/FateChopper/NuvioFold/releases/tag/1.2.0-alpha.5) uses build 176. Start from the current branch tip and [latest Actions runs](https://github.com/FateChopper/NuvioFold/actions). No files from the original computer are required to edit, build or test.

## Day-to-day work

1. Check the most recent change and failed jobs before starting a revision. Read [the Alpha 6 test notes](alpha-6.md) first. Use [the Alpha 5 notes](alpha-5.md) for navigation testing and [the Alpha 4 notes](alpha-4.md) for prior fork research. Favor one small, testable change and keep its rationale in the commit message.
2. Edit the Fold source and patches in [android](../android) or the checks in [tools](../tools). The [build workflow](../.github/workflows/android-alpha.yml) fetches the pinned upstream Nuvio Mobile commit and its LFS files. Follow [the Android guide](../android/README.md). Preserve the Nuvio Fold label, com.nuviofold.mobile, the public signing certificate and existing update channel. Increment the Android version code for each new APK candidate.
3. Push development changes to alpha-6. Android inputs trigger the ARM64 build, signing request and Android 15 emulator checks. Review the checks for that commit. For a manually requested build, open [Nuvio Mobile Android](https://github.com/FateChopper/NuvioFold/actions/workflows/android-alpha.yml), choose **Run workflow**, then select **alpha-6**. The playback preview runs for changes to its workflow, scene scripts and selected player, lens or subtitle patches.
4. [Daily checks](https://github.com/FateChopper/NuvioFold/actions/workflows/fold-daily.yml) run on a GitHub-hosted Linux runner at 12:37 UTC and on manual request. The workflow on main checks out alpha-5, records the exact revision, tests motion, captions, resume cards, episode filters, download selection and a temporary signing fixture. It has read-only repository access. It does not generate code, use production credentials or publish releases. Change the branch and version guard together when development moves to another alpha.

## Alpha 6 candidate

[Build 178](alpha-6.md) is a signed test build. Public downloads still point to Alpha 5. The scheduled GitHub regression workflow on main checks the public branch until promotion. Advance its branch and version guard together at release time. Keep the manual approval and signed APK checks for publication.

## Build 176 release

[Alpha 5](https://github.com/FateChopper/NuvioFold/releases/tag/1.2.0-alpha.5) adds Lightweight navigation. Use the current release for comparison. Keep the app ID and signing certificate. New public releases require a higher version name and code. Keep automated development on the working branch until the next approved promotion.

## Build 175 release

[The Android source revision](https://github.com/FateChopper/NuvioFold/commit/81e3ddb7d2081e00bf2026c1db01e59417102898) passed the [Android 15 checks](https://github.com/FateChopper/NuvioFold/actions/runs/50754292740) and [signature verification](https://github.com/FateChopper/NuvioFold/actions/runs/50755810910). The GitHub release includes the signed installer, checksum and source ZIP. Advance the version name and code together for the next public update.

## Build 174 checkpoint

[Build 174](https://github.com/FateChopper/NuvioFold/commit/cb502962a00221587a88b0b37abbf596433610da) was an earlier test candidate. [Android checks](https://github.com/FateChopper/NuvioFold/actions/runs/50751317174) and [signature verification](https://github.com/FateChopper/NuvioFold/actions/runs/50753126927) passed. Download the [signed APK](https://github.com/FateChopper/NuvioFold/actions/runs/50753126927/artifacts/17417054904), [checksum](https://github.com/FateChopper/NuvioFold/actions/runs/50753126927/artifacts/17416854591) and [source](https://github.com/FateChopper/NuvioFold/actions/runs/50753126927/artifacts/17417750908) while signed in to GitHub. These files expire on 2027-03-21 UTC. The signed verification run also retains the exact inputs and emulator screenshots.

For UI revisions, use UI/UX Pro Max when available. Check real Android layouts with system text scaling, motion disabled, dark and light themes and a short lower pane. Verify large touch targets and confirm the accessibility tree reports the correct actions. Retest the remaining screens with a populated profile on hardware. Do not infer sustained refresh rates from the emulator.

## Build 173 checkpoint

The [source revision](https://github.com/FateChopper/NuvioFold/commit/75a5f08e0b92107a71d3979689dc3189e41820a4) passed the [build and Android checks](https://github.com/FateChopper/NuvioFold/actions/runs/50742170190). The [verified archive](https://github.com/FateChopper/NuvioFold/actions/runs/50746156163) contains these files until March 21, 2027, at 06:50 UTC. Sign in to GitHub to download them.

- [Signed ARM64 APK](https://github.com/FateChopper/NuvioFold/actions/runs/50746156163/artifacts/17414082407)
- [APK checksum](https://github.com/FateChopper/NuvioFold/actions/runs/50746156163/artifacts/17413533903)
- [Matching mobile source](https://github.com/FateChopper/NuvioFold/actions/runs/50746156163/artifacts/17414760506)
- [Verified Android inputs](https://github.com/FateChopper/NuvioFold/actions/runs/50746156163/artifacts/17414446536) and [emulator screens](https://github.com/FateChopper/NuvioFold/actions/runs/50746156163/artifacts/17413059764)

The original mobile-client expires after three days. The verified Android inputs preserve the unsigned APK, matching source ZIP and public signing record. The current promotion workflow reads the original run. After it expires, either validate the archived files against that original record and adapt the download step, or use a fresh build with a fresh signature. Keep the original run ID for provenance. A build-specific signature cannot sign changed APK bytes.

## Release boundary

Use the [release procedure](../DEVELOPMENT.md) only after approval. Keep private credentials outside GitHub, release attachments and build artifacts. A verified update requires the retained signing identity, an increasing version code, an installable ARM64 APK, its checksum and the matching source ZIP. Test the update on a physical foldable before drawing conclusions about refresh rate, account sync or retained profile data.
