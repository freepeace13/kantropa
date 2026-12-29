package dev.kinbasco.karaoke.media

import android.util.Log
import dev.kinbasco.karaoke.domain.ClientProfile
import dev.kinbasco.karaoke.domain.YouTubeConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val MAC_SAFARI_UA =
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"

class PlayabilityException(val status: String, val reason: String) : IOException("$status: $reason")

/**
 * Minimal InnerTube client: visitor session, /player and WEB search. Blocking; call from Dispatchers.IO.
 * The client profiles and the search version come from [YouTubeConfig]. Throws [RefusedException] when YouTube
 * answers with an error or something unreadable, and another [IOException] when there's no answer.
 */
class InnerTube(private val gl: String = "PH", private val hl: String = "en") {
    private val json = Json { ignoreUnknownKeys = true }
    /** A visitor session belongs to the settings it was made with: a newer config gets a new one. */
    private class Visitor(val revision: Int, val data: String)
    @Volatile private var visitor: Visitor? = null

    private fun clientJson(p: ClientProfile, vd: String?) = buildJsonObject {
        put("clientName", p.name); put("clientVersion", p.version)
        put("deviceMake", p.make); put("deviceModel", p.model)
        put("osName", p.os); put("osVersion", p.osVersion)
        put("userAgent", p.ua); put("hl", hl); put("gl", gl)
        p.androidSdkVersion?.let { put("androidSdkVersion", it) }
        vd?.let { put("visitorData", it) }
    }

    private fun post(path: String, body: JsonObject, headers: Map<String, String>): JsonObject {
        val c = URL("https://www.youtube.com$path").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("Content-Type", "application/json")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        if (c.responseCode != 200) throw RefusedException("HTTP ${c.responseCode} from $path")
        val text = c.inputStream.bufferedReader().use { it.readText() }
        return readable(path) { json.parseToJsonElement(text).jsonObject }
    }

    /** An answer of the wrong shape counts as YouTube refusing, not as a crash or a lost connection. */
    private fun <T> readable(path: String, read: () -> T): T = try {
        read()
    } catch (e: IllegalArgumentException) {
        throw RefusedException("unreadable answer from $path", e)
    }

    private fun headersFor(p: ClientProfile, vd: String?) = buildMap {
        put("User-Agent", p.ua)
        put("X-YouTube-Client-Name", p.id)
        put("X-YouTube-Client-Version", p.version)
        put("Origin", "https://www.youtube.com")
        vd?.let { put("X-Goog-Visitor-Id", it) }
    }

    private fun visitor(config: YouTubeConfig, fresh: Boolean): String {
        if (!fresh) visitor?.takeIf { it.revision == config.revision }?.let { return it.data }
        val p = config.clients.first()
        val j = post("/youtubei/v1/visitor_id?prettyPrint=false", buildJsonObject { putJsonObject("context") { put("client", clientJson(p, null)) } }, headersFor(p, null))
        val vd = readable("visitor_id") { j["responseContext"]?.jsonObject?.get("visitorData")?.jsonPrimitive?.contentOrNull }
            ?: throw RefusedException("no visitorData")
        visitor = Visitor(config.revision, vd)
        return vd
    }

    /** Raw /player response for [videoId] as client [p]. Throws [PlayabilityException] if not OK. */
    fun player(videoId: String, p: ClientProfile, config: YouTubeConfig, freshVisitor: Boolean = false): JsonObject {
        val vd = visitor(config, freshVisitor)
        val body = buildJsonObject {
            putJsonObject("context") { put("client", clientJson(p, vd)) }
            put("videoId", videoId); put("contentCheckOk", true); put("racyCheckOk", true)
        }
        val resp = post("/youtubei/v1/player?prettyPrint=false", body, headersFor(p, vd))
        val (status, reason) = readable("player") {
            val st = resp["playabilityStatus"]?.jsonObject
            (st?.get("status")?.jsonPrimitive?.contentOrNull ?: "MISSING") to (st?.get("reason")?.jsonPrimitive?.contentOrNull ?: "")
        }
        if (status != "OK") throw PlayabilityException(status, reason)
        return resp
    }

    /** WEB search. Returns raw video renderers; ranking/filtering is in [SearchRanking]. */
    fun search(query: String, config: YouTubeConfig, limit: Int = 20): List<RawVideo> {
        val body = buildJsonObject {
            putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", config.search.clientVersion); put("hl", hl); put("gl", gl) } }
            put("query", query)
        }
        val resp = post("/youtubei/v1/search?prettyPrint=false", body, mapOf("User-Agent" to MAC_SAFARI_UA))
        val out = readable("search") { searchResults(resp, limit) }
        Log.i(TAG, "search \"$query\": ${out.size} results")
        return out
    }

    companion object { const val TAG = "InnerTube" }
}

data class RawVideo(val videoId: String, val title: String, val channel: String, val lengthText: String?, val badges: List<String>)

/** Search results that aren't videos the app can queue. */
private val OTHER_RESULTS = setOf("channelRenderer", "playlistRenderer", "radioRenderer", "reelItemRenderer", "shortsLockupViewModel")

/**
 * The videos in a /search answer. The list is empty if YouTube says it found nothing (0 estimated results) or
 * found only channels, playlists or Shorts. Otherwise no videos means a layout the app doesn't know, such as
 * videos in a new kind of box: [RefusedException].
 */
internal fun searchResults(resp: JsonObject, limit: Int): List<RawVideo> {
    val out = mutableListOf<RawVideo>()
    var others = false
    var unreadVideos = false
    fun walk(e: JsonElement) {
        if (out.size >= limit) return
        when (e) {
            is JsonObject -> {
                val r = e["videoRenderer"]?.jsonObject
                if (r != null) {
                    val id = r["videoId"]?.jsonPrimitive?.contentOrNull ?: return
                    out += RawVideo(
                        videoId = id,
                        title = r["title"].runsText(),
                        channel = r["ownerText"].runsText(),
                        lengthText = r["lengthText"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.contentOrNull,
                        badges = r["badges"]?.jsonArray?.mapNotNull { it.jsonObject["metadataBadgeRenderer"]?.jsonObject?.get("label")?.jsonPrimitive?.contentOrNull } ?: emptyList(),
                    )
                } else {
                    if (e.keys.any { it in OTHER_RESULTS }) others = true
                    e["lockupViewModel"]?.jsonObject?.let { // the newer box for playlists, and maybe for videos one day
                        if (it["contentType"]?.jsonPrimitive?.contentOrNull == "LOCKUP_CONTENT_TYPE_VIDEO") unreadVideos = true else others = true
                    }
                    e.values.forEach(::walk)
                }
            }
            is JsonArray -> e.forEach(::walk)
            else -> {}
        }
    }
    walk(resp)
    val nothingFound = resp["estimatedResults"]?.jsonPrimitive?.contentOrNull == "0"
    if (out.isEmpty() && !nothingFound && (unreadVideos || !others)) throw RefusedException("no videos in the search answer")
    return out
}

private fun JsonElement?.runsText(): String =
    this?.jsonObject?.get("runs")?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
        ?: this?.jsonObject?.get("simpleText")?.jsonPrimitive?.contentOrNull ?: ""

/** A stream URL chosen from a /player response. */
data class StreamFmt(val itag: Int, val url: String, val contentLength: Long, val height: Int)
data class Pair360(val video: StreamFmt, val audio: StreamFmt, val title: String, val channel: String, val durationMs: Long)

/** Picks H.264 ≤360p video + itag 140 audio (poc-results-and-changes §3.1, plan ADAPTIVE_PAIR). */
fun pickPair(resp: JsonObject, maxHeight: Int = 360): Pair360? {
    val fmts = resp["streamingData"]?.jsonObject?.get("adaptiveFormats")?.jsonArray?.map { it.jsonObject }
        ?.filter { it["url"] != null } ?: return null
    fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    fun JsonObject.i(k: String) = this[k]?.jsonPrimitive?.intOrNull
    val video = fmts.filter { val m = it.s("mimeType") ?: ""; m.startsWith("video/mp4") && "avc1" in m && (it.i("height") ?: 0) in 1..maxHeight }
        .sortedWith(compareByDescending<JsonObject> { it.i("height") ?: 0 }.thenBy { it.i("fps") ?: 30 })
        .firstOrNull() ?: return null
    val audio = fmts.firstOrNull { it.i("itag") == 140 } ?: return null
    fun fmt(o: JsonObject) = StreamFmt(o.i("itag")!!, o.s("url")!!, o.s("contentLength")?.toLongOrNull() ?: 0, o.i("height") ?: 0)
    val d = resp["videoDetails"]?.jsonObject
    return Pair360(fmt(video), fmt(audio), d?.s("title") ?: "", d?.s("author") ?: "", (d?.s("lengthSeconds")?.toLongOrNull() ?: 0) * 1000)
}

