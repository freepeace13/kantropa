package dev.kinbasco.karaoke.media

import dev.kinbasco.karaoke.domain.RESOLVE_ERROR
import dev.kinbasco.karaoke.domain.SettingsSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class ConfigStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val real = File("../config/youtube.json").readText()
    private val saved by lazy { File(tmp.root, "youtube.json") }
    private var time = 0L
    @Volatile private var downloads = 0
    private var published: () -> String = { throw IOException("offline") }

    private fun file(revision: Int) = real.replace(Regex("\"revision\": [0-9]+"), "\"revision\": $revision")
    private fun store(builtIn: Int = 5) = ConfigStore(file(builtIn), saved, { time }, waitMs = 300, download = { downloads++; published() })

    /** Waits for the check that check() or checkIfOld() started. */
    private suspend fun ConfigStore.settled() = running?.join()
    private val ConfigStore.revision get() = config.value.revision
    private fun refused() = FetchException(RESOLVE_ERROR, "403")

    @Test fun startsWithTheNewerOfBuiltInAndSaved() {
        assertEquals(5, store().revision)
        saved.writeText(file(6))
        assertEquals(6, store().revision)
        assertEquals(7, store(builtIn = 7).revision)
        saved.writeText("half a fi")
        assertEquals(5, store().revision)
    }

    @Test fun aNewerDownloadIsUsedAndSaved() = runBlocking {
        published = { file(6) }
        val s = store()
        s.check(); s.settled()
        assertEquals(6, s.revision)
        assertEquals(6, store().revision)
    }

    @Test fun aBadOrOlderDownloadChangesNothing() = runBlocking {
        val s = store()
        val bad = file(9).replace("\"VISIONOS\"", "\"vision os\"")
        for (p in listOf<() -> String>({ throw IOException("offline") }, { "<html>" }, { bad }, { file(4) }, { file(5) })) {
            published = p
            s.check(); s.settled()
            assertEquals(5, s.revision)
            assertFalse(saved.exists())
        }
    }

    @Test fun aRoomChecksOnlyAfterAnHour() = runBlocking {
        val s = store()
        s.check(); s.settled() // no answer, so it doesn't count
        published = { file(5) }
        s.checkIfOld(); s.settled()
        assertEquals(2, downloads)
        time = 60 * 60_000L
        s.checkIfOld(); s.settled()
        assertEquals(2, downloads)
        time++
        s.checkIfOld(); s.settled()
        assertEquals(3, downloads)
    }

    @Test fun retriesOnceWithANewerFile() = runBlocking {
        published = { file(6) }
        val used = mutableListOf<Int>()
        val e = runCatching { store().retrying { used += it.revision; throw refused() } }.exceptionOrNull()
        assertEquals(listOf(5, 6), used)
        assertTrue(e is FetchException)
    }

    @Test fun retriesIfAFileArrivedMeanwhile() = runBlocking {
        published = { file(6) }
        val s = store()
        val result = s.retrying { if (it.revision == 5) { s.check(); s.settled(); throw RefusedException("HTTP 400") } else "ok" }
        assertEquals("ok", result)
        assertEquals(1, downloads)
    }

    @Test fun checksOnceInTenMinutesAndDoesntRetryWithoutANewerFile() = runBlocking {
        val s = store()
        var tries = 0
        suspend fun fail() = runCatching { s.retrying { tries++; throw refused() } }
        fail(); fail()
        assertEquals(2, tries)
        assertEquals(1, downloads)
        time = 10 * 60_000L + 1
        fail()
        assertEquals(2, downloads)
    }

    @Test(timeout = 5000) fun aStuckCheckHoldsNothingUpForLong() = runBlocking {
        val release = CountDownLatch(1)
        published = { release.await(); file(6) }
        val s = store()
        s.check()
        repeat(2) { assertTrue(runCatching { s.retrying { throw refused() } }.exceptionOrNull() is FetchException) }
        assertEquals("ok", s.retrying { "ok" })
        assertEquals(1, downloads)
        release.countDown()
        s.settled()
        assertEquals(6, s.revision) // late, but used from the next song
    }

    @Test(timeout = 5000) fun aFailedSongUsesTheCheckAlreadyRunning() = runBlocking {
        published = { Thread.sleep(50); file(6) }
        val s = store()
        s.check()
        assertEquals("ok", s.retrying { if (it.revision == 5) throw refused() else "ok" })
        assertEquals(1, downloads)
    }

    @Test fun otherFailuresDontCheck() = runBlocking {
        val s = store()
        for (e in listOf(IOException("offline"), FetchException("NETWORK", ""), FetchException("UNAVAILABLE", ""), FetchException("AGE_RESTRICTED", "")))
            assertEquals(e, runCatching { s.retrying { throw e } }.exceptionOrNull())
        assertEquals(0, downloads)
    }

    @Test fun saysWhereTheSettingsCameFrom() = runBlocking {
        published = { file(6) }
        val s = store()
        assertEquals(SettingsSource.BUILT_IN, s.status.value.source)
        s.check(); s.settled()
        assertEquals(SettingsSource.DOWNLOADED, s.status.value.source)
        assertEquals(SettingsSource.SAVED, store().status.value.source)
    }

    @Test fun onlyAValidAnswerConfirms() = runBlocking {
        val s = store()
        time = 10
        for (p in listOf<() -> String>({ throw IOException("offline") }, { "<html>" })) {
            published = p
            s.check(); s.settled()
            assertEquals(null, s.status.value.validAt)
        }
        published = { file(5) } // the same revision is an answer too
        time = 20
        s.check(); s.settled()
        assertEquals(ConfigStatus(SettingsSource.BUILT_IN, 20, checking = false), s.status.value)
        published = { "<html>" }
        time = 30
        s.check(); s.settled()
        assertEquals(20L, s.status.value.validAt)
    }

    @Test(timeout = 5000) fun saysWhileACheckIsRunning() = runBlocking {
        val release = CountDownLatch(1)
        published = { release.await(); throw IOException("offline") }
        val s = store()
        assertFalse(s.status.value.checking)
        s.check()
        assertTrue(s.status.value.checking)
        release.countDown(); s.settled()
        assertFalse(s.status.value.checking)
    }

    // ------------------------------------------------------------ the download itself

    /** Answers one request with [send], and returns what [ConfigStore.httpGet] makes of it. */
    private fun get(timeoutMs: Int = 2000, send: (java.io.OutputStream) -> Unit): String =
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                runCatching {
                    server.accept().use { s ->
                        val r = s.getInputStream().bufferedReader()
                        while (r.readLine().isNotEmpty()) Unit
                        send(s.getOutputStream())
                    }
                }
            }
            ConfigStore.httpGet("http://127.0.0.1:${server.localPort}/", timeoutMs)
        }

    private fun java.io.OutputStream.text(s: String) { write(s.toByteArray()); flush() }

    @Test fun downloadsAFile() {
        assertEquals("héllo", get { it.text("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\nhéllo") })
    }

    @Test fun refusesErrorsRedirectsAndBigFiles() {
        assertThrows(IOException::class.java) { get { it.text("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n") } }
        assertThrows(IOException::class.java) { get { it.text("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:1/\r\nContent-Length: 0\r\n\r\n") } }
        assertThrows(IOException::class.java) { get { it.text("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n" + "x".repeat(ConfigStore.MAX_BYTES + 1)) } }
    }

    @Test(timeout = 5000) fun givesUpOnADripFeed() {
        assertThrows(IOException::class.java) {
            get(timeoutMs = 400) { out ->
                out.text("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n")
                repeat(100) { out.text("x"); Thread.sleep(50) }
            }
        }
    }

    @Test(timeout = 5000) fun givesUpOnASilentServer() {
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server -> // connects, then never says a word
            for (scheme in listOf("http", "https"))
                assertThrows(scheme, IOException::class.java) { ConfigStore.httpGet("$scheme://127.0.0.1:${server.localPort}/", 300) }
        }
    }
}
