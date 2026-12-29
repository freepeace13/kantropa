package dev.kinbasco.karaoke.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class YouTubeConfigTest {
    private val real = File("../config/youtube.json").readText()
    private val root = Json.parseToJsonElement(real).jsonObject
    private val client = root["clients"]!!.jsonArray[0].jsonObject

    private fun with(key: String, value: JsonElement) = JsonObject(root + (key to value)).toString()
    private fun withClient(key: String, value: JsonElement) = with("clients", JsonArray(listOf(JsonObject(client + (key to value)))))
    private fun app(latest: String, minimum: String) = with("app", JsonObject(mapOf("latest" to JsonPrimitive(latest), "minimum" to JsonPrimitive(minimum))))
    private fun clients(n: Int) = with("clients", JsonArray((1..n).map { JsonObject(client + ("name" to JsonPrimitive("CLIENT_$it"))) }))
    private fun channels(vararg names: String) = with("karaokeChannels", JsonArray(names.map(::JsonPrimitive)))

    private fun accepts(text: String) { YouTubeConfig.parse(text) }
    private fun rejects(text: String) { assertThrows(text, IllegalArgumentException::class.java) { YouTubeConfig.parse(text) } }

    @Test fun theRealFileIsValid() {
        val c = YouTubeConfig.parse(real)
        assertTrue(c.clients.isNotEmpty())
        assertEquals(c.karaokeChannels.map { it.lowercase() }, c.karaokeChannels) // the ranking compares lowercase names
    }

    @Test fun skipsFieldsItDoesntKnow() {
        accepts(with("later", JsonPrimitive("x")))
        accepts(withClient("later", JsonPrimitive(1)))
    }

    @Test fun rejectsBrokenJson() {
        listOf("", "<html>404</html>", "[]", "null", real.dropLast(5)).forEach(::rejects)
        rejects(JsonObject(root - "clients").toString())
    }

    @Test fun checksFormatAndRevision() {
        listOf(0, 2).forEach { rejects(with("format", JsonPrimitive(it))) }
        listOf(JsonPrimitive(0), JsonPrimitive(-1), JsonPrimitive(1.5), JsonPrimitive("x"), JsonNull).forEach { rejects(with("revision", it)) }
    }

    @Test fun checksAppVersions() {
        accepts(app("0.10.0", "0.9.0"))
        listOf("0.3" to "0.2.0", "0.3.0" to "v0.2.0", "0.3.0-debug" to "0.2.0", "0.2.0" to "0.3.0", "0.3.0" to "99999999999.0.0")
            .forEach { (latest, minimum) -> rejects(app(latest, minimum)) }
    }

    @Test fun checksClientList() {
        accepts(clients(6))
        rejects(clients(0))
        rejects(clients(7))
        rejects(with("clients", JsonArray(listOf(client, client))))
    }

    @Test fun checksClientFields() {
        accepts(withClient("name", JsonPrimitive("TVHTML5")))
        listOf("X", "ios", "A".repeat(31), "WEB\n").forEach { rejects(withClient("name", JsonPrimitive(it))) }
        listOf("", "1234", "5a").forEach { rejects(withClient("id", JsonPrimitive(it))) }
        listOf("", "1 2", "1".repeat(41)).forEach { rejects(withClient("version", JsonPrimitive(it))) }
        for (key in listOf("make", "model", "os", "osVersion")) {
            accepts(withClient(key, JsonPrimitive("x".repeat(60))))
            listOf("", "é", "a\tb", "x".repeat(61)).forEach { rejects(withClient(key, JsonPrimitive(it))) }
        }
        accepts(withClient("userAgent", JsonPrimitive("x".repeat(300))))
        listOf("", "ok\r\nCookie: a=b", "x".repeat(301)).forEach { rejects(withClient("userAgent", JsonPrimitive(it))) }
        listOf(21, 99).forEach { accepts(withClient("androidSdkVersion", JsonPrimitive(it))) }
        listOf(20, 100).forEach { rejects(withClient("androidSdkVersion", JsonPrimitive(it))) }
    }

    @Test fun checksSearchAndChannels() {
        rejects(with("search", JsonObject(mapOf("clientVersion" to JsonPrimitive("2 0")))))
        accepts(channels())
        accepts(channels(*Array(100) { "x".repeat(80) }))
        rejects(channels(*Array(101) { "x" }))
        rejects(channels("x".repeat(81)))
    }

    @Test fun comparesVersionsByNumber() {
        assertTrue(AppVersion.parse("0.9.0")!! < AppVersion.parse("0.10.0")!!)
        assertEquals(AppVersion.parse("0.2.0"), AppVersion.ofBuild("0.2.0-debug"))
    }

    // ------------------------------------------------------------ update notice

    private val app = YouTubeConfig.AppVersions(latest = "0.3.0", minimum = "0.2.0")
    private val tapped = 1_800_000_000_000L
    private val week = 7 * 24 * 60 * 60_000L
    private val available = UpdateNotice.Available("0.3.0")

    /** The notice for a host who tapped Later on [version] at [at]. */
    private fun after(version: String?, at: Long?, now: Long, installed: String = "0.2.0", app: YouTubeConfig.AppVersions = this.app) =
        UpdateNotice.of(installed, app, laterVersion = version, laterAt = at, now = now)

    private fun first(installed: String, app: YouTubeConfig.AppVersions = this.app) = after(null, null, tapped, installed, app)

    @Test fun noNoticeForTheLatestVersionOrNewer() {
        listOf("0.3.0", "0.3.0-debug", "0.10.0").forEach { assertNull(it, first(it)) }
    }

    @Test fun offersANewerVersion() {
        listOf("0.2.0", "0.2.0-debug").forEach { assertEquals(it, available, first(it)) }
        assertEquals(UpdateNotice.Available("0.10.0"), first("0.9.0", app.copy(latest = "0.10.0")))
    }

    @Test fun laterHidesTheNoticeForSevenDays() {
        assertNull(after("0.3.0", tapped, now = tapped))
        assertNull(after("0.3.0", tapped, now = tapped + week - 1))
        assertEquals(available, after("0.3.0", tapped, now = tapped + week))
    }

    @Test fun laterHidesOlderVersionsButNotNewerOnes() {
        assertNull(after("0.4.0", tapped, now = tapped + 1))
        assertEquals(UpdateNotice.Available("0.10.0"), after("0.9.0", tapped, now = tapped + 1, app = app.copy(latest = "0.10.0")))
    }

    @Test fun aClockMovedBackShowsTheNotice() {
        assertEquals(available, after("0.3.0", tapped, now = tapped - 1))
    }

    @Test fun unreadableLaterShowsTheNotice() {
        assertEquals(available, after("soon", tapped, now = tapped + 1))
        assertEquals(available, after(null, tapped, now = tapped + 1))
        assertEquals(available, after("0.3.0", null, now = tapped + 1))
    }

    @Test fun laterNeverHidesANeededUpdate() {
        assertEquals(UpdateNotice.Needed, first("0.1.0"))
        assertEquals(UpdateNotice.Needed, after("0.3.0", tapped, now = tapped + 1, installed = "0.1.0"))
    }
}
