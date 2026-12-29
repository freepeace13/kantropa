package dev.kinbasco.karaoke.room

import android.content.Context
import android.util.Log
import androidx.media3.common.PlaybackException
import dev.kinbasco.karaoke.domain.AddResult
import dev.kinbasco.karaoke.domain.ItemState
import dev.kinbasco.karaoke.domain.QueueItem
import dev.kinbasco.karaoke.domain.QueueManager
import dev.kinbasco.karaoke.domain.RefusalStreak
import dev.kinbasco.karaoke.domain.SearchRanking
import dev.kinbasco.karaoke.domain.Validation
import dev.kinbasco.karaoke.media.ConfigStore
import dev.kinbasco.karaoke.media.FetchException
import dev.kinbasco.karaoke.media.InnerTube
import dev.kinbasco.karaoke.media.MediaCache
import dev.kinbasco.karaoke.media.RefusedException
import dev.kinbasco.karaoke.media.SongFetcher
import dev.kinbasco.karaoke.playback.HostClock
import dev.kinbasco.karaoke.playback.HostPlayer
import dev.kinbasco.karaoke.protocol.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.SecureRandom

/** How the room reaches Guests. Implemented by the WebSocket server. */
interface GuestTransport {
    fun send(sessionId: String, msg: HostMsg)
    fun close(sessionId: String)
}

data class Member(val sessionId: String, val id: String, val name: String, val ua: String, val hostHeader: String?)

data class SearchUi(val query: String = "", val loading: Boolean = false, val results: List<SearchResultItem> = emptyList(), val error: String? = null)

/**
 * "Pass the mic" countdown for the Host's screen. [startsAtMs] is [HostClock] time; null = on hold.
 * [committed]: the countdown is over or was skipped, so it can't be held; the song starts when it's ready.
 */
data class HandoverUi(val itemId: String, val startsAtMs: Double?, val committed: Boolean = false)

data class RoomUiState(
    val roomCode: String = "",
    val members: List<Member> = emptyList(),
    val queue: List<QueueItem> = emptyList(),
    val currentId: String? = null,
    val handover: HandoverUi? = null,
    val status: String = "IDLE",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val btOffsetMs: Int = 0,
    val guestsCanAdd: Boolean = true,
    val guestsCanControl: Boolean = false,
    val guestCap: Int? = 5,
    val search: SearchUi = SearchUi(),
    val message: String? = null,
)

/**
 * The application core: queue, preloading, playback orchestration and the Guest protocol.
 * Everything runs on the main thread (one actor); network and disk work hop to Dispatchers.IO.
 */
class Room(
    context: Context, private val cache: MediaCache, private val config: ConfigStore,
    private val onSongFailed: (videoId: String, reason: String) -> Unit,
) : HostPlayer.Events {
    companion object {
        const val TAG = "Room"
        const val MEDIA_PORT = 8081
        const val LEAD_MS = 300.0          // PLAY_AT lead (media-playback-search §7.2)
        const val READY_TIMEOUT_MS = 3000L // never wait longer for a slow Guest
        const val HOST_ID = "host"
        const val HANDOVER_MS = 8000L      // "pass the mic" countdown before every song
        const val HANDOVER_RESUME_MS = 5000L
    }

    val roomCode = Validation.newRoomCode()
    val roomToken: String = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val innerTube = InnerTube()
    private val fetcher = SongFetcher(innerTube, cache)
    private val queue = QueueManager()
    val player = HostPlayer(context, this)

    var transport: GuestTransport? = null
    private val members = LinkedHashMap<String, Member>() // by sessionId
    private val ready = HashSet<String>()                // sessionIds ready for the current track
    private var btOffsetMs = 0
    private var guestsCanControl = false
    private var anchor: PlaybackAnchor? = null
    private var startedId: String? = null
    private var readyTimer: Job? = null
    private var handover: HandoverUi? = null
    private var handoverJob: Job? = null
    private var sentHandover: HandoverDto? = null // what Guests were last told
    private var handedOverId: String? = null // the current item, once its countdown is over
    private var preloadJob: Job? = null
    private val refusals = RefusalStreak()
    private var hostSearches = 0
    private var searchRevision = 0 // the settings [searchCache] was filled with
    private val searchCache = object : LinkedHashMap<String, List<SearchResultItem>>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<SearchResultItem>>?) = size > 20
    }

    private val _ui = MutableStateFlow(RoomUiState(roomCode = roomCode))
    val ui: StateFlow<RoomUiState> = _ui

    init {
        scope.launch { // anchors every 1 s (SYNC_TICK) + UI position
            while (isActive) {
                if (startedId != null && player.isPlaying) sendAnchor()
                pushUi()
                delay(1000)
            }
        }
    }

    // ------------------------------------------------------------ Guest connections

    fun onConnect(sessionId: String, hostHeader: String?) {
        members[sessionId] = Member(sessionId, "", "", "", hostHeader)
    }

    fun onDisconnect(sessionId: String) {
        val m = members.remove(sessionId) ?: return
        ready.remove(sessionId)
        if (m.id.isNotEmpty()) broadcastMembers()
        maybeAllReady()
        pushUi()
    }

    fun onMessage(sessionId: String, msg: ClientMsg) {
        val m = members[sessionId] ?: return
        when (msg) {
            is ClockPing -> send(sessionId, ClockPong(msg.c, HostClock.now()))
            is JoinRoom -> join(sessionId, m, msg)
            else -> if (m.id.isEmpty()) send(sessionId, ErrorMsg("bad", "JOIN_ROOM first")) else handle(m, msg)
        }
    }

    private fun join(sessionId: String, m: Member, msg: JoinRoom) {
        if (members.values.count { it.id.isNotEmpty() } >= 15 && m.id.isEmpty()) {
            send(sessionId, ErrorMsg("full")); transport?.close(sessionId); return
        }
        val id = Validation.cleanGuestId(msg.guestId) ?: "g-${sessionId.take(8)}"
        // A reconnect with the same guestId replaces the old session.
        members.entries.filter { it.value.id == id && it.key != sessionId }.forEach { members.remove(it.key); transport?.close(it.key) }
        val joined = m.copy(id = id, name = Validation.cleanName(msg.name), ua = Validation.cleanText(msg.ua, 80))
        members[sessionId] = joined
        send(sessionId, Welcome(id, roomCode, HostClock.now(), settings(), queueDtos(), queue.currentId, anchor, handoverDto()))
        trackLoadFor(joined, late = true)?.let { send(sessionId, it) }
        broadcastMembers()
        pushUi()
    }

    private fun handle(m: Member, msg: ClientMsg) {
        when (msg) {
            is Search -> search(msg.q) { results, error -> send(m.sessionId, SearchResult(msg.requestId, results, error)) }
            is QueueAdd -> add(msg, m.id, m.name, isHost = false)?.let { send(m.sessionId, it) }
            is QueueRemove -> if (queue.remove(msg.queueItemId, m.id, isHost = false)) queueChanged() else send(m.sessionId, ErrorMsg("denied"))
            is QueueRestore -> restore(msg.queueItemId, m.id, isHost = false)?.let { send(m.sessionId, it) }
            is QueueSinger -> if (!setSinger(msg.queueItemId, msg.singer, m.id, isHost = false)) send(m.sessionId, ErrorMsg("denied"))
            is PlayerControl -> if (guestsCanControl) control(msg.action) else send(m.sessionId, ErrorMsg("denied"))
            is TrackReady -> if (msg.queueItemId == startedId) { ready += m.sessionId; maybeAllReady() }
            is Drift -> Unit // telemetry: not used in M1
            else -> Unit
        }
    }

    // ------------------------------------------------------------ Host UI actions

    fun hostSearch(q: String) {
        _ui.update { it.copy(search = it.search.copy(query = q, loading = true, error = null)) }
        val mine = ++hostSearches
        search(q) { results, error ->
            // An older search can finish last, after waiting for new settings.
            if (mine == hostSearches) _ui.update { it.copy(search = SearchUi(q, false, results, error)) }
        }
    }

    /** Returns the new item's id, or null if it couldn't be added (the reason goes to [RoomUiState.message]). */
    fun hostAdd(r: SearchResultItem): String? {
        val error = add(QueueAdd(r.videoId, r.title, r.channel, r.durationMs, r.thumbUrl), HOST_ID, "Host", isHost = true)
            ?: return queue.all.last { it.addedById == HOST_ID }.id
        _ui.update { it.copy(message = "That song couldn't be added (${error.code}).") }
        return null
    }

    fun hostRemove(id: String): Boolean = queue.remove(id, HOST_ID, isHost = true).also { if (it) queueChanged() }
    fun hostRestore(id: String) { restore(id, HOST_ID, isHost = true) }
    fun hostSetSinger(id: String, name: String) { setSinger(id, name, HOST_ID, isHost = true) }

    /** Ends the countdown now. If the song is still downloading, it starts as soon as it's ready. */
    fun startNow() {
        val h = handover ?: return
        handoverJob?.cancel()
        handedOverId = h.itemId
        setHandover(h.copy(startsAtMs = HostClock.now(), committed = true))
        maybeStartCurrent()
    }

    fun holdHandover() {
        val h = handover ?: return
        if (handedOverId == h.itemId) return // too late: it's starting
        handoverJob?.cancel()
        setHandover(h.copy(startsAtMs = null))
    }

    fun resumeHandover() { handover?.let { if (it.startsAtMs == null) countDown(it.itemId, HANDOVER_RESUME_MS) } }

    /** The singer isn't here: sing the next song first. */
    fun singLater() { if (startedId == null && queue.postponeCurrent()) queueChanged() }

    fun control(action: String) = when (action) {
        "PAUSE" -> pause()
        "PLAY" -> resume()
        "SKIP" -> finishCurrent(skipped = true)
        else -> Unit
    }

    fun setBtOffset(ms: Int) {
        btOffsetMs = ms.coerceIn(-500, 500)
        broadcast(SettingsMsg(settings()))
        pushUi()
    }

    fun setPermissions(canAdd: Boolean, canControl: Boolean, cap: Int?) {
        queue.guestsCanAdd = canAdd; queue.guestCap = cap; guestsCanControl = canControl
        broadcast(SettingsMsg(settings()))
        pushUi()
    }

    fun clearMessage() = _ui.update { it.copy(message = null) }

    // ------------------------------------------------------------ search

    private fun search(q: String, done: (List<SearchResultItem>, String?) -> Unit) {
        val query = Validation.cleanText(q, 100)
        if (query.isEmpty()) return done(emptyList(), null)
        config.config.value.revision.let { if (it != searchRevision) { searchCache.clear(); searchRevision = it } }
        searchCache[query.lowercase()]?.let { return done(it, null) }
        scope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    config.retrying { c ->
                        val raw = innerTube.search("$query karaoke", c)
                        SearchRanking.rank(raw.map { SearchRanking.Candidate(it.videoId, it.title, it.channel, it.lengthText, it.badges) }, c.karaokeChannels)
                            .take(15)
                            .map { SearchResultItem(it.videoId, it.title, it.channel, it.durationMs, SearchRanking.thumbFor(it.videoId)) }
                    }
                }
            }
            r.onSuccess { if (it.isNotEmpty()) searchCache[query.lowercase()] = it; done(it, null) }
                .onFailure { Log.w(TAG, "search failed", it)
                    done(emptyList(), if (it is RefusedException) "YouTube didn't accept this search. Try again later." else "Search failed. Check the host phone's internet connection.")
                }
        }
    }

    // ------------------------------------------------------------ queue + preload

    private fun add(msg: QueueAdd, byId: String, byName: String, isHost: Boolean): ErrorMsg? =
        when (val r = queue.add(msg.videoId, msg.title, msg.channel, msg.durationMs, msg.thumbUrl, byId, byName, isHost, msg.singer)) {
            is AddResult.Added -> { queueChanged(); null }
            is AddResult.Rejected -> ErrorMsg(r.code, limit = r.limit)
        }

    private fun restore(id: String, byId: String, isHost: Boolean): ErrorMsg? =
        when (val r = queue.restore(id, byId, isHost)) {
            is AddResult.Added -> { queueChanged(); null }
            is AddResult.Rejected -> ErrorMsg(r.code, limit = r.limit)
        }

    private fun setSinger(id: String, name: String, byId: String, isHost: Boolean): Boolean {
        if (!queue.setSinger(id, name, byId, isHost)) return false
        broadcast(QueueUpdated(queueDtos(), queue.currentId))
        if (handover?.itemId == id) sendHandover()
        pushUi()
        return true
    }

    private fun queueChanged() {
        if (queue.current() == null) queue.advance()
        broadcast(QueueUpdated(queueDtos(), queue.currentId))
        pushUi()
        kickPreload()
        maybeStartCurrent()
    }

    /** One download at a time, next-up first (media-playback-search §5.3). */
    private fun kickPreload() {
        if (preloadJob?.isActive == true) return
        preloadJob = scope.launch {
            while (isActive) {
                val item = queue.preloadWindow().firstOrNull { it.state == ItemState.QUEUED } ?: break
                setState(item.id, ItemState.DOWNLOADING)
                var lastPush = 0L
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        config.retrying { c ->
                            fetcher.fetch(item.videoId, c) { p ->
                                val now = System.currentTimeMillis()
                                if (now - lastPush > 500 || p == 100) {
                                    lastPush = now
                                    scope.launch {
                                        queue.update(item.id) { it.copy(progress = p) }
                                        broadcast(QueueUpdated(queueDtos(), queue.currentId))
                                        pushUi()
                                    }
                                }
                            }
                        }
                    }
                }
                ensureActive() // the room closed
                val reason = result.exceptionOrNull()?.let { (it as? FetchException)?.reason ?: "NETWORK" }
                if (reason != null) onSongFailed(item.videoId, reason)
                if (refusals.onResult(item.videoId, reason))
                    _ui.update { it.copy(message = "YouTube songs aren't loading. Check for an app update after this room.") }
                if (queue.get(item.id) == null) continue // removed meanwhile
                result.onSuccess { setState(item.id, ItemState.READY) }
                    .onFailure { e ->
                        Log.w(TAG, "fetch ${item.videoId} failed: $reason", e)
                        queue.update(item.id) { it.copy(state = ItemState.FAILED, failReason = reason) }
                        members.values.filter { it.id == item.addedById }.forEach { send(it.sessionId, ItemFailed(item.id, reason ?: "NETWORK", item.title)) }
                        if (item.id == queue.currentId) queue.advance()
                        broadcast(QueueUpdated(queueDtos(), queue.currentId))
                    }
                cache.evict(queue.preloadWindow().map { it.videoId }.toSet())
                maybeStartCurrent()
            }
        }
    }

    private fun setState(id: String, s: ItemState) {
        queue.update(id) { it.copy(state = s) }
        broadcast(QueueUpdated(queueDtos(), queue.currentId))
        pushUi()
    }

    // ------------------------------------------------------------ "pass the mic" countdown

    private fun countDown(itemId: String, ms: Long) {
        handoverJob?.cancel()
        setHandover(HandoverUi(itemId, HostClock.now() + ms))
        handoverJob = scope.launch {
            delay(ms)
            handedOverId = itemId
            setHandover(handover?.copy(committed = true))
            maybeStartCurrent()
        }
    }

    private fun setHandover(h: HandoverUi?) {
        if (h == null) handoverJob?.cancel()
        if (h == handover) return
        handover = h
        sendHandover()
        pushUi()
    }

    /** Only when what Guests see changes: being committed is for the Host's screen alone. */
    private fun sendHandover() {
        val dto = handoverDto()
        if (dto == sentHandover) return
        sentHandover = dto
        broadcast(HandoverMsg(dto))
    }

    private fun handoverDto(): HandoverDto? {
        val h = handover ?: return null
        val item = queue.get(h.itemId) ?: return null
        return HandoverDto(item.id, item.title, item.singer, h.startsAtMs)
    }

    // ------------------------------------------------------------ playback (§7.2 start, §7.3 controls)

    /** Current item: countdown first, then play it as soon as it's downloaded. */
    private fun maybeStartCurrent() {
        val cur = queue.current()
        // A finished countdown counts only while its song stays current: "Sing later" can bring it back.
        if (handedOverId != cur?.id) handedOverId = null
        if (cur == null) return setHandover(null)
        if (startedId == cur.id) return
        if (handedOverId != cur.id) {
            if (handover?.itemId != cur.id) countDown(cur.id, HANDOVER_MS)
            return
        }
        if (cur.state != ItemState.READY) return
        setHandover(null)
        startedId = cur.id
        anchor = null
        ready.clear()
        setState(cur.id, ItemState.PLAYING)
        player.load(cur.id, cache.videoFile(cur.videoId), cache.audioFile(cur.videoId))
        cache.touch(cur.videoId)
        members.values.filter { it.id.isNotEmpty() }.forEach { m -> trackLoadFor(m)?.let { send(m.sessionId, it) } }
        // PLAY_AT once the Host and every Guest are ready, or after the timeout (onReady arms it).
    }

    override fun onReady(trackId: String) {
        if (trackId != startedId) return
        readyTimer?.cancel()
        readyTimer = scope.launch { delay(READY_TIMEOUT_MS); playAt(0) }
        maybeAllReady()
    }

    private fun maybeAllReady() {
        val id = startedId ?: return
        if (readyTimer?.isActive != true) return // Host not ready yet
        val guests = members.values.filter { it.id.isNotEmpty() }.map { it.sessionId }
        if (guests.all { it in ready }) { readyTimer?.cancel(); playAt(0) }
        Log.d(TAG, "ready ${ready.size}/${guests.size} for $id")
    }

    private fun playAt(positionMs: Long) {
        val id = startedId ?: return
        readyTimer?.cancel()
        val at = HostClock.now() + LEAD_MS
        val msg = PlayAt(id, positionMs.toDouble(), at, player.expectedStartDelayMs)
        anchor = PlaybackAnchor(id, positionMs.toDouble(), at + player.expectedStartDelayMs, 1.0, "PLAYING")
        broadcast(msg)
        player.playAt(at, positionMs)
    }

    private fun pause() {
        if (startedId == null) return
        player.pause()
        sendAnchor()
    }

    private fun resume() {
        if (startedId == null && handover != null) return startNow()
        if (startedId == null || player.isPlaying) return
        playAt(player.positionMs)
    }

    private fun finishCurrent(skipped: Boolean) {
        val id = startedId
        if (id != null) {
            sendAnchor(status = "ENDED")
            player.stop()
        }
        startedId = null
        anchor = null
        queue.advance(skipped)
        broadcast(QueueUpdated(queueDtos(), queue.currentId))
        pushUi()
        kickPreload()
        maybeStartCurrent()
    }

    override fun onStarted(trackId: String, startDelayMs: Double) {
        Log.i(TAG, "started $trackId, delay ${"%.0f".format(startDelayMs)} ms, expected ${"%.0f".format(player.expectedStartDelayMs)} ms")
        sendAnchor(start = true)
    }

    override fun onStateChanged(trackId: String) { if (trackId == startedId) { sendAnchor(); pushUi() } }
    override fun onEnded(trackId: String) { if (trackId == startedId) finishCurrent(skipped = false) }
    override fun onError(trackId: String, error: PlaybackException) {
        Log.w(TAG, "playback error on $trackId", error)
        _ui.update { it.copy(message = "Playback error: ${error.errorCodeName}") }
        if (trackId == startedId) finishCurrent(skipped = true)
    }

    private fun sendAnchor(status: String = player.status, start: Boolean = false) {
        val id = startedId ?: return
        val a = PlaybackAnchor(id, player.positionMs.toDouble(), HostClock.now(), 1.0, status, start)
        anchor = a
        broadcast(a)
    }

    // ------------------------------------------------------------ helpers

    /** Guests get the video part only (android-first-mvp §3.1). */
    private fun trackLoadFor(m: Member, late: Boolean = false): TrackLoad? {
        val id = startedId ?: return null
        val item = queue.get(id) ?: return null
        // The address the Guest used to reach the page (Wi-Fi or hotspot): never hard-coded.
        val host = m.hostHeader?.substringBefore(':') ?: return null
        return TrackLoad(id, "http://$host:$MEDIA_PORT/media/$id/video?t=$roomToken", "MP4", item.durationMs, item.title, item.addedBy, item.singer, late)
    }

    /** For the media server: the video part of the song that's on now. Guests can't fetch any other. */
    fun videoFileFor(queueItemId: String): File? {
        if (queueItemId != startedId) return null
        val item = queue.get(queueItemId) ?: return null
        return cache.videoFile(item.videoId).takeIf { cache.isComplete(item.videoId) }
    }

    private fun settings() = RoomSettingsDto(btOffsetMs, queue.guestsCanAdd, guestsCanControl, queue.guestCap, queue.order.name)

    private fun queueDtos() = queue.snapshot().map {
        QueueItemDto(it.id, it.videoId, it.title, it.channel, it.durationMs, it.thumbUrl, it.addedBy, it.addedById, it.state.name, it.failReason, it.progress, it.singer)
    }

    private fun broadcastMembers() = broadcast(Members(members.values.filter { it.id.isNotEmpty() }.map { MemberDto(it.id, it.name, it.ua) }))

    private fun send(sessionId: String, msg: HostMsg) { transport?.send(sessionId, msg) }
    private fun broadcast(msg: HostMsg) { members.values.filter { it.id.isNotEmpty() }.forEach { send(it.sessionId, msg) } }

    private fun pushUi() = _ui.update {
        it.copy(
            members = members.values.filter { m -> m.id.isNotEmpty() },
            queue = queue.snapshot(),
            currentId = queue.currentId,
            handover = handover,
            status = if (startedId == null) "IDLE" else player.status,
            positionMs = player.positionMs,
            durationMs = player.durationMs,
            btOffsetMs = btOffsetMs,
            guestsCanAdd = queue.guestsCanAdd,
            guestsCanControl = guestsCanControl,
            guestCap = queue.guestCap,
        )
    }

    /** Ends the room and deletes its songs. */
    fun close() {
        scope.cancel()
        player.release()
        cache.delete()
        // A cancelled download only stops at its next chunk and may write until then: delete again after it.
        val download = preloadJob ?: return
        CoroutineScope(Dispatchers.IO).launch { download.join(); cache.delete() }
    }
}
