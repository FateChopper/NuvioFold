package com.nuviomax.tv

import androidx.annotation.OptIn
import androidx.media3.common.Metadata
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import java.nio.charset.Charset

private val VORBIS_NAMES = setOf("LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS")

/** The lyrics that stand in the file of a song. */
@OptIn(UnstableApi::class)
fun Tracks.lyrics(): String? = groups.asSequence()
    .flatMap { group -> (0 until group.length).asSequence().mapNotNull { group.getTrackFormat(it).metadata } }
    .flatMap { metadata -> (0 until metadata.length()).asSequence().map { metadata[it] } }
    .firstNotNullOfOrNull { it.lyrics()?.trim()?.ifEmpty { null } }

@OptIn(UnstableApi::class)
private fun Metadata.Entry.lyrics(): String? = when (this) {
    // MP4 files, whose lyrics Media3 names as MP3 files do.
    is TextInformationFrame -> values.firstOrNull()?.takeIf { id == "USLT" }
    is BinaryFrame -> if (id == "USLT") lyricsOfMp3(data) else null
    is VorbisComment -> value.takeIf { key.uppercase() in VORBIS_NAMES }
    else -> null
}

/** One byte for the encoding, three for the language, a description that ends with a zero, then the words. */
internal fun lyricsOfMp3(frame: ByteArray): String? {
    val charset = when (frame.firstOrNull()?.toInt()) {
        0 -> Charsets.ISO_8859_1
        1 -> Charsets.UTF_16
        2 -> Charsets.UTF_16BE
        3 -> Charsets.UTF_8
        else -> return null
    }
    val wide = if (charset == Charsets.UTF_16 || charset == Charsets.UTF_16BE) 2 else 1
    var at = 4
    while (at + wide <= frame.size && (0 until wide).any { frame[at + it] != 0.toByte() }) at += wide
    val from = at + wide
    return if (from < frame.size) frame.decode(from, charset) else null
}

private fun ByteArray.decode(from: Int, charset: Charset) = String(this, from, size - from, charset).trimEnd('\u0000')
