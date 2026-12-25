package com.nuvio.app.features.player

import androidx.compose.runtime.Composable

/**
 * The source of a subtitle file the user opened from the device. The track list shows it once, as the card's source
 * badge (localized there), above the bare file name (r019 n2).
 */
internal const val SubtitleFileSource = "From file"

/** The extensions the file picker accepts; anything else is ignored. */
internal val SubtitleFileExtensions = setOf("srt", "vtt", "ass", "ssa")

internal fun isSubtitleFileName(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in SubtitleFileExtensions

/** A picked file at local [url] (file:), shown under the unknown language as [fileName] below a "From file" badge. */
internal fun subtitleFromFile(url: String, fileName: String): AddonSubtitle =
    AddonSubtitle(id = url, url = url, language = "und", display = fileName, addonName = SubtitleFileSource, title = fileName)

/**
 * Whether [subtitle] is a file the user opened in this session. Decided only by our own [PlayerScreenRuntime.subtitleFiles]
 * list, never by add-on fields such as `addonName`, which an add-on controls.
 */
internal fun PlayerScreenRuntime.isFromFile(subtitle: AddonSubtitle?): Boolean =
    subtitle != null && subtitleFiles.any { it.url == subtitle.url }

/**
 * Adds a picked file to this session's subtitles and turns it on. Session only: it is never saved as the title's
 * subtitle preference and never offered to AutoSync; Sync by line reads it from disk.
 */
internal fun PlayerScreenRuntime.openSubtitleFile(subtitle: AddonSubtitle) {
    subtitleFiles = listOf(subtitle) + subtitleFiles.filterNot { it.url == subtitle.url }
    addonSubtitles = listOf(subtitle) + addonSubtitles.filterNot { it.url == subtitle.url }
    selectSubtitleFile(subtitle)
}

/** Files opened for one episode do not carry to the next: an in-player episode switch drops them and their selection. */
internal fun PlayerScreenRuntime.dropSubtitleFiles() {
    if (subtitleFiles.isEmpty()) return
    val urls = subtitleFiles.mapTo(HashSet()) { it.url }
    if (selectedAddonSubtitle?.url in urls) selectedAddonSubtitleId = null
    subtitleFiles = emptyList()
    addonSubtitles = addonSubtitles.filterNot { it.url in urls }
}

internal fun PlayerScreenRuntime.selectSubtitleFile(subtitle: AddonSubtitle) {
    isUserExplicitSubtitleSelection = true
    selectedAddonSubtitleId = subtitle.selectionKey
    selectedSubtitleIndex = -1
    useCustomSubtitles = true
    preferredSubtitleSelectionApplied = true
    playerController?.setSubtitleUri(subtitle.url)
    if (hasBurnedInServerSubtitle) clearServerSubtitleTrack()
}

/**
 * Reads an opened file's text from its local file: [url], never over the network. Sync by line and the Exo sidecar use
 * it for files the user opened; AutoSync never sees those files. It refuses every other path: only a file inside the
 * app's own opened-subtitle folder, within the size cap, is read, so a file: url from anywhere else throws. Throws
 * where files cannot be opened (iOS has no picker).
 */
internal expect suspend fun readSubtitleFileText(url: String): String

/**
 * Remembers the platform's document picker for subtitle files. The returned action opens it; a picked SRT/VTT/ASS file
 * is copied to app-private cache and handed to [onPicked] as a file: url and its display name. Null where there is no
 * picker. No storage permission and no network: the system picker grants this one file.
 */
@Composable
internal expect fun rememberSubtitleFilePicker(onPicked: (url: String, fileName: String) -> Unit): (() -> Unit)?
