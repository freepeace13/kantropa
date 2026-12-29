package dev.kinbasco.karaoke.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchRankingTest {
    private fun c(id: String, title: String, channel: String = "x", len: String? = "4:00", badges: List<String> = emptyList()) =
        SearchRanking.Candidate(id.padEnd(11, '_'), title, channel, len, badges)

    @Test fun parsesLengths() {
        assertEquals(245_000L, SearchRanking.parseLength("4:05"))
        assertEquals(3_723_000L, SearchRanking.parseLength("1:02:03"))
        assertNull(SearchRanking.parseLength(null))
        assertNull(SearchRanking.parseLength("LIVE"))
    }

    @Test fun filtersAndRanks() {
        val out = SearchRanking.rank(listOf(
            c("cover", "Dancing Queen (Cover)"),
            c("short", "Dancing Queen karaoke", len = "0:45"),
            c("live", "Dancing Queen karaoke", len = null),
            c("plain", "Dancing Queen"),
            c("karaoke", "Dancing Queen (Karaoke Version)"),
            c("singking", "Dancing Queen (Karaoke Version)", channel = "Sing King"),
        ), channels = listOf("sing king"))
        assertEquals(listOf("singking", "karaoke", "plain", "cover"), out.map { it.videoId.trimEnd('_') })
    }

    @Test fun onlyListedChannelsRankHigher() {
        val items = listOf(c("other", "Dancing Queen (Karaoke Version)"), c("singking", "Dancing Queen (Karaoke Version)", channel = "Sing King"))
        assertEquals("other", SearchRanking.rank(items, emptyList()).first().videoId.trimEnd('_'))
    }
}
