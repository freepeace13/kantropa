package dev.kinbasco.karaoke.playback

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.io.File

/** The room's clock: monotonic milliseconds. Pongs, anchors and PLAY_AT all use it. */
object HostClock {
    fun now(): Double = SystemClock.elapsedRealtimeNanos() / 1_000_000.0
}

/**
 * The Host's player and master timeline (media-playback-search §7). Plays the two cached parts
 * together with MergingMediaSource (android-first-mvp §3.1). Main thread only.
 */
@OptIn(UnstableApi::class)
class HostPlayer(context: Context, private val events: Events) {
    interface Events {
        fun onReady(trackId: String)
        /** First playing state after a PLAY_AT or resume, with the measured start delay. */
        fun onStarted(trackId: String, startDelayMs: Double)
        fun onStateChanged(trackId: String)
        fun onEnded(trackId: String)
        fun onError(trackId: String, error: PlaybackException)
    }

    private val ctx = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    val exo: ExoPlayer = ExoPlayer.Builder(ctx).build()
    var trackId: String? = null
        private set
    private var readyReported = false
    private var scheduledAt: Double? = null // host time the current start was scheduled for

    /** Running average of how late the player really starts (poc-results-and-changes §4.2). */
    var expectedStartDelayMs = 0.0
        private set

    init {
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                val id = trackId ?: return
                if (state == Player.STATE_READY && !readyReported) { readyReported = true; events.onReady(id) }
                if (state == Player.STATE_ENDED) events.onEnded(id)
                events.onStateChanged(id)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val id = trackId ?: return
                val at = scheduledAt
                if (isPlaying && at != null) {
                    scheduledAt = null
                    val delay = (HostClock.now() - at).coerceIn(0.0, 2000.0)
                    expectedStartDelayMs = if (expectedStartDelayMs == 0.0) delay else (expectedStartDelayMs + delay) / 2
                    events.onStarted(id, delay)
                }
                events.onStateChanged(id)
            }

            override fun onPlayerError(error: PlaybackException) { trackId?.let { events.onError(it, error) } }
        })
    }

    fun load(id: String, video: File, audio: File) {
        handler.removeCallbacksAndMessages(null)
        trackId = id
        readyReported = false
        scheduledAt = null
        val f = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(ctx))
        exo.setMediaSource(MergingMediaSource(
            f.createMediaSource(MediaItem.fromUri(Uri.fromFile(video))),
            f.createMediaSource(MediaItem.fromUri(Uri.fromFile(audio))),
        ))
        exo.playWhenReady = false
        exo.prepare()
    }

    /** Starts (or resumes) at [hostTimeMs] from [positionMs]. */
    fun playAt(hostTimeMs: Double, positionMs: Long) {
        handler.removeCallbacksAndMessages(null)
        if (kotlin.math.abs(exo.currentPosition - positionMs) > 20) exo.seekTo(positionMs)
        scheduledAt = hostTimeMs
        val delay = (hostTimeMs - HostClock.now()).toLong().coerceAtLeast(0)
        handler.postDelayed({ exo.play() }, delay)
    }

    fun pause() {
        handler.removeCallbacksAndMessages(null)
        scheduledAt = null
        exo.pause()
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        trackId = null
        exo.stop()
        exo.clearMediaItems()
    }

    val positionMs: Long get() = exo.currentPosition
    val durationMs: Long get() = exo.duration.coerceAtLeast(0)
    val isPlaying: Boolean get() = exo.isPlaying

    /** PLAYING | PAUSED | BUFFERING | ENDED, for anchors. */
    val status: String get() = when {
        exo.playbackState == Player.STATE_ENDED -> "ENDED"
        exo.playbackState == Player.STATE_BUFFERING && exo.playWhenReady -> "BUFFERING"
        exo.isPlaying -> "PLAYING"
        else -> "PAUSED"
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        exo.release()
    }
}
