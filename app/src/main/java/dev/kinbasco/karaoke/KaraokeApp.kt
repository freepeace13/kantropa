package dev.kinbasco.karaoke

import android.app.Application
import android.os.SystemClock
import dev.kinbasco.karaoke.domain.SongError
import dev.kinbasco.karaoke.media.ConfigStore
import dev.kinbasco.karaoke.media.MediaCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

class KaraokeApp : Application() {
    /** The YouTube settings, shared by the start screen and every room. */
    val config by lazy {
        ConfigStore(
            builtIn = assets.open(ConfigStore.ASSET).bufferedReader().use { it.readText() },
            savedFile = File(filesDir, ConfigStore.ASSET),
            now = SystemClock::elapsedRealtime,
        )
    }

    /** For About. Kept here, in memory only, so it's still there after the room ends. */
    private val _lastSongError = MutableStateFlow<SongError?>(null)
    val lastSongError: StateFlow<SongError?> = _lastSongError

    fun songFailed(videoId: String, reason: String) {
        _lastSongError.value = SongError(reason, videoId, SystemClock.elapsedRealtime())
    }

    override fun onCreate() {
        super.onCreate()
        // The process has just started, so no room is open yet.
        MediaCache.deleteLeftovers(cacheDir)
        config.check()
    }
}
