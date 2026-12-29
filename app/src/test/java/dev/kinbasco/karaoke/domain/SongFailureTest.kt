package dev.kinbasco.karaoke.domain

import dev.kinbasco.karaoke.domain.SongFailure.AGE_CHECK
import dev.kinbasco.karaoke.domain.SongFailure.NO_ANSWER
import dev.kinbasco.karaoke.domain.SongFailure.REFUSED
import dev.kinbasco.karaoke.domain.SongFailure.UNAVAILABLE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongFailureTest {
    @Test fun theFirstMatchingRowDecides() {
        assertEquals("AGE_RESTRICTED", SongFailure.reasonFor(listOf(UNAVAILABLE, NO_ANSWER, REFUSED, AGE_CHECK)))
        assertEquals("RESOLVE_ERROR", SongFailure.reasonFor(listOf(UNAVAILABLE, NO_ANSWER, REFUSED)))
        assertEquals("NETWORK", SongFailure.reasonFor(listOf(UNAVAILABLE, NO_ANSWER)))
        assertEquals("UNAVAILABLE", SongFailure.reasonFor(listOf(UNAVAILABLE)))
    }

    @Test fun readsPlayability() {
        assertEquals(AGE_CHECK, SongFailure.ofPlayability("LOGIN_REQUIRED", "Sign in to confirm your age"))
        assertEquals(REFUSED, SongFailure.ofPlayability("LOGIN_REQUIRED", "Sign in to confirm you’re not a bot"))
        assertEquals(REFUSED, SongFailure.ofPlayability("MISSING", ""))
        assertEquals(UNAVAILABLE, SongFailure.ofPlayability("LOGIN_REQUIRED", "This is a private video"))
        for (text in listOf(
            "The following content is not available on this app. Watch on the latest version of YouTube.",
            "YouTube is no longer supported in this application or device.",
        )) assertEquals(REFUSED, SongFailure.ofPlayability("UNPLAYABLE", text))
        assertEquals(UNAVAILABLE, SongFailure.ofPlayability("UNPLAYABLE", "The uploader has not made this video available in your country"))
        assertEquals(UNAVAILABLE, SongFailure.ofPlayability("ERROR", "Video unavailable"))
    }

    @Test fun tellsTheHostOnceAfterThreeDifferentSongs() {
        val s = RefusalStreak()
        assertFalse(s.onResult("a", RESOLVE_ERROR))
        assertFalse(s.onResult("a", RESOLVE_ERROR)) // the same song again
        assertFalse(s.onResult("b", RESOLVE_ERROR))
        assertTrue(s.onResult("c", RESOLVE_ERROR))
        listOf("d", "e", "f", "g").forEach { assertFalse(s.onResult(it, RESOLVE_ERROR)) }
    }

    @Test fun aLoadedSongOrAnotherReasonBreaksTheRow() {
        for (other in listOf(null, "NETWORK")) {
            val s = RefusalStreak()
            s.onResult("a", RESOLVE_ERROR); s.onResult("b", RESOLVE_ERROR)
            assertFalse(s.onResult("c", other))
            assertFalse(s.onResult("d", RESOLVE_ERROR))
        }
    }
}
