package dev.kinbasco.karaoke.domain

/** One way a client failed to give a song. In the order of the failure table: the first one seen decides. */
enum class SongFailure(val reason: String) {
    AGE_CHECK("AGE_RESTRICTED"),
    /** YouTube answered, but with an HTTP error, a "not a bot" sign-in request, or nothing usable. */
    REFUSED(RESOLVE_ERROR),
    NO_ANSWER("NETWORK"),
    UNAVAILABLE("UNAVAILABLE");

    companion object {
        /** "The following content is not available on this app": about the client, not the video. */
        private val CLIENT_BLOCKED = Regex("\\b(this|your) (app|application|device)\\b|latest version", RegexOption.IGNORE_CASE)

        /** For a /player answer whose playability [status] isn't OK. */
        fun ofPlayability(status: String, text: String): SongFailure = when {
            status == "LOGIN_REQUIRED" && text.contains("age", ignoreCase = true) -> AGE_CHECK
            status == "LOGIN_REQUIRED" && text.contains("bot", ignoreCase = true) -> REFUSED
            status == "MISSING" -> REFUSED // not an answer the app knows
            CLIENT_BLOCKED.containsMatchIn(text) -> REFUSED
            else -> UNAVAILABLE
        }

        /** The queue's reason, once every client has failed. */
        fun reasonFor(seen: Collection<SongFailure>): String = (seen.minOrNull() ?: NO_ANSWER).reason
    }
}

const val RESOLVE_ERROR = "RESOLVE_ERROR"

/** Notices when YouTube songs stop loading: [LIMIT] different songs in a row refused. Fires once per room. */
class RefusalStreak {
    private val songs = HashSet<String>()
    private var fired = false

    /** [reason]: why the song failed, or null if it loaded. True when the Host should be told. */
    fun onResult(videoId: String, reason: String?): Boolean {
        if (reason != RESOLVE_ERROR) { songs.clear(); return false }
        songs += videoId
        if (fired || songs.size < LIMIT) return false
        fired = true
        return true
    }

    private companion object { const val LIMIT = 3 }
}
