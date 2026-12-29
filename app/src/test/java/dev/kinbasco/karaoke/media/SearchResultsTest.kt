package dev.kinbasco.karaoke.media

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SearchResultsTest {
    private fun read(json: String) = searchResults(Json.parseToJsonElement(json).jsonObject, 20)

    @Test fun findsVideos() {
        val video = """{"videoRenderer":{"videoId":"UesYMJsMI9E","title":{"runs":[{"text":"Song"}]},"lengthText":{"simpleText":"4:05"}}}"""
        val v = read("""{"estimatedResults":"9","contents":{"list":[{"adRenderer":{}},$video]}}""").single()
        assertEquals(listOf("UesYMJsMI9E", "Song", "4:05"), listOf(v.videoId, v.title, v.lengthText))
    }

    @Test fun nothingFoundIsAnEmptyList() {
        assertEquals(emptyList<RawVideo>(), read("""{"estimatedResults":"0","contents":{"list":[{"backgroundPromoRenderer":{}}]}}"""))
    }

    @Test fun onlyOtherResultsIsAnEmptyList() {
        for (item in listOf(""""channelRenderer":{}""", """"playlistRenderer":{}""", """"lockupViewModel":{"contentType":"LOCKUP_CONTENT_TYPE_PLAYLIST"}"""))
            assertEquals(item, emptyList<RawVideo>(), read("""{"estimatedResults":"12","contents":{"list":[{$item}]}}"""))
    }

    @Test fun videosInANewBoxAreARefusal() {
        val json = """{"estimatedResults":"12","contents":{"list":[{"channelRenderer":{}},{"lockupViewModel":{"contentType":"LOCKUP_CONTENT_TYPE_VIDEO"}}]}}"""
        assertThrows(RefusedException::class.java) { read(json) }
    }

    @Test fun anUnknownLayoutIsARefusal() {
        for (json in listOf("{}", """{"estimatedResults":"9","contents":{"list":[{"newRenderer":{"videoId":"UesYMJsMI9E"}}]}}"""))
            assertThrows(json, RefusedException::class.java) { read(json) }
    }
}
