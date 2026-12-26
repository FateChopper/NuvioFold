package com.nuviomax.tv

import android.graphics.Color
import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.DefaultTrackNameProvider
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.nuviomax.tv.motion.Motion
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

fun JSONArray?.objects(): List<JSONObject> = (0 until (this?.length() ?: 0)).map { this!!.getJSONObject(it) }

/** Everything that can be chosen while a video plays, as the lines of the panels. */
@OptIn(UnstableApi::class)
class Choices(private val view: PlayerView, private val delays: Delays, private val words: Words, private val change: (String, Any) -> Unit) {
    class Chapter(val title: String, val start: Long, val kind: String)

    private val dictionary = Dictionary()
    private var settings = JSONObject()
    private var lists = JSONObject()
    private var night: DynamicsProcessing? = null
    var player: Player? = null
    var episodes = emptyList<JSONObject>()
        private set
    var chapters = emptyList<Chapter>()
    var speed = 1f
        private set
    /** When to pause, by [SystemClock.elapsedRealtime]. 0 is never, -1 is when this ends. */
    private var sleep = 0L
    /** Where the subtitles that came by themselves go again. 0 when there are none. */
    private var missedUntil = 0L
    var frames = 0
    var upscaled = false
    internal var motion: Motion? = null

    fun read(request: JSONObject) {
        settings = request.optJSONObject("settings") ?: JSONObject()
        lists = request.optJSONObject("lists") ?: JSONObject()
        episodes = request.optJSONArray("episodes").objects()
        chapters = emptyList()
        words.last = ""
        dictionary.waits = false
        speed = 1f
        frames = 0
        missedUntil = 0
        delays.sound = 0
        delays.words = 0
        delays.evenVolume = flag("even_volume")
        val left = request.optLong("sleep")
        sleep = if (left > 0) SystemClock.elapsedRealtime() + left * 1000 else left
        view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    fun flag(name: String) = settings.optBoolean(name)

    fun number(name: String, other: Int) = settings.optInt(name, other)

    /** The others play at this speed. Smaller differences only bring this player back to them. */
    fun keptUp(at: Float) {
        SPEEDS.firstOrNull { abs(it - at) < 0.01f }?.let { speed = it }
    }

    /** It sleeps when this video is over. */
    val sleepsAtEnd get() = sleep < 0

    /** Whether it is time to sleep. It says so once. */
    fun sleeps(): Boolean {
        if (sleep <= 0 || SystemClock.elapsedRealtime() < sleep) return false
        sleep = 0
        change("sleep", 0)
        return true
    }

    /** Shows what is said to someone who went back to hear it again. As in words.rs. */
    fun went(from: Long, to: Long) {
        val player = player ?: return
        if (missedUntil > 0 && to < from) {
            missedUntil = max(missedUntil, from)
            return
        }
        if (!flag("rewind_subtitles") || from - to !in MISSED || to < 1000) return
        if (words.translation != null || player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)) return
        val words = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { group ->
            (0 until group.length)
                .filter { group.isTrackSupported(it) && group.getTrackFormat(it).selectionFlags and C.SELECTION_FLAG_FORCED == 0 }
                .map { group.mediaTrackGroup to it }
        }
        val wanted = player.trackSelectionParameters.preferredTextLanguages + listOfNotNull(player.playing(C.TRACK_TYPE_AUDIO)?.language)
        val track = wanted.firstNotNullOfOrNull { language ->
            words.firstOrNull { (group, index) -> group.getFormat(index).language?.substringBefore('-') == Util.normalizeLanguageCode(language)?.substringBefore('-') }
        } ?: words.firstOrNull() ?: return
        select(player, C.TRACK_TYPE_TEXT, track)
        missedUntil = from
    }

    /** Hides them once the viewer is back where they were. */
    fun caughtUp(position: Long) {
        if (missedUntil == 0L || position < missedUntil) return
        missedUntil = 0
        player?.let { select(it, C.TRACK_TYPE_TEXT, null) }
    }

    /** Subtitles as the viewer likes them, above the controls when those are up. */
    fun style(raised: Boolean) {
        listOfNotNull(view.subtitleView, words.own).forEach { style(it, raised) }
    }

    /** Lines would lie under the words of the pause scene, so they leave as it comes. */
    fun fade(scene: Float) {
        for (words in listOfNotNull(view.subtitleView, words.own)) {
            if (words.alpha != 1 - scene) words.alpha = 1 - scene
        }
    }

    private fun style(words: SubtitleView, raised: Boolean) {
        val dark = flag("subtitle_box")
        words.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * number("subtitle_size", 100) / 100)
        words.setStyle(
            CaptionStyleCompat(
                colour(settings.optString("subtitle_colour")),
                if (dark) 0xB0000000.toInt() else Color.TRANSPARENT,
                Color.TRANSPARENT,
                if (dark) CaptionStyleCompat.EDGE_TYPE_NONE else CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                Color.BLACK,
                null,
            )
        )
        val lift = number("subtitle_lift", 0) / 100f
        words.setBottomPaddingFraction(max(SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION + lift, if (raised) 0.27f else 0f))
    }

    private fun colour(name: String): Int =
        lists.optJSONArray("colours").objects().firstOrNull { it.optString("name") == name }?.let { Color.parseColor(it.getString("colour")) } ?: Color.WHITE

    /** Lifts quiet voices and holds loud scenes back, with the TV's own sound effects. */
    fun listen(session: Int) {
        night?.release()
        night = null
        delays.nightMode = flag("night_mode")
        if (!flag("night_mode") || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        night = try {
            val band = DynamicsProcessing.MbcBand(true, 20_000f, 8f, 260f, 5f, -24f, 6f, -90f, 1f, 0f, 10f)
            val config = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION, 2, false, 0, true, 1, false, 0, true)
                .setMbcAllChannelsTo(DynamicsProcessing.Mbc(true, true, 1).apply { setBand(0, band) })
                .setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f))
                .build()
            DynamicsProcessing(0, session, config).apply { enabled = true }
        } catch (error: RuntimeException) {
            // Not every TV lets apps change the sound.
            Log.w("NightMode", "Not available here", error)
            null
        }
    }

    fun release() {
        night?.release()
        night = null
        player = null
    }

    fun rows(panel: Panel, controls: Controls, stage: Stage, play: (Int) -> Unit): List<Row> {
        val player = player ?: return emptyList()
        return when (panel) {
            Panel.Audio -> tracks(player, C.TRACK_TYPE_AUDIO, controls)
            Panel.Subtitles -> {
                val translation = words.translation
                val off = translation == null && !player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)
                listOf(Row("Off", chosen = off) { choose(player, C.TRACK_TYPE_TEXT, null, controls) }) +
                    tracks(player, C.TRACK_TYPE_TEXT, controls) +
                    listOfNotNull(
                        translation?.let { Row(it, chosen = true) { controls.close() } },
                        Row("Another language", "By AI") { controls.open(Panel.Languages) }.takeIf { words.offers },
                        Row("Look up a word") {
                            dictionary.open(words.last)
                            // A party goes on without the one who looks something up.
                            if (controls.party.isEmpty() && player.playWhenReady) {
                                stage.toggle()
                                dictionary.waits = true
                            }
                            controls.open(Panel.Look)
                        }.takeIf { words.last.isNotEmpty() },
                    )
            }
            Panel.Languages -> words.all().map { (code, name, own) ->
                Row(name, own.takeIf { it != name }.orEmpty(), words.isOn(code)) {
                    words.translate(code)
                    controls.dismiss()
                }
            }
            Panel.Look -> dictionary.words.map { word -> Row(word, chosen = word == dictionary.word) { look(word, player, controls) } }
            Panel.Meaning -> dictionary.found?.map { line ->
                Row(line.text, line.value, press = { look(line.word, player, controls) }.takeIf { line.word.isNotEmpty() })
            }?.ifEmpty { listOf(Row("The dictionary doesn't have this word", "")) } ?: listOf(Row("Searching…", ""))
            Panel.Speed -> SPEEDS.map { value ->
                Row("${value.toString().removeSuffix(".0")}×", chosen = abs(value - speed) < 0.01f) {
                    if (stage.hurry(value)) speed = value
                    controls.close()
                }
            }
            Panel.Episodes -> episodes.mapIndexed { index, episode ->
                val here = episode.optBoolean("here")
                Row(episode.optString("title"), episode.optString("value"), here) { if (here) controls.close() else play(index) }
            }
            Panel.Chapters -> {
                val now = chapters.indexOfLast { it.start <= player.currentPosition + 200 }
                chapters.mapIndexed { index, chapter ->
                    Row(chapter.title.ifEmpty { "Chapter ${index + 1}" }, Controls.time(chapter.start), index == now) {
                        stage.seek(chapter.start)
                        controls.dismiss()
                    }
                }
            }
            Panel.Info -> facts(player).map { (name, value) -> Row(name, value) }
            Panel.Still -> listOf(Row("Yes, play the next episode") { stage.next() }, Row("No, stop here") { stage.leave() })
            Panel.More -> more(controls, player, stage)
            Panel.Party -> stage.people().map { line ->
                val title = line.optString("title")
                val press = {
                    change("party", title)
                    if (!line.optBoolean("stay")) controls.dismiss()
                }
                Row(title, line.optString("value"), press = press.takeIf { line.optBoolean("press") })
            }
        }
    }

    private fun look(word: String, player: ExoPlayer, controls: Controls) {
        val track = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
        val spoken = track?.let { group -> (0 until group.length).firstOrNull(group::isTrackSelected)?.let { group.getTrackFormat(it).language } }
        dictionary.look(word, words.language ?: spoken.orEmpty(), controls::refresh)
        controls.open(Panel.Meaning)
    }

    /** Whether the video waited only for the meaning of a word. */
    fun answered() = dictionary.waits.also { dictionary.waits = false }

    private fun Row(title: String, value: String = "", chosen: Boolean = false, press: () -> Unit) = Row(title, value, chosen, null, press)

    private fun tracks(player: Player, type: Int, controls: Controls): List<Row> {
        val names = DefaultTrackNameProvider(view.resources)
        return player.currentTracks.groups.filter { it.type == type }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { index ->
                val format = group.getTrackFormat(index)
                val language = format.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).displayLanguage }
                val title = format.label?.takeIf { it.isNotBlank() }
                val name = listOfNotNull(language, title.takeIf { it != language }).joinToString(" · ").ifEmpty { names.getTrackName(format) }
                val channels = when (format.channelCount) {
                    1 -> "Mono"
                    2 -> "Stereo"
                    6 -> "5.1"
                    8 -> "7.1"
                    else -> ""
                }
                // A track that is only read for its translation isn't what the viewer sees.
                val here = group.isTrackSelected(index) && (type != C.TRACK_TYPE_TEXT || words.translation == null)
                Row(name, channels, here) { choose(player, type, group.mediaTrackGroup to index, controls) }
            }
        }
    }

    private fun choose(player: Player, type: Int, track: Pair<TrackGroup, Int>?, controls: Controls) {
        if (type == C.TRACK_TYPE_TEXT) {
            missedUntil = 0
            words.leave()
        }
        select(player, type, track)
        controls.close()
    }

    private fun select(player: Player, type: Int, track: Pair<TrackGroup, Int>?) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, track == null)
            .clearOverridesOfType(type)
            .apply { track?.let { (group, index) -> addOverride(TrackSelectionOverride(group, index)) } }
            .build()
    }

    private fun more(controls: Controls, player: Player, stage: Stage): List<Row> {
        val pictures = listOf(AspectRatioFrameLayout.RESIZE_MODE_FIT to "Fit", AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Fill the screen", AspectRatioFrameLayout.RESIZE_MODE_FILL to "Stretch")
        fun onOff(on: Boolean) = if (on) "On" else "Off"
        fun later(microseconds: Long) = if (microseconds == 0L) "None" else "%+.2f s".format(microseconds / 1e6)
        fun <T> next(all: List<T>, now: T, forward: Boolean): T {
            val at = all.indexOf(now).coerceAtLeast(0)
            return all[Math.floorMod(at + if (forward) 1 else -1, all.size)]
        }
        fun keep(name: String, value: Any) {
            settings.put(name, value)
            change(name, value)
            style(true)
        }
        fun numbers(name: String) = lists.optJSONArray(name).let { list -> (0 until (list?.length() ?: 0)).map { list!!.getInt(it) } }
        val sleeps = listOf(0L, 15, 30, 45, 60, 90, 120, -1)
        val left = if (sleep > 0) (sleep - SystemClock.elapsedRealtime() + 59_999) / 60_000 else sleep
        return listOfNotNull(
            Row("Sleep timer", when (left) {
                0L -> "Off"
                -1L -> "When this ends"
                1L -> "In 1 minute"
                else -> "In $left minutes"
            }, step = { forward ->
                val minutes = next(sleeps, sleeps.firstOrNull { left <= 0 && it == left || left > 0 && it >= left } ?: 120, forward)
                sleep = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60_000 else minutes
                change("sleep", if (minutes > 0) minutes * 60 else minutes)
            }),
            Row("Picture", pictures.first { it.first == view.resizeMode }.second, step = { forward ->
                view.resizeMode = next(pictures.map { it.first }, view.resizeMode, forward)
            }),
            lists.optJSONArray("motion").objects().takeIf { it.isNotEmpty() }?.let { all ->
                val now = all.firstOrNull { it.optBoolean("on") == flag("smooth_motion") && it.optInt("rate") == number("motion_rate", 0) } ?: all.last()
                Row("Smooth motion", now.optString("name"), step = { forward ->
                    val chosen = next(all, now, forward)
                    keep("smooth_motion", chosen.optBoolean("on"))
                    // The player looks at both once this one changes.
                    keep("motion_rate", chosen.optInt("rate"))
                })
            },
            Row("Subtitle size", "${number("subtitle_size", 100)}%", step = { keep("subtitle_size", next(numbers("sizes"), number("subtitle_size", 100), it)) }),
            Row("Subtitle colour", settings.optString("subtitle_colour"), step = { forward ->
                keep("subtitle_colour", next(lists.optJSONArray("colours").objects().map { it.getString("name") }, settings.optString("subtitle_colour"), forward))
            }),
            Row("Subtitle background", onOff(flag("subtitle_box")), step = { keep("subtitle_box", !flag("subtitle_box")) }),
            Row("Subtitle position", number("subtitle_lift", 0).let { if (it == 0) "At the bottom" else "$it% higher" }, step = {
                keep("subtitle_lift", next(numbers("lifts"), number("subtitle_lift", 0), it))
            }),
            Row("Subtitle delay", later(delays.words), step = { delays.words = (delays.words + if (it) 100_000 else -100_000).coerceIn(-60_000_000, 60_000_000) }),
            Row("Audio delay", later(delays.sound), step = { delays.sound = (delays.sound + if (it) 50_000 else -50_000).coerceIn(-10_000_000, 10_000_000) }),
            Row("Volume normalization", onOff(flag("even_volume")), step = {
                keep("even_volume", !flag("even_volume"))
                delays.evenVolume = flag("even_volume")
            }),
            Row("Night mode", onOff(flag("night_mode")), step = {
                keep("night_mode", !flag("night_mode"))
                listen(player.audioSessionId)
            }).takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.P },
            stage.company?.let { Row("Watch together", it) { controls.open(Panel.Party) } },
            Row("Chapters", "${chapters.size}") { controls.open(Panel.Chapters) }.takeIf { chapters.size > 1 },
            Row("About this video") { controls.open(Panel.Info) },
            stage.outside?.let { open ->
                Row("Open in another player") {
                    controls.close()
                    if (!open()) controls.say("This TV has no other app that plays videos")
                }
            },
        )
    }

    /** The same wishes as [style], [Delays] and the volume, in the words of the second player. */
    fun tuning(raised: Boolean): Map<String, String> {
        val dark = flag("subtitle_box")
        return mapOf(
            "sub-scale" to "%.2f".format(Locale.ROOT, number("subtitle_size", 100) / 100f),
            "sub-color" to "#%08X".format(colour(settings.optString("subtitle_colour"))),
            "sub-back-color" to if (dark) "#B0000000" else "#00000000",
            "sub-border-style" to if (dark) "background-box" else "outline-and-shadow",
            "sub-pos" to "${100 - max(number("subtitle_lift", 0).coerceAtMost(60), if (raised) 20 else 0)}",
            // Another view shows the lines that were translated or moved.
            "sub-visibility" to if (view.subtitleView?.visibility == View.VISIBLE) "yes" else "no",
            "sub-delay" to "%.3f".format(Locale.ROOT, delays.words / 1e6),
            "audio-delay" to "%.3f".format(Locale.ROOT, delays.sound / 1e6),
            "af" to if (delays.evenVolume) EVEN_VOLUME else "",
        )
    }

    private fun Player.playing(type: Int): Format? = when {
        this is ExoPlayer && type == C.TRACK_TYPE_VIDEO -> videoFormat
        this is ExoPlayer -> audioFormat
        else -> currentTracks.groups.firstOrNull { it.type == type && it.isSelected }?.getTrackFormat(0)
    }

    private fun facts(player: Player): List<Pair<String, String>> {
        val picture = player.playing(C.TRACK_TYPE_VIDEO)
        val sound = player.playing(C.TRACK_TYPE_AUDIO)
        fun kind(type: String?) = type?.substringAfter('/')?.removePrefix("x-")?.uppercase(Locale.ROOT)
        return listOfNotNull(
            picture?.takeIf { it.width > 0 }?.let { "Picture" to "${it.width} × ${it.height}" },
            view.display?.mode?.let { "TV" to "${it.physicalWidth} × ${it.physicalHeight}, ${"%.0f".format(it.refreshRate)} Hz" },
            picture?.takeIf { it.frameRate > 0 }?.let { "Frames" to "%.2f per second".format(it.frameRate) },
            picture?.let {
                "Colours" to when (it.colorInfo?.colorTransfer) {
                    C.COLOR_TRANSFER_ST2084 -> "HDR10"
                    C.COLOR_TRANSFER_HLG -> "HLG"
                    else -> "Standard"
                }
            },
            kind(picture?.sampleMimeType)?.let { "Video format" to it },
            picture?.takeIf { it.bitrate > 0 }?.let { "Video data" to "%.1f Mbit/s".format(it.bitrate / 1e6) },
            motion?.takeIf { it.on }?.let {
                "Motion" to if (it.filled > 0f) "Filled in, up to ${"%.0f".format(it.filled)} pictures a second" else "This TV can't fill in pictures here"
            },
            "AI upscaling" to if (upscaled) "On" else "Off",
            kind(sound?.sampleMimeType)?.let { "Sound format" to it },
            sound?.takeIf { it.channelCount > 0 }?.let { "Sound channels" to "${it.channelCount}" },
            "Loaded ahead" to "${(player.totalBufferedDuration / 1000)} seconds",
            "Frames left out" to "${(player as? EnginePlayer)?.droppedFrames ?: frames}",
            ("Player" to "The second one, for what this TV can't decode").takeIf { player is EnginePlayer },
        )
    }

    private companion object {
        /** As in [LoudnessLeveler], and as on computers: at most 12 dB louder, and room noise stays. */
        const val EVEN_VOLUME = "lavfi=[dynaudnorm=f=250:g=11:r=0.12:p=0.89:m=4:t=0.004]"

        /** Going back this many milliseconds means that something was missed. */
        val MISSED = 4_000L..120_000L
        val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    }
}
