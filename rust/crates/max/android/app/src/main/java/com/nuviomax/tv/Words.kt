package com.nuviomax.tv

import android.os.Handler
import android.os.Looper
import android.text.Html
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max

/**
 * Subtitles in any language, and in step with the speech, as `subtitles.rs` does on a computer. Rust translates and
 * listens; this hands it the lines and the sound, and shows what comes back in a view of its own.
 */
@OptIn(UnstableApi::class)
class Words(private val view: PlayerView, private val delays: Delays, private val say: (String) -> Unit) : Player.Listener {
    private class Track(val group: TrackGroup, val index: Int, val format: Format, val file: String, val selected: Boolean)

    /** What is shown in place of the video's own subtitles: a translation, or the lines of a file that was moved. */
    private class Work(val language: String, val name: String, val source: Track, val moved: Boolean)

    /** Shows the translated lines, in the same place and style as the others. */
    val own = SubtitleView(view.context).apply { visibility = View.GONE }
    private var player: Player? = null
    private var files = emptyList<String>()
    private var wanted = ""
    private var translates = false
    private var fits = false
    private var live = false
    private var decided = false
    private var told = false
    private var work: Work? = null
    private var shown = ""
    /** The line that is on in the track that is read ahead: when it began, and what it says. */
    private var line: Pair<Long, String>? = null
    /** Where the lines of an add-on's file belong. */
    private var rate = 1.0
    private var shift = 0.0
    private val clock = Handler(Looper.getMainLooper())
    private val ears = Executors.newSingleThreadExecutor()
    private val draw = object : Runnable {
        override fun run() {
            clock.postDelayed(this, 80)
            show()
        }
    }

    init {
        (view.subtitleView?.parent as? ViewGroup)
            ?.addView(own, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        delays.hears = { from, sound, rate, channels, floating ->
            // A wrong idea of the time would move the subtitles to a wrong place.
            clock.post {
                val near = abs(from - (player?.currentPosition ?: return@post)) < 30_000
                if (near && !ears.isShutdown) ears.execute { hear(from, sound, rate, channels, floating) }
            }
        }
    }

    fun read(request: JSONObject) {
        stop()
        val settings = request.optJSONObject("settings") ?: JSONObject()
        files = request.optJSONArray("subtitles").objects().map { it.optString("url") }
        wanted = request.optString("subtitleLanguage")
        translates = settings.optBoolean("translate")
        fits = settings.optBoolean("fit_subtitles")
        live = request.optBoolean("live")
        decided = false
        rate = 1.0
        shift = 0.0
    }

    fun attach(player: Player) {
        this.player = player
        player.addListener(this)
        if (work != null) clock.post(draw)
    }

    fun detach() {
        clock.removeCallbacks(draw)
        delays.listens = false
        player?.removeListener(this)
        player = null
    }

    fun close() {
        stop()
        ears.shutdown()
    }

    /** The language of the translation that is on. */
    val language get() = work?.takeIf { !it.moved }?.language

    /** The last line that was shown. */
    var last = ""

    // The list

    /** Whether the list offers other languages. */
    val offers get() = !live && tracks().any { it.isWhole }

    /** The name of the translation that is on, if any. */
    val translation get() = work?.takeIf { !it.moved }?.let { "${it.name} · Translated by AI" }

    /** All languages: the code, the name, and what its speakers call it. */
    fun all(): List<Triple<String, String, String>> =
        JSONArray(languages(wanted)).objects().map { Triple(it.getString("code"), it.getString("name"), it.getString("own")) }

    fun isOn(language: String) = work?.let { !it.moved && it.language == language } == true

    /** The viewer chose something else from the list. */
    fun leave() {
        decided = true
        stop()
    }

    fun translate(to: String) {
        decided = true
        start(to)
    }

    // The work

    private fun tracks(): List<Track> = player?.currentTracks?.groups.orEmpty().flatMap { group ->
        (0 until group.length).filter { group.type == C.TRACK_TYPE_TEXT || group.type == C.TRACK_TYPE_AUDIO }.map {
            val format = group.getTrackFormat(it)
            // Media3 puts numbers in front of the name that `PlayerActivity.item` gives a file.
            val file = format.id?.substringAfterLast(':')?.takeIf { id -> id.startsWith(FILE) }?.removePrefix(FILE)?.toIntOrNull()
            Track(group.mediaTrackGroup, it, format, file?.let(files::getOrNull).orEmpty(), group.isTrackSelected(it))
        }
    }

    private val Track.isAudio get() = group.type == C.TRACK_TYPE_AUDIO

    /** Subtitles that are text and hold everything that is said. */
    private val Track.isWhole: Boolean
        get() {
            val name = format.label.orEmpty().lowercase(Locale.ROOT)
            val kinds = listOfNotNull(format.sampleMimeType, format.codecs)
            // The second player shows the video's own subtitles itself and can't hand them over.
            return !isAudio && (file.isNotEmpty() || player !is EnginePlayer) && format.selectionFlags and C.SELECTION_FLAG_FORCED == 0 &&
                PARTS.none { it in name } && PICTURES.none { it in kinds }
        }

    private fun List<Track>.describe() = JSONArray(map {
        JSONObject().put("audio", it.isAudio).put("selected", it.selected).put("whole", it.isWhole)
            .put("language", it.format.language.orEmpty()).put("file", it.file)
    }).toString()

    /** Translates to this language, or to the one that is missing. */
    private fun start(to: String) {
        val tracks = tracks()
        val answer = pick(tracks.describe(), wanted, to).ifEmpty {
            if (to.isNotEmpty()) say("There is nothing here to translate")
            return
        }.let(::JSONObject)
        stop()
        val source = tracks[answer.getInt("track")]
        begin(Work(answer.getString("to"), answer.getString("name"), source, moved = false), source.format.language.orEmpty())
        // The video's own track has to run, ahead of the picture. A file is read by Rust.
        val player = player ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, source.file.isNotEmpty())
            .apply { if (source.file.isEmpty()) addOverride(TrackSelectionOverride(source.group, source.index)) }
            .build()
        delays.ahead = source.file.isEmpty()
    }

    private fun begin(next: Work, from: String) {
        work = next
        told = next.moved
        line = null
        rate = 1.0
        shift = 0.0
        view.subtitleView?.visibility = View.INVISIBLE
        own.visibility = View.VISIBLE
        translate(next.language, from, next.source.file)
        clock.removeCallbacks(draw)
        clock.post(draw)
    }

    private fun stop() {
        clock.removeCallbacks(draw)
        delays.ahead = false
        if (work == null) return
        work = null
        halt()
        shown = ""
        own.setCues(emptyList())
        own.visibility = View.GONE
        view.subtitleView?.visibility = View.VISIBLE
    }

    /** Once a second. */
    fun tend() {
        val player = player ?: return
        if (live || player.playbackState != Player.STATE_READY) return
        if (!decided) {
            decided = true
            if (translates) start("")
        }
        val now = work
        if (now != null) progress().let { state ->
            val share = state.toIntOrNull()
            when {
                share == null && now.moved -> stop()
                share == null -> {
                    stop()
                    say("No ${now.name} subtitles. $state")
                }
                told -> Unit
                share < 99 -> say("Getting ${now.name} subtitles ready: $share%")
                share == 100 -> {
                    told = true
                    say("${now.name} subtitles, translated by AI")
                }
            }
        }
        place()
    }

    /** Moves an add-on's file to where the speech is. */
    private fun place() {
        val track = work?.source ?: tracks().firstOrNull { !it.isAudio && it.selected }
        if (!fits || track == null || track.file.isEmpty()) {
            delays.listens = false
            return
        }
        val language = track.format.language.orEmpty()
        val (newRate, newShift, more) = place(track.file, language).split(' ')
        delays.listens = more == "true"
        val same = newRate.toDouble() == rate && abs(newShift.toDouble() - shift) < 60
        if (same || newRate.toDouble() == 1.0 && abs(newShift.toDouble()) < 250 && work == null) return
        // Media3 forgets the lines before the place the video was opened at, so a moved file is shown from here too.
        if (work == null) begin(Work(language, "", track, moved = true), language)
        rate = newRate.toDouble()
        shift = newShift.toDouble()
        val at = player?.currentPosition ?: return
        say("Subtitles moved by %+.1f s to fit the speech".format((at * rate + shift - at) / 1000))
    }

    private fun show() {
        val player = player ?: return
        val now = work ?: return
        // The delay that the viewer chose. Only here, because it would come twice for a track that is read ahead.
        val at = ((player.currentPosition - delays.words / 1000 - shift) / rate).toLong()
        val text = line(max(0, at))
        if (text == shown) return
        shown = text
        val up = text.contains(ABOVE)
        val plain = Html.fromHtml(text.replace(ABOVE, "").replace("\n", "<br>"), Html.FROM_HTML_MODE_COMPACT)
        if (plain.isNotBlank()) last = plain.toString()
        val cue = Cue.Builder().setText(plain)
        if (up) cue.setLine(0f, Cue.LINE_TYPE_NUMBER)
        own.setCues(if (text.isEmpty() || now !== work) emptyList() else listOf(cue.build()))
    }

    /** A track that is read ahead tells when each line comes and goes. */
    override fun onCues(group: CueGroup) {
        if (work == null) group.cues.mapNotNull { it.text }.joinToString("\n").let { if (it.isNotBlank()) last = it }
        if (work?.source?.file?.isEmpty() != true || !delays.ahead) return
        val at = group.presentationTimeUs / 1000
        line?.let { (start, text) -> if (at > start && at - start < LONGEST) add(start, at, text) }
        val text = group.cues.mapNotNull { it.text?.toString()?.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        line = if (text.isEmpty()) null else at to text
    }

    // Implemented in `media3.rs`.
    private external fun pick(tracks: String, wanted: String, to: String): String
    private external fun languages(wanted: String): String
    private external fun translate(to: String, from: String, url: String)
    private external fun halt()
    private external fun add(start: Long, end: Long, text: String)
    private external fun line(at: Long): String
    private external fun progress(): String
    private external fun hear(from: Long, sound: ByteArray, rate: Int, channels: Int, floating: Boolean)
    private external fun place(url: String, language: String): String

    companion object {
        /** Starts the name of an add-on's file among the tracks. Its number follows. */
        const val FILE = "file"
        private const val ABOVE = "{\\an8}"
        private const val LONGEST = 20_000L
        private val PARTS = listOf("forced", "sign", "song", "commentary")
        private val PICTURES = listOf(MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS)
    }
}
