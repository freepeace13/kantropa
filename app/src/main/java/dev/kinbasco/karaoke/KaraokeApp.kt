package dev.kinbasco.karaoke

import android.app.Application
import android.os.SystemClock
import dev.kinbasco.karaoke.media.ConfigStore
import dev.kinbasco.karaoke.media.MediaCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class KaraokeApp : Application() {
    /** For work that outlives a screen or a room. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The YouTube settings, shared by the start screen and every room. */
    val config by lazy {
        ConfigStore(
            builtIn = assets.open(ConfigStore.ASSET).bufferedReader().use { it.readText() },
            savedFile = File(filesDir, ConfigStore.ASSET),
            now = SystemClock::elapsedRealtime,
        )
    }

    override fun onCreate() {
        super.onCreate()
        // The process has just started, so no room is open yet.
        MediaCache.deleteLeftovers(cacheDir)
        scope.launch { config.check() }
    }
}
