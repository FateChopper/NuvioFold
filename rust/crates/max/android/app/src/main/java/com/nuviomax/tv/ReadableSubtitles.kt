package com.nuviomax.tv

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Consumer
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser

/** Reads a text subtitle as what it is, because add-ons often send WebVTT or ASS under an address that says SRT or nothing. */
@OptIn(UnstableApi::class)
class ReadableSubtitles : SubtitleParser.Factory {
    private val parsers = DefaultSubtitleParserFactory()

    override fun supportsFormat(format: Format) = parsers.supportsFormat(format)

    override fun getCueReplacementBehavior(format: Format) = parsers.getCueReplacementBehavior(format)

    override fun create(format: Format): SubtitleParser {
        val parser = parsers.create(format)
        return if (format.sampleMimeType == MimeTypes.APPLICATION_SUBRIP) Sniffing(parser) else parser
    }

    private inner class Sniffing(private val subRip: SubtitleParser) : SubtitleParser by subRip {
        override fun parse(
            data: ByteArray,
            offset: Int,
            length: Int,
            outputOptions: SubtitleParser.OutputOptions,
            output: Consumer<CuesWithTiming>,
        ) {
            val start = String(data, offset, minOf(length, 200), Charsets.UTF_8).trimStart('\uFEFF', ' ', '\r', '\n')
            val type = when {
                start.startsWith("WEBVTT") -> MimeTypes.TEXT_VTT
                start.startsWith("[Script Info]", ignoreCase = true) -> MimeTypes.TEXT_SSA
                start.startsWith("<?xml") || start.startsWith("<tt") -> MimeTypes.APPLICATION_TTML
                else -> null
            }
            val parser = type?.let { parsers.create(Format.Builder().setSampleMimeType(it).build()) } ?: subRip
            parser.parse(data, offset, length, outputOptions, output)
        }
    }
}
