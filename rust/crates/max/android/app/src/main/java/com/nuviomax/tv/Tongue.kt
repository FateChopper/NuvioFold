package com.nuviomax.tv

/** The app's own language for the screens written in Kotlin. `tongues.rs` has the words. */
object Tongue {
    /** A line of the app in its language, or as it is when there are no words for it. */
    fun say(text: String): String {
        if (text.isEmpty()) return text
        // Android can bring a screen back before the rest of the app is there.
        return try {
            own(text)
        } catch (_: UnsatisfiedLinkError) {
            text
        }
    }

    private external fun own(text: String): String
}
