package dev.kinbasco.karaoke.domain

import java.net.URLEncoder

/** Where the YouTube settings in use came from. A downloaded copy counts as saved after a restart. */
enum class SettingsSource(val label: String) { BUILT_IN("built-in"), SAVED("saved"), DOWNLOADED("downloaded") }

/** The latest song download that failed. [at]: on the same clock as [DebugReport.now]. */
data class SongError(val reason: String, val videoId: String, val at: Long)

/** The version in About, and what goes below it. */
data class VersionLine(val text: String, val below: Below) {
    enum class Below { NOTHING, UPDATE, AFTER_ROOM }

    companion object {
        private const val CONFIRMED_MS = 60 * 60_000L

        /**
         * [latest]: the newest version the settings in use name. [validAt]: when GitHub last gave a valid file, on the
         * same clock as [now]. [waiting]: a check is running and hasn't used up its 6 s. No Update button in a room,
         * because installing closes it.
         */
        fun of(installed: String, latest: String, validAt: Long?, now: Long, waiting: Boolean, inRoom: Boolean): VersionLine {
            val mine = AppVersion.ofBuild(installed)
            val newest = AppVersion.parse(latest)
            val outdated = mine != null && newest != null && mine < newest
            val confirmed = mine != null && newest != null && validAt != null && now - validAt <= CONFIRMED_MS
            val text = "Version $installed"
            return when {
                outdated -> VersionLine(text, if (inRoom) Below.AFTER_ROOM else Below.UPDATE)
                confirmed -> VersionLine("$text (latest)", Below.NOTHING)
                waiting || inRoom -> VersionLine(text, Below.NOTHING)
                else -> VersionLine(text, Below.UPDATE)
            }
        }
    }
}

/**
 * What About shows, and what feedback carries. Never put guest names, search text, song titles or IP addresses in it.
 * [validAt], [songError] and [now] are on the same clock, in ms.
 */
data class DebugReport(
    val version: String, val versionCode: Long, val revision: Int, val source: SettingsSource, val validAt: Long?,
    val manufacturer: String, val model: String, val android: String, val api: Int,
    val network: String, val songError: SongError?, val now: Long,
) {
    fun fields(): List<Pair<String, String>> = listOf(
        "Version" to "$version ($versionCode)",
        "YouTube settings" to "revision $revision, ${source.label}",
        "Last settings check" to (validAt?.let { ago(now - it) } ?: "not since the app started"),
        "Phone" to "$manufacturer $model, Android $android (API $api)",
        "Network" to network,
        "Last song error" to (songError?.let { "${it.reason}, ${it.videoId}, ${ago(now - it.at)}" } ?: "none"),
    )

    fun text(): String = fields().joinToString("\n") { (label, value) -> "$label: $value" }

    fun feedbackSubject() = "Kantropa $version feedback"

    fun feedbackBody() = "What happened?\n\n\n\n${text()}"

    /** A new GitHub issue with the report filled in. GitHub gets the report as soon as the page opens. */
    fun issueUrl() = "$ISSUES?body=${URLEncoder.encode(feedbackBody(), "UTF-8").replace("+", "%20")}"

    companion object {
        const val ISSUES = "https://github.com/freepeace13/kantropa/issues/new"
    }
}

internal fun ago(ms: Long): String {
    val min = ms / 60_000
    return when {
        min < 1 -> "just now"
        min < 60 -> "$min min ago"
        else -> "${min / 60} h ago"
    }
}
