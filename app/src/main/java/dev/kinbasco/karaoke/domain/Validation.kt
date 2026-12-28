package dev.kinbasco.karaoke.domain

import java.net.URI

/** Input validation for everything a Guest sends (stream-resolver-and-room-rules §6.3). */
object Validation {
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val THUMB_HOSTS = listOf("ytimg.com", "ggpht.com", "googleusercontent.com")
    private val ROOM_CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    /** Video IDs become cache folder names, so anything else is rejected outright. */
    fun isVideoId(s: String): Boolean = VIDEO_ID.matches(s)

    /** https only, on YouTube's image hosts (exact or subdomain), no port, no user info. */
    fun cleanThumb(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        if (u.scheme != "https" || u.port != -1 || u.userInfo != null) return null
        val host = u.host?.lowercase() ?: return null
        return if (THUMB_HOSTS.any { host == it || host.endsWith(".$it") }) url else null
    }

    fun cleanName(raw: String, fallback: String = "Guest"): String =
        raw.filterNot { it.isISOControl() }.trim().take(32).ifEmpty { fallback }

    fun cleanText(raw: String, max: Int = 200): String = raw.filterNot { it.isISOControl() }.trim().take(max)

    fun cleanGuestId(raw: String): String? = raw.takeIf { Regex("^[A-Za-z0-9-]{6,40}$").matches(it) }

    /** 6 characters without 0/O or 1/I/L (§6.7). */
    fun newRoomCode(random: java.util.Random = java.security.SecureRandom()): String =
        (1..6).map { ROOM_CODE_ALPHABET[random.nextInt(ROOM_CODE_ALPHABET.length)] }.joinToString("")
}
