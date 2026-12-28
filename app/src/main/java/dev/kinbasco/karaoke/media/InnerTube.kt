package dev.kinbasco.karaoke.media

import android.util.Log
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

/** One InnerTube client identity (stream-resolver-and-room-rules §3.1, profiles as in the probe). */
data class ClientProfile(
    val name: String, val id: String, val version: String, val make: String, val model: String,
    val os: String, val osVersion: String, val ua: String, val androidSdkVersion: Int? = null,
)

private const val MAC_SAFARI_UA =
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"

/** Default chain (poc-results-and-changes §6.1). ANDROID_VR stays out: bot-checked on every call. */
val DEFAULT_CLIENTS = listOf(
    ClientProfile("VISIONOS", "101", "1.02", "Apple", "RealityDevice17,1", "visionOS", "26.5.23O471", MAC_SAFARI_UA),
    ClientProfile("IOS_PRODUCER", "92", "0.147.945", "Apple", "iPhone16,2", "iPhone", "18.3.2.22D82",
        "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"),
    ClientProfile("IOS", "5", "20.10.4", "Apple", "iPhone16,2", "iPhone", "18.3.2.22D82",
        "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"),
)

class PlayabilityException(val status: String, val reason: String) : IOException("$status: $reason")

/** Minimal InnerTube client: visitor session, /player and WEB search. Blocking; call from Dispatchers.IO. */
class InnerTube(private val gl: String = "PH", private val hl: String = "en") {
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var visitorData: String? = null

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
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode} from $path")
        return json.parseToJsonElement(c.inputStream.bufferedReader().readText()).jsonObject
    }

    private fun headersFor(p: ClientProfile, vd: String?) = buildMap {
        put("User-Agent", p.ua)
        put("X-YouTube-Client-Name", p.id)
        put("X-YouTube-Client-Version", p.version)
        put("Origin", "https://www.youtube.com")
        vd?.let { put("X-Goog-Visitor-Id", it) }
    }

    fun visitor(fresh: Boolean = false): String {
        if (!fresh) visitorData?.let { return it }
        val p = DEFAULT_CLIENTS.first()
        val j = post("/youtubei/v1/visitor_id?prettyPrint=false", buildJsonObject { putJsonObject("context") { put("client", clientJson(p, null)) } }, headersFor(p, null))
        val vd = j["responseContext"]?.jsonObject?.get("visitorData")?.jsonPrimitive?.contentOrNull
            ?: throw IOException("no visitorData")
        visitorData = vd
        return vd
    }

    /** Raw /player response for [videoId] as client [p]. Throws [PlayabilityException] if not OK. */
    fun player(videoId: String, p: ClientProfile, freshVisitor: Boolean = false): JsonObject {
        val vd = visitor(freshVisitor)
        val body = buildJsonObject {
            putJsonObject("context") { put("client", clientJson(p, vd)) }
            put("videoId", videoId); put("contentCheckOk", true); put("racyCheckOk", true)
        }
        val resp = post("/youtubei/v1/player?prettyPrint=false", body, headersFor(p, vd))
        val st = resp["playabilityStatus"]?.jsonObject
        val status = st?.get("status")?.jsonPrimitive?.contentOrNull ?: "MISSING"
        if (status != "OK") throw PlayabilityException(status, st?.get("reason")?.jsonPrimitive?.contentOrNull ?: "")
        return resp
    }

    /** WEB search. Returns raw video renderers; ranking/filtering is in [SearchRanking]. */
    fun search(query: String, limit: Int = 20): List<RawVideo> {
        val body = buildJsonObject {
            putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", "2.20251201.01.00"); put("hl", hl); put("gl", gl) } }
            put("query", query)
        }
        val resp = post("/youtubei/v1/search?prettyPrint=false", body, mapOf("User-Agent" to MAC_SAFARI_UA))
        val out = mutableListOf<RawVideo>()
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
                    } else e.values.forEach(::walk)
                }
                is JsonArray -> e.forEach(::walk)
                else -> {}
            }
        }
        walk(resp)
        Log.i(TAG, "search \"$query\": ${out.size} results")
        return out
    }

    private fun JsonElement?.runsText(): String =
        this?.jsonObject?.get("runs")?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
            ?: this?.jsonObject?.get("simpleText")?.jsonPrimitive?.contentOrNull ?: ""

    companion object { const val TAG = "InnerTube" }
}

data class RawVideo(val videoId: String, val title: String, val channel: String, val lengthText: String?, val badges: List<String>)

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

