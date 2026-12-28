package dev.kinbasco.karaoke.domain

/**
 * Karaoke search filtering and ranking (media-playback-search §4.3). Pure, so it can be tuned
 * with unit tests. The channel allowlist comes from the remote config later; these are defaults.
 */
object SearchRanking {
    data class Candidate(val videoId: String, val title: String, val channel: String, val lengthText: String?, val badges: List<String>)
    data class Ranked(val videoId: String, val title: String, val channel: String, val durationMs: Long, val score: Int)

    var channelAllowlist: Set<String> = setOf("sing king", "karafun", "atomic karaoke", "zoom karaoke", "karaoke version", "stingray karaoke", "the karaoke channel")

    /** "4:05" or "1:02:03" → ms; null for live streams (no length). */
    fun parseLength(text: String?): Long? {
        val parts = text?.split(":")?.map { it.trim().toIntOrNull() ?: return null } ?: return null
        if (parts.isEmpty() || parts.size > 3) return null
        return parts.fold(0L) { acc, p -> acc * 60 + p } * 1000
    }

    fun rank(items: List<Candidate>): List<Ranked> = items.mapNotNull { c ->
        val ms = parseLength(c.lengthText) ?: return@mapNotNull null // live or upcoming
        if (ms < 60_000 || ms > 12 * 60_000) return@mapNotNull null // Shorts and long mixes
        if (c.badges.any { it.equals("LIVE", ignoreCase = true) }) return@mapNotNull null
        val t = c.title.lowercase()
        var score = 0
        if (c.channel.lowercase() in channelAllowlist) score += 3
        val karaokeWord = listOf("karaoke", "instrumental", "minus one").any { it in t }
        if (karaokeWord) score += 2
        if (!karaokeWord && listOf("cover", "reaction", "live", "lyrics video", "lyric video").any { it in t }) score -= 3
        Ranked(c.videoId, c.title, c.channel, ms, score)
    }.withIndex().sortedWith(compareByDescending<IndexedValue<Ranked>> { it.value.score }.thenBy { it.index }).map { it.value }

    fun thumbFor(videoId: String) = "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"
}
