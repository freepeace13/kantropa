package dev.kinbasco.karaoke

import android.app.Application
import android.os.SystemClock
import dev.kinbasco.karaoke.media.ConfigStore
import dev.kinbasco.karaoke.media.MediaCache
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

    override fun onCreate() {
        super.onCreate()
        // The process has just started, so no room is open yet.
        MediaCache.deleteLeftovers(cacheDir)
        config.check()
    }
}
