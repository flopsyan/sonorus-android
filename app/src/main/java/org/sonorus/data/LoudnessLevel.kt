package org.sonorus.data

/** How loud "Lautstärke anpassen" brings every song, in LUFS. The targets are Spotify's. */
enum class LoudnessLevel(val wire: String, val label: String, val target: Double) {
    QUIET("quiet", "Leise", -19.0),
    NORMAL("normal", "Normal", -14.0),
    LOUD("loud", "Laut", -11.0);

    companion object {
        fun of(wire: String?): LoudnessLevel = entries.firstOrNull { it.wire == wire } ?: NORMAL
    }
}
