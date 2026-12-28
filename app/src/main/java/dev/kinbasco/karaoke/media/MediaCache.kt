package dev.kinbasco.karaoke.media

import dev.kinbasco.karaoke.domain.Validation
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class SongMeta(
    val videoId: String,
    val title: String,
    val channel: String,
    val durationMs: Long,
    val videoItag: Int,
    val videoBytes: Long,
    val audioBytes: Long,
    val client: String,
    val complete: Boolean,
    val lastUsedAt: Long,
)

/**
 * One room's downloaded songs, in a folder of its own: they live only as long as the room ([delete]).
 * Per-song folders (android-first-mvp §3.1): {videoId}/video.mp4, {videoId}/audio.m4a, {videoId}/meta.json.
 * Only complete songs are ever played or served.
 */
class MediaCache(private val root: File, private val limitBytes: Long = 1L shl 30) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    init { root.mkdirs() }

    fun dir(videoId: String): File {
        require(Validation.isVideoId(videoId)) { "bad video id" }
        return File(root, videoId)
    }
    fun videoFile(videoId: String) = File(dir(videoId), "video.mp4")
    fun audioFile(videoId: String) = File(dir(videoId), "audio.m4a")
    private fun metaFile(videoId: String) = File(dir(videoId), "meta.json")

    fun meta(videoId: String): SongMeta? = runCatching { json.decodeFromString(SongMeta.serializer(), metaFile(videoId).readText()) }.getOrNull()

    fun isComplete(videoId: String): Boolean =
        meta(videoId)?.complete == true && videoFile(videoId).exists() && audioFile(videoId).exists()

    fun writeMeta(m: SongMeta) {
        dir(m.videoId).mkdirs()
        metaFile(m.videoId).writeText(json.encodeToString(SongMeta.serializer(), m))
    }

    fun touch(videoId: String) { meta(videoId)?.let { writeMeta(it.copy(lastUsedAt = System.currentTimeMillis())) } }

    fun sizeBytes(): Long = root.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    /** LRU eviction down to the limit, never touching [keep] (the preload window). */
    fun evict(keep: Set<String>) {
        var size = sizeBytes()
        if (size <= limitBytes) return
        val candidates = root.listFiles().orEmpty()
            .filter { it.isDirectory && it.name !in keep }
            .sortedBy { meta(it.name)?.lastUsedAt ?: 0L }
        for (d in candidates) {
            if (size <= limitBytes) break
            val n = d.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
            d.deleteRecursively()
            size -= n
        }
    }

    /** The room is over: remove its songs, partial downloads included. */
    fun delete() { root.deleteRecursively() }

    companion object {
        private fun songs(cacheDir: File) = File(cacheDir, "songs")

        /** A new, empty cache for one room. Separate folders, so a closing room can't touch the next one's songs. */
        fun forRoom(cacheDir: File) = MediaCache(File(songs(cacheDir), UUID.randomUUID().toString()))

        /** Songs left behind by a room that never got to close (crash, force stop, battery). Only call it when no room is open. */
        fun deleteLeftovers(cacheDir: File) { songs(cacheDir).deleteRecursively() }
    }
}
