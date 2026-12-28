package dev.kinbasco.karaoke

import android.app.Application
import dev.kinbasco.karaoke.media.MediaCache

class KaraokeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The process has just started, so no room is open yet.
        MediaCache.deleteLeftovers(cacheDir)
    }
}
