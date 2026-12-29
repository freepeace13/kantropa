package dev.kinbasco.karaoke.domain

import dev.kinbasco.karaoke.domain.VersionLine.Below.AFTER_ROOM
import dev.kinbasco.karaoke.domain.VersionLine.Below.NOTHING
import dev.kinbasco.karaoke.domain.VersionLine.Below.UPDATE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class DebugReportTest {
    private val hour = 60 * 60_000L
    private fun line(installed: String = "0.3.0", validAt: Long? = null, now: Long = hour, waiting: Boolean = false, inRoom: Boolean = false) =
        VersionLine.of(installed, "0.3.0", validAt, now, waiting, inRoom)

    @Test fun confirmedLatest() {
        for (inRoom in listOf(false, true)) {
            assertEquals(VersionLine("Version 0.3.0 (latest)", NOTHING), line(validAt = 0, inRoom = inRoom)) // exactly an hour
            assertEquals(VersionLine("Version 0.4.0-debug (latest)", NOTHING), line("0.4.0-debug", validAt = 0, inRoom = inRoom))
        }
    }

    @Test fun aKnownNewerVersionShowsWhateverTheCheckDoes() {
        for (validAt in listOf(null, 0L)) for (waiting in listOf(false, true)) {
            assertEquals(VersionLine("Version 0.2.0", UPDATE), line("0.2.0", validAt, waiting = waiting))
            assertEquals(VersionLine("Version 0.2.0", AFTER_ROOM), line("0.2.0", validAt, waiting = waiting, inRoom = true))
        }
    }

    @Test fun notConfirmed() {
        assertEquals(VersionLine("Version 0.3.0", UPDATE), line())
        assertEquals(VersionLine("Version 0.3.0", UPDATE), line(validAt = 0, now = hour + 1))
        assertEquals(VersionLine("Version 0.3.0", NOTHING), line(waiting = true))
        assertEquals(VersionLine("Version 0.3.0", NOTHING), line(inRoom = true))
    }

    private val report = DebugReport("0.3.0-debug", 300, 7, SettingsSource.DOWNLOADED, 0, "TECNO", "KJ8", "14", 34,
        "Wi-Fi", SongError("RESOLVE_ERROR", "dQw4w9WgXcQ", 0), now = 5 * 60_000L)

    @Test fun holdsEveryField() {
        assertEquals("""
            Version: 0.3.0-debug (300)
            YouTube settings: revision 7, downloaded
            Last settings check: 5 min ago
            Phone: TECNO KJ8, Android 14 (API 34)
            Network: Wi-Fi
            Last song error: RESOLVE_ERROR, dQw4w9WgXcQ, 5 min ago
        """.trimIndent(), report.text())
    }

    @Test fun handlesMissingValues() {
        val fields = report.copy(validAt = null, songError = null).fields().toMap()
        assertEquals("not since the app started", fields["Last settings check"])
        assertEquals("none", fields["Last song error"])
    }

    @Test fun agoIsReadable() {
        assertEquals(listOf("just now", "1 min ago", "59 min ago", "1 h ago", "25 h ago"),
            listOf(59_999L, 60_000L, hour - 1, hour, 25 * hour).map(::ago))
    }

    @Test fun theIssueAddressCarriesTheWholeReport() {
        val odd = report.copy(manufacturer = "A&B", model = "ñ #1+ 50%")
        val url = odd.issueUrl()
        assertTrue(url.startsWith("https://github.com/freepeace13/kantropa/issues/new?body=What%20happened%3F"))
        assertEquals(odd.feedbackBody(), URLDecoder.decode(url.substringAfter("?body="), "UTF-8"))
        assertTrue(odd.feedbackBody().endsWith(odd.text()))
        assertEquals("Kantropa 0.3.0-debug feedback", odd.feedbackSubject())
    }
}
