package dev.kinbasco.karaoke.domain

/** Queue item state machine (media-playback-search §5.2). */
enum class ItemState { QUEUED, RESOLVING, DOWNLOADING, READY, PLAYING, DONE, SKIPPED, FAILED;
    val finished get() = this == DONE || this == SKIPPED || this == FAILED
}

enum class QueueOrder { ADDED, BY_LISTENER }

data class QueueItem(
    val id: String,
    val videoId: String,
    val title: String,
    val channel: String,
    val durationMs: Long,
    val thumbUrl: String?,
    val addedBy: String,
    val addedById: String,
    val state: ItemState = ItemState.QUEUED,
    val failReason: String? = null,
    val progress: Int = 0,
    /** Who will sing it. The person who added it, unless they said it's for someone else. */
    val singer: String = addedBy,
)

sealed interface AddResult {
    data class Added(val item: QueueItem) : AddResult
    data class Rejected(val code: String, val limit: Int? = null) : AddResult
}

/**
 * Authoritative queue, owned by the Host (pure Kotlin, no Android types).
 * Rules: stream-resolver-and-room-rules §6.1–6.2. BY_LISTENER ordering is milestone 2.
 */
class QueueManager(
    var guestCap: Int? = 5,
    var guestsCanAdd: Boolean = true,
) {
    private val items = mutableListOf<QueueItem>()
    private var seq = 0
    private class Removed(val item: QueueItem, val afterId: String?)
    private val removed = ArrayDeque<Removed>() // newest last, for undo
    var currentId: String? = null
        private set
    var order: QueueOrder = QueueOrder.ADDED

    val all: List<QueueItem> get() = items.toList()
    fun get(id: String): QueueItem? = items.firstOrNull { it.id == id }
    fun current(): QueueItem? = currentId?.let(::get)

    /** Items after the current one that can still play, in play order. */
    fun upcoming(): List<QueueItem> {
        val start = currentId?.let { id -> items.indexOfFirst { it.id == id } + 1 } ?: 0
        return items.drop(start).filter { !it.state.finished }
    }

    fun add(
        videoId: String, title: String, channel: String, durationMs: Long, thumbUrl: String?,
        byId: String, byName: String, isHost: Boolean, singer: String? = null,
    ): AddResult {
        if (!Validation.isVideoId(videoId)) return AddResult.Rejected("bad")
        if (!isHost && !guestsCanAdd) return AddResult.Rejected("denied")
        val cap = guestCap
        if (!isHost && cap != null && upcoming().count { it.addedById == byId } >= cap) {
            return AddResult.Rejected("cap", cap)
        }
        val item = QueueItem(
            id = "q_${++seq}",
            videoId = videoId,
            title = Validation.cleanText(title).ifEmpty { videoId },
            channel = Validation.cleanText(channel),
            durationMs = durationMs.coerceIn(0, 60 * 60 * 1000),
            thumbUrl = Validation.cleanThumb(thumbUrl),
            addedBy = byName,
            addedById = byId,
            singer = Validation.cleanName(singer.orEmpty(), fallback = byName),
        )
        items += item
        return AddResult.Added(item)
    }

    /** Host, or the person who added it. The playing item is removed with skip, not here. */
    fun remove(id: String, byId: String, isHost: Boolean): Boolean {
        val item = get(id) ?: return false
        if (!isHost && item.addedById != byId) return false
        if (id == currentId) return false
        val i = items.indexOf(item)
        removed.addLast(Removed(item, items.getOrNull(i - 1)?.id))
        while (removed.size > 20) removed.removeFirst()
        items.removeAt(i)
        return true
    }

    /**
     * Undo for [remove]: puts the song back where it was, or right after the current one if its
     * old place has already played. Same rights as removing; a Guest still can't go over the cap.
     */
    fun restore(id: String, byId: String, isHost: Boolean): AddResult {
        val r = removed.lastOrNull { it.item.id == id } ?: return AddResult.Rejected("bad")
        if (!isHost && r.item.addedById != byId) return AddResult.Rejected("denied")
        if (!isHost && !guestsCanAdd) return AddResult.Rejected("denied")
        val cap = guestCap
        if (!isHost && cap != null && upcoming().count { it.addedById == byId } >= cap) return AddResult.Rejected("cap", cap)
        removed.remove(r)
        val before = items.indexOfFirst { it.id == r.afterId }
        // Never in front of the current song (or, with nothing current, of the songs already sung).
        val firstOpen = if (currentId == null) items.size else items.indexOfFirst { it.id == currentId } + 1
        // Its download may have been evicted meanwhile, so it goes through the preloader again.
        val item = if (r.item.state.finished) r.item else r.item.copy(state = ItemState.QUEUED, progress = 0)
        val at = if (before < 0 && r.afterId != null) items.size else before + 1
        items.add(maxOf(at, firstOpen), item)
        return AddResult.Added(item)
    }

    /** Host, or the person who added it. A blank name goes back to the person who added it. */
    fun setSinger(id: String, name: String, byId: String, isHost: Boolean): Boolean {
        val item = get(id) ?: return false
        if (item.state.finished || (!isHost && item.addedById != byId)) return false
        update(id) { it.copy(singer = Validation.cleanName(name, fallback = it.addedBy)) }
        return true
    }

    /**
     * The singer isn't here: the current song moves to right after the next one, which becomes
     * current. Only for a song that hasn't started. False when nothing else is waiting.
     */
    fun postponeCurrent(): Boolean {
        val cur = current() ?: return false
        if (cur.state == ItemState.PLAYING || cur.state.finished) return false
        val next = upcoming().firstOrNull() ?: return false
        items.remove(cur)
        items.add(items.indexOfFirst { it.id == next.id } + 1, cur)
        currentId = next.id
        return true
    }

    fun update(id: String, f: (QueueItem) -> QueueItem): QueueItem? {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return null
        items[i] = f(items[i])
        return items[i]
    }

    /**
     * Finishes the current item (DONE, or SKIPPED if skipped) and makes the next playable item
     * current. Returns the new current item, or null when the queue is empty.
     */
    fun advance(skipped: Boolean = false): QueueItem? {
        currentId?.let { id -> update(id) { if (it.state.finished) it else it.copy(state = if (skipped) ItemState.SKIPPED else ItemState.DONE) } }
        val next = upcoming().firstOrNull()
        currentId = next?.id
        return next
    }

    /** Current item plus the next [ahead] that haven't failed (preload window, §5.3). */
    fun preloadWindow(ahead: Int = 2): List<QueueItem> =
        listOfNotNull(current()?.takeIf { !it.state.finished }) + upcoming().take(ahead)

    /** What Guests see: the last 20 finished items and everything still to play. */
    fun snapshot(): List<QueueItem> {
        val cut = currentId?.let { id -> items.indexOfFirst { it.id == id } } ?: items.size
        val history = items.take(maxOf(cut, 0)).takeLast(20)
        return history + items.drop(maxOf(cut, 0))
    }
}
