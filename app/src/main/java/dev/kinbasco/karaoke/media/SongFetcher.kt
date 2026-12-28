package dev.kinbasco.karaoke.media

import android.util.Log
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/** Failure reasons shown in the queue (media-playback-search §5.2). */
class FetchException(val reason: String, message: String) : IOException(message)

/**
 * Resolve + download one song into the cache, with the client chain and the 403 escalation of
 * android-first-mvp §4. Blocking I/O: run on Dispatchers.IO. Cancellable between chunks.
 */
class SongFetcher(
    private val innerTube: InnerTube,
    private val cache: MediaCache,
    private val clients: List<ClientProfile> = DEFAULT_CLIENTS,
) {
    private val chunk = 1L shl 20

    private class Forbidden(val status: Int, val offset: Long, msg: String) : IOException(msg)

    suspend fun fetch(videoId: String, onProgress: (Int) -> Unit) {
        if (cache.isComplete(videoId)) { cache.touch(videoId); onProgress(100); return }
        var lastError: Exception? = null
        for (client in clients) {
            // Steps 1–2 of §4: same client re-resolved, then with a fresh visitor session.
            for (attempt in 0..2) {
                coroutineContext.ensureActive()
                val pair = try {
                    pickPair(innerTube.player(videoId, client, freshVisitor = attempt == 2))
                        ?: throw FetchException("RESOLVE_ERROR", "no H.264 ≤360p + itag 140 pair")
                } catch (e: PlayabilityException) {
                    lastError = e
                    if (e.status == "LOGIN_REQUIRED" && e.reason.contains("age", ignoreCase = true)) throw FetchException("AGE_RESTRICTED", e.message ?: "")
                    break // this client won't play it: next client (step 3)
                } catch (e: FetchException) {
                    lastError = e; break
                } catch (e: IOException) {
                    lastError = e; continue
                }
                try {
                    val v = cache.videoFile(videoId).also { it.parentFile?.mkdirs() }
                    val a = cache.audioFile(videoId)
                    download(pair.video, client.ua, v, pair.video.itag, onProgress = { onProgress(it * 20 / 100) })
                    download(pair.audio, client.ua, a, 140, onProgress = { onProgress(20 + it * 80 / 100) })
                    cache.writeMeta(SongMeta(videoId, pair.title, pair.channel, pair.durationMs, pair.video.itag,
                        v.length(), a.length(), client.name, complete = true, lastUsedAt = System.currentTimeMillis()))
                    onProgress(100)
                    return
                } catch (e: Forbidden) {
                    lastError = e
                    Log.w(TAG, "403 for $videoId client=${client.name} attempt=$attempt at byte ${e.offset}: ${e.message}")
                    continue
                } catch (e: IOException) {
                    // Network trouble: retry (resumes from the bytes already on disk).
                    lastError = e
                    Log.w(TAG, "download error for $videoId client=${client.name} attempt=$attempt: ${e.message}")
                    continue
                }
            }
        }
        throw (lastError as? FetchException) ?: FetchException(
            if (lastError is PlayabilityException) "UNAVAILABLE" else "NETWORK",
            lastError?.message ?: "all clients failed",
        )
    }

    /** Sequential 1 MiB Range requests, resuming from what's on disk if the size matches. */
    private suspend fun download(f: StreamFmt, ua: String, file: File, itag: Int, onProgress: (Int) -> Unit) {
        val sidecar = File(file.path + ".part")
        var pos = if (sidecar.exists() && sidecar.readText() == "${itag}:${f.contentLength}") file.length() else 0L
        if (pos == 0L) file.delete()
        sidecar.writeText("${itag}:${f.contentLength}")
        var total = if (f.contentLength > 0) f.contentLength else -1L
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(pos)
            while (total < 0 || pos < total) {
                coroutineContext.ensureActive()
                val c = URL(f.url).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 20_000
                c.setRequestProperty("User-Agent", ua)
                c.setRequestProperty("Range", "bytes=$pos-${pos + chunk - 1}")
                val code = c.responseCode
                if (code == 403 || code == 410) {
                    val body = runCatching { c.errorStream?.bufferedReader()?.readText()?.take(300) }.getOrNull()
                    throw Forbidden(code, pos, "HTTP $code itag=$itag headers=${c.headerFields.filterKeys { it != null && it != "Set-Cookie" }} body=$body")
                }
                if (code != 206) throw IOException("HTTP $code at byte $pos (itag $itag)")
                total = c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: throw IOException("no Content-Range")
                val buf = ByteArray(64 * 1024)
                var got = 0L
                c.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        raf.write(buf, 0, n)
                        got += n
                    }
                }
                if (got == 0L) throw IOException("empty response at byte $pos")
                pos += got
                onProgress((pos * 100 / total).toInt())
            }
        }
        sidecar.delete()
    }

    companion object { const val TAG = "SongFetcher" }
}
