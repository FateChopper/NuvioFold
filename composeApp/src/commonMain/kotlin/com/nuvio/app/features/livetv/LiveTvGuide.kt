package com.nuvio.app.features.livetv

/*
 * The programme guide, adapted from NuvioMobile-Reshaped (GPL-3.0), features/reshaped/livetv/LiveTvEpg.kt:
 * https://github.com/DavidVamaiotu/NuvioMobile-Reshaped
 */

/** What is on, from about now to [LiveTvGuideAheadMs] ahead. */
internal class LiveTvGuide(
    /** By guide id in lower case, in time order. */
    private val programmes: Map<String, List<LiveTvProgramme>> = emptyMap(),
    /** Guide ids by [guideName], for channels whose playlist gives no usable id. */
    private val idsByName: Map<String, String> = emptyMap(),
) {
    val isEmpty: Boolean get() = programmes.isEmpty()

    fun programmesFor(channel: LiveTvChannel): List<LiveTvProgramme> =
        channel.guideId?.let { programmes[it.lowercase()] }
            ?: idsByName[guideName(channel.name)]?.let(programmes::get)
            ?: emptyList()

    fun nowOn(channel: LiveTvChannel, nowMs: Long): LiveTvProgramme? =
        programmesFor(channel).firstOrNull { it.isOn(nowMs) }

    fun nextOn(channel: LiveTvChannel, nowMs: Long): LiveTvProgramme? =
        programmesFor(channel).firstOrNull { it.startMs > nowMs }

    /** This guide, with [other] filling in the channels it lacks. */
    operator fun plus(other: LiveTvGuide): LiveTvGuide =
        LiveTvGuide(other.programmes + programmes, other.idsByName + idsByName)

    /** Writes this guide, read for [channels] at [readAtMs], as lines for [savedLiveTvGuide]. */
    fun save(channels: List<LiveTvChannel>, readAtMs: Long, write: (String) -> Unit) {
        write("$SavedGuideVersion\t$readAtMs\t${guideNeedsOf(channels)}")
        idsByName.forEach { (name, id) -> write("n\t$name\t${id.onOneLine()}") }
        programmes.forEach { (id, list) ->
            write("c\t${id.onOneLine()}")
            list.forEach { write("${it.startMs}\t${it.endMs}\t${it.title.onOneLine()}") }
        }
    }
}

private const val SavedGuideVersion = "1"

private fun String.onOneLine(): String = if (none { it == '\t' || it == '\n' || it == '\r' }) this else map { if (it.isWhitespace()) ' ' else it }.joinToString("")

/** Changes when [channels] need other parts of a guide. */
private fun guideNeedsOf(channels: List<LiveTvChannel>): Int = channels.fold(1) { hash, it -> 31 * (31 * hash + it.guideId.hashCode()) + it.name.hashCode() }

/** The guide saved in [lines], or null when they are not one that was read for [channels]. */
internal fun savedLiveTvGuide(lines: Sequence<String>, channels: List<LiveTvChannel>): SavedLiveTvGuide? {
    val programmes = HashMap<String, MutableList<LiveTvProgramme>>()
    val idsByName = HashMap<String, String>()
    var readAtMs: Long? = null
    var current: MutableList<LiveTvProgramme>? = null
    for (line in lines) {
        val parts = line.split('\t')
        when {
            readAtMs == null -> {
                if (parts.size != 3 || parts[0] != SavedGuideVersion || parts[2] != guideNeedsOf(channels).toString()) return null
                readAtMs = parts[1].toLongOrNull() ?: return null
            }
            parts[0] == "n" && parts.size == 3 -> idsByName[parts[1]] = parts[2]
            parts[0] == "c" && parts.size == 2 -> current = programmes.getOrPut(parts[1]) { ArrayList() }
            parts.size == 3 -> current?.add(LiveTvProgramme(parts[2], parts[0].toLongOrNull() ?: return null, parts[1].toLongOrNull() ?: return null))
            else -> return null
        }
    }
    return readAtMs?.let { SavedLiveTvGuide(LiveTvGuide(programmes, idsByName), it) }
}

internal const val LiveTvGuideAheadMs = 24L * 60 * 60 * 1000

/** Programmes kept in all, shared out over the channels: a big list gets fewer hours per channel. */
private const val MaxProgrammes = 80_000

/** Collects what [channels] need while a guide file is read from top to bottom. */
internal class LiveTvGuideBuilder(channels: List<LiveTvChannel>, private val nowMs: Long) {
    private val wantedIds = channels.mapNotNullTo(HashSet()) { it.guideId?.lowercase() }
    private val wantedNames = channels.mapTo(HashSet()) { guideName(it.name) }
    private val perChannel = (MaxProgrammes / channels.size.coerceAtLeast(1)).coerceIn(4, 48)
    private val idsByName = HashMap<String, String>()
    private val matchedByName = HashSet<String>()
    private val programmes = HashMap<String, MutableList<LiveTvProgramme>>()

    /** A `<channel>` of the guide. These come before the programmes. */
    fun channel(id: String, displayName: String) {
        val name = guideName(displayName)
        if (name.isEmpty() || name !in wantedNames || name in idsByName) return
        idsByName[name] = id.lowercase()
        matchedByName += id.lowercase()
    }

    fun wants(id: String): Boolean = id.lowercase().let { it in wantedIds || it in matchedByName }

    fun programme(id: String, title: String, startMs: Long, endMs: Long) {
        if (endMs <= startMs || endMs <= nowMs || startMs >= nowMs + LiveTvGuideAheadMs) return
        val list = programmes.getOrPut(id.lowercase()) { ArrayList() }
        if (list.size >= perChannel) {
            // Guides are usually in time order; if not, the earliest programmes stay.
            val latest = list.maxBy { it.startMs }
            if (latest.startMs <= startMs) return
            list.remove(latest)
        }
        list += LiveTvProgramme(title, startMs, endMs)
    }

    fun build() = LiveTvGuide(programmes.mapValues { (_, list) -> list.sortedBy { it.startMs } }, idsByName)
}

/** A channel name without case, spacing, punctuation or a quality mark, so "BBC One HD" finds "BBC One". */
internal fun guideName(name: String): String = name.lowercase()
    .replace(QualityMark, " ")
    .filter(Char::isLetterOrDigit)

private val QualityMark = Regex("""\b(sd|hd|fhd|uhd|4k|hevc|h265|1080p|720p)\b""")

/** An XMLTV time such as `20261224203000 +0100`, in UTC when it names no zone. Null when it is not one. */
internal fun parseGuideTime(value: String): Long? {
    val text = value.trim()
    val digits = text.takeWhile(Char::isDigit).takeIf { it.length == 12 || it.length == 14 } ?: return null
    fun part(from: Int, to: Int) = digits.substring(from, to).toInt()
    val month = part(4, 6)
    val day = part(6, 8)
    if (month !in 1..12 || day !in 1..31) return null
    val seconds = if (digits.length == 14) part(12, 14) else 0
    val local = daysSinceEpoch(part(0, 4), month, day) * 86_400L + part(8, 10) * 3_600L + part(10, 12) * 60L + seconds
    return (local - zoneOffsetSeconds(text.drop(digits.length).trim())) * 1_000L
}

private fun zoneOffsetSeconds(zone: String): Long {
    val digits = zone.drop(1).filter(Char::isDigit)
    if (digits.length != 4) return 0
    val seconds = digits.take(2).toLong() * 3_600 + digits.drop(2).toLong() * 60
    return if (zone.startsWith('-')) -seconds else seconds
}

/** Days from 1970-01-01 in the Gregorian calendar (Howard Hinnant's days_from_civil). */
private fun daysSinceEpoch(year: Int, month: Int, day: Int): Long {
    val shifted = if (month <= 2) year - 1 else year
    val era = shifted.floorDiv(400)
    val yearOfEra = shifted - era * 400
    val dayOfYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
    val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
    return era * 146_097L + dayOfEra - 719_468L
}
