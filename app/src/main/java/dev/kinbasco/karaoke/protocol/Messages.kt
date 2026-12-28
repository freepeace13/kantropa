package dev.kinbasco.karaoke.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Local WebSocket protocol (spec: media-playback-search §8, stream-resolver-and-room-rules §7,
 * poc-results-and-changes §4–5, android-first-mvp §3). JSON objects with a "type" field.
 * The Guest web page (resources/guest/app.js, sync.js) speaks the same messages.
 */
val ProtocolJson = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

// ------------------------------------------------------------ Guest → Host

@Serializable
sealed interface ClientMsg

@Serializable @SerialName("JOIN_ROOM")
data class JoinRoom(val guestId: String = "", val name: String = "", val ua: String = "") : ClientMsg

@Serializable @SerialName("CLOCK_PING")
data class ClockPing(val c: Double) : ClientMsg

@Serializable @SerialName("SEARCH")
data class Search(val requestId: String, val q: String) : ClientMsg

@Serializable @SerialName("QUEUE_ADD")
data class QueueAdd(
    val videoId: String,
    val title: String = "",
    val channel: String = "",
    val durationMs: Long = 0,
    val thumbUrl: String? = null,
    /** Who will sing it, if it isn't the person adding it. */
    val singer: String? = null,
) : ClientMsg

@Serializable @SerialName("QUEUE_REMOVE")
data class QueueRemove(val queueItemId: String) : ClientMsg

/** Undo for QUEUE_REMOVE. */
@Serializable @SerialName("QUEUE_RESTORE")
data class QueueRestore(val queueItemId: String) : ClientMsg

/** Changes who will sing a song. The Host, or the Guest who added it. */
@Serializable @SerialName("QUEUE_SINGER")
data class QueueSinger(val queueItemId: String, val singer: String) : ClientMsg

/** action: PLAY | PAUSE | SKIP (Guests only when guestsCanControl is on). */
@Serializable @SerialName("PLAYER_CONTROL")
data class PlayerControl(val action: String) : ClientMsg

@Serializable @SerialName("TRACK_READY")
data class TrackReady(val queueItemId: String, val bufferedMs: Long = 0, val loadMs: Long? = null) : ClientMsg

/** Optional drift telemetry from a Guest (same shape as the sync lab). Logged, not acted on. */
@Serializable @SerialName("DRIFT")
data class Drift(val samples: List<JsonElement> = emptyList(), val info: JsonElement? = null) : ClientMsg

// ------------------------------------------------------------ Host → Guests

@Serializable
sealed interface HostMsg

@Serializable
data class QueueItemDto(
    val queueItemId: String,
    val videoId: String,
    val title: String,
    val channel: String,
    val durationMs: Long,
    val thumbUrl: String?,
    val addedBy: String,
    val addedById: String,
    val state: String,
    val failReason: String? = null,
    val progress: Int = 0,
    val singer: String = addedBy,
)

@Serializable
data class MemberDto(val id: String, val name: String, val ua: String, val isHost: Boolean = false)

@Serializable
data class RoomSettingsDto(
    val btOffsetMs: Int,
    val guestsCanAdd: Boolean,
    val guestsCanControl: Boolean,
    val guestCap: Int?,
    val queueOrder: String,
)

@Serializable @SerialName("WELCOME")
data class Welcome(
    val you: String,
    val roomCode: String,
    val serverNow: Double,
    val settings: RoomSettingsDto,
    val queue: List<QueueItemDto>,
    val currentId: String?,
    val anchor: PlaybackAnchor?,
    val handover: HandoverDto? = null,
) : HostMsg

/**
 * "Pass the mic": the countdown before a song. The song is already the current one, but
 * TRACK_LOAD only follows when the countdown ends. startsAtMs is Host time; absent = on hold.
 */
@Serializable
data class HandoverDto(val queueItemId: String, val title: String, val singer: String, val startsAtMs: Double? = null)

/** No handover = the countdown is over or was cancelled. */
@Serializable @SerialName("HANDOVER")
data class HandoverMsg(val handover: HandoverDto? = null) : HostMsg

@Serializable @SerialName("CLOCK_PONG")
data class ClockPong(val c: Double, val s: Double) : HostMsg

@Serializable @SerialName("QUEUE_UPDATED")
data class QueueUpdated(val queue: List<QueueItemDto>, val currentId: String?) : HostMsg

@Serializable @SerialName("MEMBERS")
data class Members(val members: List<MemberDto>) : HostMsg

@Serializable @SerialName("SETTINGS")
data class SettingsMsg(val settings: RoomSettingsDto) : HostMsg

/** Guests get the video part only (android-first-mvp §3.1): mediaType is always MP4 here. */
@Serializable @SerialName("TRACK_LOAD")
data class TrackLoad(
    val queueItemId: String,
    val mediaUrl: String,
    val mediaType: String = "MP4",
    val durationMs: Long,
    val title: String,
    val addedBy: String,
    val singer: String = addedBy,
    val late: Boolean = false,
) : HostMsg

/** Synchronized start (poc-results-and-changes §4.2). Guests treat it as an anchor. */
@Serializable @SerialName("PLAY_AT")
data class PlayAt(
    val queueItemId: String,
    val positionMs: Double,
    val hostTimeMs: Double,
    val expectedStartDelayMs: Double = 0.0,
    val rate: Double = 1.0,
    val status: String = "PLAYING",
) : HostMsg

/** status: PLAYING | PAUSED | SEEKING | BUFFERING | ENDED. start=true on the Host's first real frame. */
@Serializable @SerialName("PLAYBACK_ANCHOR")
data class PlaybackAnchor(
    val queueItemId: String,
    val positionMs: Double,
    val hostTimeMs: Double,
    val rate: Double = 1.0,
    val status: String,
    val start: Boolean = false,
) : HostMsg

@Serializable
data class SearchResultItem(
    val videoId: String,
    val title: String,
    val channel: String,
    val durationMs: Long,
    val thumbUrl: String,
)

@Serializable @SerialName("SEARCH_RESULT")
data class SearchResult(val requestId: String, val results: List<SearchResultItem>, val error: String? = null) : HostMsg

@Serializable @SerialName("ITEM_FAILED")
data class ItemFailed(val queueItemId: String, val reason: String, val title: String) : HostMsg

/** code: cap | denied | rate | bad | full */
@Serializable @SerialName("ERROR")
data class ErrorMsg(val code: String, val msg: String? = null, val limit: Int? = null) : HostMsg

fun HostMsg.encode(): String = ProtocolJson.encodeToString(HostMsg.serializer(), this)
fun decodeClient(text: String): ClientMsg = ProtocolJson.decodeFromString(ClientMsg.serializer(), text)
