package com.nuviomax.tv

import android.os.Handler
import android.os.Looper
import kotlin.concurrent.thread

/** What the words of the subtitles mean. `dictionary.rs` does the work. */
class Dictionary {
    /** A row of the panel. OK looks up [word], if there is one. */
    class Line(val text: String, val value: String, val word: String)

    private val main = Handler(Looper.getMainLooper())
    /** The word that was looked up last. */
    var word = ""
        private set

    /** The meaning that was asked for, or null until it is there. */
    var found: List<Line>? = null
        private set
    /** The video waits only for this. */
    var waits = false

    /** The words of the last line, each once. */
    var words = emptyList<String>()
        private set

    /** Takes the line that was shown last. */
    fun open(shown: String) {
        word = ""
        words = split(shown).lines().filter { it.isNotEmpty() }
    }

    fun look(next: String, language: String, then: () -> Unit) {
        word = next
        found = null
        thread(name = "Dictionary") {
            val rows = meanings(next, language).lines().map { it.split('\t') }.filter { it.size == 3 }.map { Line(it[0], it[1], it[2]) }
            main.post {
                if (word != next) return@post
                found = rows
                then()
            }
        }
    }

    // Implemented in `media3.rs`.
    private external fun split(line: String): String
    private external fun meanings(word: String, language: String): String
}
