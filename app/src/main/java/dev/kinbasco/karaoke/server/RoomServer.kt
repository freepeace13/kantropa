package dev.kinbasco.karaoke.server

import android.util.Log
import dev.kinbasco.karaoke.protocol.ClockPing
import dev.kinbasco.karaoke.protocol.Drift
import dev.kinbasco.karaoke.protocol.ErrorMsg
import dev.kinbasco.karaoke.protocol.HostMsg
import dev.kinbasco.karaoke.protocol.decodeClient
import dev.kinbasco.karaoke.protocol.encode
import dev.kinbasco.karaoke.room.GuestTransport
import dev.kinbasco.karaoke.room.Room
import io.ktor.http.CacheControl
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.staticResources
import io.ktor.server.plugins.autohead.AutoHeadResponse
import io.ktor.server.plugins.partialcontent.PartialContent
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

/**
 * Embedded servers (android-first-mvp §6.1):
 *  :8080  Guest web page (bundled resources/guest) + WebSocket /ws
 *  :8081  media: GET /media/{queueItemId}/video?t={roomToken}, with Range (PartialContent)
 */
class RoomServer(private val room: Room, private val pagePort: Int = 8080, private val mediaPort: Int = Room.MEDIA_PORT) : GuestTransport {
    private class Session(val out: Channel<String> = Channel(capacity = 256), var closeRequested: Boolean = false)

    private val sessions = ConcurrentHashMap<String, Session>()
    private var pageServer: EmbeddedServer<*, *>? = null
    private var mediaServer: EmbeddedServer<*, *>? = null

    override fun send(sessionId: String, msg: HostMsg) {
        sessions[sessionId]?.out?.trySend(msg.encode())
    }

    override fun close(sessionId: String) {
        sessions[sessionId]?.let { it.closeRequested = true; it.out.close() }
    }

    fun start() {
        room.transport = this
        pageServer = embeddedServer(CIO, port = pagePort, host = "0.0.0.0") {
            install(WebSockets) {
                pingPeriod = 25.seconds
                timeout = 60.seconds
                maxFrameSize = 64L * 1024 // spec §6.3
            }
            routing {
                webSocket("/ws") {
                    val id = UUID.randomUUID().toString()
                    val session = Session()
                    sessions[id] = session
                    val hostHeader = call.request.headers["Host"]
                    withContext(Dispatchers.Main) { room.onConnect(id, hostHeader) }
                    val writer = launch { for (text in session.out) outgoing.send(Frame.Text(text)) }
                    val limiter = RateLimiter()
                    try {
                        for (frame in incoming) {
                            if (frame !is Frame.Text) continue
                            val text = frame.readText()
                            val msg = runCatching { decodeClient(text) }.getOrNull()
                            if (msg == null) { send(id, ErrorMsg("bad")); continue }
                            // Clock pings and drift telemetry are exempt so measurement is never throttled.
                            val exempt = msg is ClockPing || msg is Drift
                            if (!exempt && !limiter.take()) { send(id, ErrorMsg("rate")); continue }
                            withContext(Dispatchers.Main) { room.onMessage(id, msg) }
                        }
                    } catch (e: Exception) {
                        Log.d(TAG, "ws $id ended: ${e.message}")
                    } finally {
                        sessions.remove(id)
                        session.out.close()
                        writer.cancel()
                        withContext(Dispatchers.Main) { room.onDisconnect(id) }
                        if (session.closeRequested) runCatching { close(CloseReason(CloseReason.Codes.NORMAL, "replaced")) }
                    }
                }
                staticResources("/", "guest", index = "index.html") {
                    // A phone must not keep the page of an older app version: page and app share one protocol.
                    cacheControl { listOf(CacheControl.NoStore(null)) }
                }
            }
        }.start(wait = false)

        mediaServer = embeddedServer(CIO, port = mediaPort, host = "0.0.0.0") {
            install(PartialContent)
            install(AutoHeadResponse)
            routing {
                get("/media/{id}/video") {
                    if (call.request.queryParameters["t"] != room.roomToken) return@get call.respond(HttpStatusCode.Forbidden)
                    val id = call.parameters["id"] ?: return@get call.respond(HttpStatusCode.NotFound)
                    val file = withContext(Dispatchers.Main) { room.videoFileFor(id) } ?: return@get call.respond(HttpStatusCode.NotFound)
                    call.response.header("Cache-Control", "no-store")
                    call.response.header("Access-Control-Allow-Origin", "*")
                    call.respondFile(file)
                }
            }
        }.start(wait = false)
        Log.i(TAG, "listening on :$pagePort (page + ws) and :$mediaPort (media)")
    }

    fun stop() {
        sessions.values.forEach { it.out.close() }
        sessions.clear()
        pageServer?.stop(500, 1000)
        mediaServer?.stop(500, 1000)
        room.transport = null
    }

    /** Burst of 20, refilling at 5 per second (spec §6.4). */
    private class RateLimiter {
        private var tokens = 20.0
        private var last = System.nanoTime()
        fun take(): Boolean {
            val now = System.nanoTime()
            tokens = minOf(20.0, tokens + (now - last) / 1e9 * 5)
            last = now
            if (tokens < 1) return false
            tokens -= 1
            return true
        }
    }

    companion object { const val TAG = "RoomServer" }
}
