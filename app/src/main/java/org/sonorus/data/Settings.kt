package org.sonorus.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The handful of switches that belong to *this phone* rather than to the
 * account.
 *
 * Everything the web app also has lives in `users.prefs` on the server, so it
 * follows the user to another device. These two do not: what a download may
 * cost and whether this device is meant to stay offline are facts about the
 * phone in the hand, and a server that is unreachable is exactly when they have
 * to be readable. So they are plain SharedPreferences - no secret, and no
 * request.
 */
class Settings(context: Context) {

    private val prefs = context.getSharedPreferences("sonorus_local", Context.MODE_PRIVATE)

    /** Hold downloads back until the phone is on something not billed by the byte. */
    var wifiOnly: Boolean
        get() = prefs.getBoolean(KEY_WIFI_ONLY, false)
        set(value) = prefs.edit().putBoolean(KEY_WIFI_ONLY, value).apply()

    /**
     * Hold the original back until the phone is on Wi-Fi.
     *
     * A flow, unlike [wifiOnly], because it is read while a track is being
     * opened and drawn in two places at once - see [QualityPolicy], which is
     * where the rule itself lives.
     */
    private val _losslessWifiOnly = MutableStateFlow(prefs.getBoolean(KEY_LOSSLESS_WIFI, false))
    val losslessWifiOnly: StateFlow<Boolean> = _losslessWifiOnly.asStateFlow()

    fun setLosslessWifiOnly(on: Boolean) {
        prefs.edit().putBoolean(KEY_LOSSLESS_WIFI, on).apply()
        _losslessWifiOnly.value = on
    }

    /**
     * This phone is being used without a login, on its downloads alone.
     *
     * Its own flag rather than a mood read off the offline switch: it is the
     * only thing that may let the app past the login form, so it has to be
     * something the user chose and nothing that can be inferred.
     */
    var downloadsOnly: Boolean
        get() = prefs.getBoolean(KEY_DOWNLOADS_ONLY, false)
        set(value) = prefs.edit().putBoolean(KEY_DOWNLOADS_ONLY, value).apply()

    /** The user's own offline switch, the way Spotify has one. */
    var offlineMode: Boolean
        get() = prefs.getBoolean(KEY_OFFLINE, false)
        set(value) = prefs.edit().putBoolean(KEY_OFFLINE, value).apply()

    /**
     * The queue this phone was last playing, as JSON - see
     * `PlayerController.saveQueue`. It belongs here for the same reason as the
     * two above: what is in the queue of *this* device is a fact about the
     * device, the way the web app keeps it in that browser's `localStorage`
     * rather than on the account. Null when there is nothing to come back to.
     */
    var playerQueue: String?
        get() = prefs.getString(KEY_QUEUE, null)
        set(value) = prefs.edit().putString(KEY_QUEUE, value).apply()

    /**
     * How large a streamed song may arrive, and how large a downloaded one may.
     *
     * Two switches rather than one, because they are different questions: a
     * stream spends data every time the song plays, a download spends it once
     * and then costs storage for good. The small copy on the road and the
     * original on the shelf is a perfectly ordinary answer.
     *
     * Both belong here and not in `users.prefs` for the reason the two above do:
     * this is a fact about the phone in the hand, and the moment it has to be
     * readable is exactly the moment the server cannot be asked.
     *
     * Changing the download setting **never touches what is already on the
     * phone**. A song fetched as FLAC stays a FLAC; the setting decides what the
     * next download asks for and nothing else.
     */
    private val _streamQuality =
        MutableStateFlow(Quality.of(prefs.getString(KEY_STREAM_QUALITY, null)))
    private val _downloadQuality =
        MutableStateFlow(Quality.of(prefs.getString(KEY_DOWNLOAD_QUALITY, null)))

    /**
     * Flows rather than plain getters, unlike the switches above: these two are
     * drawn in three places at once - the settings screen, the player's menu and
     * the format indicator under the transport - and a value read once would
     * leave two of them showing yesterday's answer.
     */
    val streamQuality: StateFlow<Quality> = _streamQuality.asStateFlow()
    val downloadQuality: StateFlow<Quality> = _downloadQuality.asStateFlow()

    fun setStreamQuality(value: Quality) {
        prefs.edit().putString(KEY_STREAM_QUALITY, value.wire).apply()
        _streamQuality.value = value
    }

    fun setDownloadQuality(value: Quality) {
        prefs.edit().putString(KEY_DOWNLOAD_QUALITY, value.wire).apply()
        _downloadQuality.value = value
    }

    /** "Lautstärke anpassen", and how loud everything is brought to. */
    private val _levelling = MutableStateFlow(prefs.getBoolean(KEY_LEVELLING, true))
    private val _loudness = MutableStateFlow(LoudnessLevel.of(prefs.getString(KEY_LOUDNESS, null)))
    val levelling: StateFlow<Boolean> = _levelling.asStateFlow()
    val loudness: StateFlow<LoudnessLevel> = _loudness.asStateFlow()

    /** In LUFS, or null while songs play as they are. */
    val loudnessTarget: Double? get() = if (_levelling.value) _loudness.value.target else null

    fun setLevelling(on: Boolean) {
        prefs.edit().putBoolean(KEY_LEVELLING, on).apply()
        _levelling.value = on
    }

    fun setLoudness(value: LoudnessLevel) {
        prefs.edit().putString(KEY_LOUDNESS, value.wire).apply()
        _loudness.value = value
    }

    /** How fast spoken word plays. Music never does. */
    private val _spokenSpeed = MutableStateFlow(prefs.getFloat(KEY_SPOKEN_SPEED, 1f))
    val spokenSpeed: StateFlow<Float> = _spokenSpeed.asStateFlow()

    fun setSpokenSpeed(value: Float) {
        prefs.edit().putFloat(KEY_SPOKEN_SPEED, value).apply()
        _spokenSpeed.value = value
    }

    /** What a film or an episode is downloaded as: `original` or `small` (720p). */
    private val _videoDownloadQuality = MutableStateFlow(
        prefs.getString(KEY_VIDEO_DOWNLOAD_QUALITY, null).takeIf { it == "small" } ?: "original"
    )
    val videoDownloadQuality: StateFlow<String> = _videoDownloadQuality.asStateFlow()

    fun setVideoDownloadQuality(value: String) {
        prefs.edit().putString(KEY_VIDEO_DOWNLOAD_QUALITY, value).apply()
        _videoDownloadQuality.value = value
    }

    /** Films zoomed past their burnt-in black bars; set by pinching the player. */
    var videoFill: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_FILL, false)
        set(value) = prefs.edit().putBoolean(KEY_VIDEO_FILL, value).apply()

    /** `dark`, `light` or `auto`: per device, the way the web keeps it in localStorage. */
    var theme: String
        get() = prefs.getString(KEY_THEME, "dark") ?: "dark"
        set(value) = prefs.edit().putString(KEY_THEME, value).apply()

    /**
     * How a book is set: face, size, leading and margin.
     *
     * On the phone rather than on the account, for the reason the switches
     * above are: what reads comfortably is a fact about the screen in the hand.
     */
    private val _readerStyle = MutableStateFlow(
        ReaderStyle(
            font = ReaderFont.of(prefs.getString(KEY_READER_FONT, null)),
            size = prefs.getInt(KEY_READER_SIZE, ReaderStyle.DEFAULT.size),
            leading = prefs.getFloat(KEY_READER_LEADING, ReaderStyle.DEFAULT.leading),
            margin = prefs.getInt(KEY_READER_MARGIN, ReaderStyle.DEFAULT.margin),
        )
    )
    val readerStyle: StateFlow<ReaderStyle> = _readerStyle.asStateFlow()

    /**
     * How many pages each chapter of a book came to, under the settings they
     * were measured with.
     *
     * One entry per book, and it is replaced rather than added to: a count
     * belongs to a font size and a screen, so the moment either changes the old
     * numbers are numbers of a different book. Keeping them would only fill the
     * file with counts nothing will ask for again.
     */
    fun readerPages(bookId: Int, key: String): List<Int>? {
        val raw = prefs.getString(KEY_READER_PAGES + bookId, null) ?: return null
        val split = raw.indexOf('|')
        if (split <= 0 || raw.substring(0, split) != key) return null
        return raw.substring(split + 1)
            .split(',')
            .mapNotNull { it.toIntOrNull() }
            .takeIf { it.isNotEmpty() }
    }

    fun setReaderPages(bookId: Int, key: String, pages: List<Int>) {
        prefs.edit()
            .putString(KEY_READER_PAGES + bookId, key + "|" + pages.joinToString(","))
            .apply()
    }

    fun setReaderStyle(style: ReaderStyle) {
        prefs.edit()
            .putString(KEY_READER_FONT, style.font.wire)
            .putInt(KEY_READER_SIZE, style.size)
            .putFloat(KEY_READER_LEADING, style.leading)
            .putInt(KEY_READER_MARGIN, style.margin)
            .apply()
        _readerStyle.value = style
    }

    private companion object {
        const val KEY_READER_PAGES = "readerPages:"
        const val KEY_WIFI_ONLY = "wifiOnly"
        const val KEY_LOSSLESS_WIFI = "losslessWifiOnly"
        const val KEY_OFFLINE = "offlineMode"
        const val KEY_DOWNLOADS_ONLY = "downloadsOnly"
        const val KEY_QUEUE = "playerQueue"
        const val KEY_STREAM_QUALITY = "streamQuality"
        const val KEY_DOWNLOAD_QUALITY = "downloadQuality"
        const val KEY_LEVELLING = "levelling"
        const val KEY_LOUDNESS = "loudness"
        const val KEY_SPOKEN_SPEED = "spokenSpeed"
        const val KEY_VIDEO_DOWNLOAD_QUALITY = "videoDownloadQuality"
        const val KEY_VIDEO_FILL = "videoFill"
        const val KEY_READER_FONT = "readerFont"
        const val KEY_READER_SIZE = "readerSize"
        const val KEY_READER_LEADING = "readerLeading"
        const val KEY_READER_MARGIN = "readerMargin"
        const val KEY_THEME = "theme"
    }
}
