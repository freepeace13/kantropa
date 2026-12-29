package dev.kinbasco.karaoke.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One InnerTube client identity (stream-resolver-and-room-rules §3.1, profiles as in the probe). */
@Serializable
data class ClientProfile(
    val name: String, val id: String, val version: String, val make: String, val model: String,
    val os: String, val osVersion: String, @SerialName("userAgent") val ua: String, val androidSdkVersion: Int? = null,
)

/**
 * The YouTube settings in config/youtube.json (remote YouTube config spec). Only [parse] makes one from
 * outside data. It can't carry addresses, on-screen text or code: those stay fixed in the app.
 */
@Serializable
data class YouTubeConfig(
    val format: Int,
    val revision: Int,
    val app: AppVersions,
    val clients: List<ClientProfile>,
    val search: Search,
    val karaokeChannels: List<String>,
) {
    @Serializable data class AppVersions(val latest: String, val minimum: String)
    @Serializable data class Search(val clientVersion: String)

    /** The broken rule, or null if every value is allowed. */
    private fun problem(): String? {
        val latest = AppVersion.parse(app.latest)
        val minimum = AppVersion.parse(app.minimum)
        return when {
            format != 1 -> "format"
            revision < 1 -> "revision"
            latest == null || minimum == null || minimum > latest -> "app"
            clients.size !in 1..6 || clients.distinctBy { it.name }.size != clients.size -> "clients"
            !VERSION.matches(search.clientVersion) -> "search.clientVersion"
            karaokeChannels.size > 100 || karaokeChannels.any { it.isBlank() || it.length > 80 } -> "karaokeChannels"
            else -> clients.firstNotNullOfOrNull { c -> clientProblem(c)?.let { "$it of client ${c.name.take(30)}" } }
        }
    }

    private fun clientProblem(c: ClientProfile): String? = when {
        !CLIENT_NAME.matches(c.name) -> "name"
        !CLIENT_ID.matches(c.id) -> "id"
        !VERSION.matches(c.version) -> "version"
        listOf(c.make, c.model, c.os, c.osVersion).any { !printable(it, 60) } -> "device"
        !printable(c.ua, 300) -> "userAgent"
        c.androidSdkVersion != null && c.androidSdkVersion !in 21..99 -> "androidSdkVersion"
        else -> null
    }

    companion object {
        private val CLIENT_NAME = Regex("[A-Z0-9_]{2,30}")
        private val CLIENT_ID = Regex("[0-9]{1,3}")
        private val VERSION = Regex("[A-Za-z0-9._-]{1,40}")
        private val json = Json { ignoreUnknownKeys = true } // format 1 may gain optional fields

        /** Printable ASCII only: a line break in a user agent would add an HTTP header. */
        private fun printable(s: String, max: Int) = s.length in 1..max && s.all { it in ' '..'~' }

        /** The whole file or nothing: one bad value throws [IllegalArgumentException]. */
        fun parse(text: String): YouTubeConfig {
            val config = json.decodeFromString<YouTubeConfig>(text) // SerializationException is an IllegalArgumentException
            config.problem()?.let { throw IllegalArgumentException("invalid $it") }
            return config
        }
    }
}

/** X.Y.Z. Development builds end in "-debug", which doesn't count when comparing. */
data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion) = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })

    companion object {
        private val FORM = Regex("([0-9]{1,5})\\.([0-9]{1,5})\\.([0-9]{1,5})")

        fun parse(s: String): AppVersion? =
            FORM.matchEntire(s)?.destructured?.let { (x, y, z) -> AppVersion(x.toInt(), y.toInt(), z.toInt()) }

        fun ofBuild(versionName: String): AppVersion? = parse(versionName.removeSuffix("-debug"))
    }
}

/** What the start screen says about updates. */
sealed interface UpdateNotice {
    data class Available(val version: String) : UpdateNotice
    data object Needed : UpdateNotice

    companion object {
        private const val LATER_MS = 7 * 24 * 60 * 60_000L

        /**
         * [laterVersion] and [laterAt]: the version the host last answered "Later" to, and when. That hides it and
         * older ones for 7 days, but never [Needed]. The times are wall-clock ms, so they outlast a restart of the
         * phone; if the clock was moved back to before [laterAt], the notice shows.
         */
        fun of(installed: String, app: YouTubeConfig.AppVersions, laterVersion: String?, laterAt: Long?, now: Long): UpdateNotice? {
            val mine = AppVersion.ofBuild(installed) ?: return null
            val latest = AppVersion.parse(app.latest) ?: return null
            val minimum = AppVersion.parse(app.minimum) ?: return null
            val later = laterVersion?.let(AppVersion::parse)
            val hidden = later != null && laterAt != null && latest <= later && now - laterAt in 0 until LATER_MS
            return when {
                mine < minimum -> Needed
                mine >= latest || hidden -> null
                else -> Available(app.latest)
            }
        }
    }
}
