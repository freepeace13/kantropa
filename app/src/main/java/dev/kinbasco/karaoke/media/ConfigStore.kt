package dev.kinbasco.karaoke.media

import android.util.Log
import dev.kinbasco.karaoke.domain.RESOLVE_ERROR
import dev.kinbasco.karaoke.domain.SettingsSource
import dev.kinbasco.karaoke.domain.YouTubeConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/** YouTube answered, but not with something the app can use. Other [IOException]s mean no answer at all. */
class RefusedException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** [validAt]: when GitHub last gave a file that passed validation since the app started, on the store's clock. */
data class ConfigStatus(val source: SettingsSource, val validAt: Long?, val checking: Boolean)

/**
 * The YouTube settings in use: the highest revision of the built-in, saved and published copies
 * (remote YouTube config spec). There is always one, so nothing waits for a check except a retry.
 * [now] is a clock in ms that never goes back; [download] is blocking and gets the published file.
 */
class ConfigStore(
    builtIn: String,
    private val savedFile: File,
    private val now: () -> Long,
    private val waitMs: Long = 6000,
    private val download: () -> String = { httpGet(ADDRESS) },
) {
    private val _config: MutableStateFlow<YouTubeConfig>
    private val _status: MutableStateFlow<ConfigStatus>

    init {
        val own = YouTubeConfig.parse(builtIn)
        val saved = readSaved()?.takeIf { it.revision > own.revision }
        _config = MutableStateFlow(saved ?: own)
        val source = if (saved != null) SettingsSource.SAVED else SettingsSource.BUILT_IN
        _status = MutableStateFlow(ConfigStatus(source, validAt = null, checking = false))
    }

    val config: StateFlow<YouTubeConfig> = _config
    val status: StateFlow<ConfigStatus> = _status

    /** Checks run here, not in the caller: a blocked connection can't be cancelled, only left behind. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any() // guards [running] and [failureCheckAt]; never held during a check
    internal var running: Job? = null
        private set
    private var failureCheckAt: Long? = null
    @Volatile private var answeredAt: Long? = null

    /** When the app starts. */
    fun check() { startCheck { true } }

    /** When a room starts, or the app comes to the front with no room open: only if GitHub hasn't answered in the last hour. */
    fun checkIfOld() { startCheck { isOver(answeredAt, ROOM_CHECK_MS) } }

    /**
     * Runs [block] with the current settings. If YouTube refuses, checks for a newer file, and runs it once more
     * if one arrives or arrived meanwhile. Waits [waitMs] at most; a later file is for the next song or search.
     */
    suspend fun <T> retrying(block: suspend (YouTubeConfig) -> T): T {
        val used = config.value
        try {
            return block(used)
        } catch (e: IOException) {
            if (!e.isRefusal()) throw e
            if (config.value.revision == used.revision) {
                val check = startCheck { isOver(failureCheckAt, FAILURE_CHECK_MS).also { if (it) failureCheckAt = now() } }
                withTimeoutOrNull(waitMs) { check?.join() }
            }
            val newer = config.value
            if (newer.revision == used.revision) throw e
            Log.i(TAG, "retrying with revision ${newer.revision}")
            return block(newer)
        }
    }

    private fun isOver(since: Long?, ms: Long) = since == null || now() - since > ms

    /** The check that is already running, or a new one if it's [due], or null. */
    private fun startCheck(due: () -> Boolean): Job? = synchronized(lock) {
        running?.takeIf { it.isActive } ?: if (due()) launchCheck() else null
    }

    private fun launchCheck(): Job {
        _status.update { it.copy(checking = true) }
        return scope.launch { update() }.also { running = it }
    }

    private fun update() {
        try {
            val text = download()
            answeredAt = now()
            val published = YouTubeConfig.parse(text)
            val newer = published.revision > _config.value.revision
            if (newer) {
                save(text)
                _config.value = published
                Log.i(TAG, "now using revision ${published.revision}")
            }
            // After the settings, so nobody sees the old ones as confirmed.
            _status.update { it.copy(source = if (newer) SettingsSource.DOWNLOADED else it.source, validAt = now()) }
        } catch (e: IOException) {
            Log.w(TAG, "check failed: ${e.message}")
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "published file refused: ${e.message}")
        } finally {
            _status.update { it.copy(checking = false) }
        }
    }

    /** Written beside the old copy, then renamed, so a crash can't leave half a file. */
    private fun save(text: String) {
        val tmp = File(savedFile.path + ".tmp")
        try {
            tmp.writeText(text)
            if (!tmp.renameTo(savedFile)) throw IOException("rename failed")
        } catch (e: IOException) {
            Log.w(TAG, "not saved, used until the app closes: ${e.message}")
        }
    }

    private fun readSaved(): YouTubeConfig? = try {
        if (savedFile.exists()) YouTubeConfig.parse(savedFile.readText()) else null
    } catch (e: IOException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun Throwable.isRefusal() = this is RefusedException || (this as? FetchException)?.reason == RESOLVE_ERROR

    companion object {
        const val TAG = "ConfigStore"
        const val ASSET = "youtube.json"
        private const val ADDRESS = "https://raw.githubusercontent.com/freepeace13/kantropa/main/config/youtube.json"
        private const val ROOM_CHECK_MS = 60 * 60_000L
        private const val FAILURE_CHECK_MS = 10 * 60_000L
        internal const val MAX_BYTES = 64 * 1024

        /**
         * Doesn't follow redirects to other addresses. [timeoutMs] limits the answer, but connecting can take longer:
         * it counts for each IP address tried, and DNS has its own limit. So nothing may wait for this without a timeout.
         */
        internal fun httpGet(address: String, timeoutMs: Int = 6000): String {
            val deadline = System.nanoTime() + timeoutMs * 1_000_000L
            fun left() = ((deadline - System.nanoTime()) / 1_000_000).toInt().also { if (it <= 0) throw SocketTimeoutException("too slow") }
            val c = URL(address).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.useCaches = false
                c.setRequestProperty("User-Agent", "Kantropa") // the default one names the phone's model
                c.connectTimeout = timeoutMs
                c.readTimeout = timeoutMs // before connecting: it also limits the TLS handshake
                c.connect()
                c.readTimeout = left()
                if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                c.inputStream.use { input ->
                    while (true) {
                        c.readTimeout = left()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_BYTES) throw IOException("over $MAX_BYTES bytes")
                    }
                }
                return out.toString("UTF-8")
            } finally {
                c.disconnect()
            }
        }
    }
}
