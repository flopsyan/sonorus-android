package org.sonorus.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.concurrent.ConcurrentHashMap

/**
 * Where the app is pointed and who it logs in as.
 *
 * Sonorus authenticates with a signed, stateless session cookie handed out by a
 * plain form POST to `/login` - the same one the browser uses. Two things
 * follow from that, and both are handled here:
 *
 *  - The cookie is good for 30 days (`MAX_AGE_MS` in `src/lib/auth.js`), so it
 *    is worth persisting rather than logging in on every cold start.
 *  - It *will* eventually expire, and a password change invalidates it early,
 *    because the signature binds the password hash. So the credentials are kept
 *    too and [SonorusApi] logs in again by itself when a call comes back 401.
 *    Without that the app would simply stop working one day.
 *
 * The credentials and the cookie are the two secrets here, so both live in
 * EncryptedSharedPreferences rather than plain ones.
 */
class Session(context: Context) {

    private val prefs: SharedPreferences = run {
        val key = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        fun open() = EncryptedSharedPreferences.create(
            context,
            FILE,
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
        try {
            open()
        } catch (error: Exception) {
            // A file carried over from another phone without its keystore key cannot be read: start logged out, not crashed.
            context.deleteSharedPreferences(FILE)
            open()
        }
    }

    // EncryptedSharedPreferences decrypts on every read, and the server address is read for every
    // queued song and every cover: 12,000 reads were 0.6 s of main thread per tap.
    private val known = ConcurrentHashMap<String, String>()

    private fun read(key: String): String = known.getOrPut(key) { prefs.getString(key, "") ?: "" }

    private fun write(key: String, value: String) {
        known[key] = value
        prefs.edit().putString(key, value).apply()
    }

    /** Base URL without a trailing slash, e.g. `https://musik.example.com`. */
    var serverUrl: String
        get() = read(KEY_SERVER)
        private set(value) = write(KEY_SERVER, value.trimEnd('/'))

    var username: String
        get() = read(KEY_USER)
        private set(value) = write(KEY_USER, value)

    var password: String
        get() = read(KEY_PASS)
        private set(value) = write(KEY_PASS, value)

    val isConfigured: Boolean get() = serverUrl.isNotEmpty() && username.isNotEmpty()

    fun store(server: String, user: String, pass: String) {
        serverUrl = server
        username = user
        password = pass
    }

    fun clear() {
        cookieJar.forget()
        known.clear()
        prefs.edit().clear().apply()
    }

    val cookieJar = SessionCookieJar()

    /**
     * Keeps exactly the one cookie Sonorus sets. A general cookie store would
     * be more than this needs - the server issues `sonorus-session` and nothing
     * else, and it is the only thing worth surviving a restart.
     */
    inner class SessionCookieJar : CookieJar {
        private var cookie: Cookie? = null

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            for (c in cookies) {
                if (c.name != COOKIE_NAME) continue
                // Logging out clears the cookie by sending an empty value.
                if (c.value.isEmpty()) forget() else remember(c)
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            listOfNotNull(cookie ?: restore(url))

        private fun remember(c: Cookie) {
            cookie = c
            prefs.edit().putString(KEY_COOKIE, c.value).apply()
        }

        private fun restore(url: HttpUrl): Cookie? {
            val value = prefs.getString(KEY_COOKIE, "").orEmpty()
            if (value.isEmpty()) return null
            return Cookie.Builder()
                .name(COOKIE_NAME)
                .value(value)
                .domain(url.host)
                .path("/")
                .build()
                .also { cookie = it }
        }

        /** Forces the next call to log in again. */
        fun forget() {
            cookie = null
            prefs.edit().remove(KEY_COOKIE).apply()
        }

        val hasCookie: Boolean
            get() = cookie != null || prefs.getString(KEY_COOKIE, "").orEmpty().isNotEmpty()

        /** The session as it stands, so a failed call can tell whether someone has logged in since. */
        val value: String
            get() = cookie?.value ?: prefs.getString(KEY_COOKIE, "").orEmpty()

        fun isSession(c: Cookie): Boolean = c.name == COOKIE_NAME && c.value.isNotEmpty()
    }

    private companion object {
        const val FILE = "sonorus_session"
        const val COOKIE_NAME = "sonorus-session"
        const val KEY_SERVER = "server"
        const val KEY_USER = "user"
        const val KEY_PASS = "pass"
        const val KEY_COOKIE = "cookie"
    }
}
