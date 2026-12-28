package dev.kinbasco.karaoke.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MediaCacheTest {
    @get:Rule val tmp = TemporaryFolder()
    private val song = "UesYMJsMI9E"

    private fun MediaCache.put(videoId: String) {
        dir(videoId).mkdirs()
        videoFile(videoId).writeText("v")
        File(audioFile(videoId).path + ".part").writeText("140:1") // still downloading
    }

    @Test fun endingARoomLeavesNothingBehind() {
        val c = MediaCache.forRoom(tmp.root)
        c.put(song)
        c.delete()
        assertEquals(emptyList<File>(), tmp.root.walk().filter { it.isFile }.toList())
    }

    @Test fun aClosingRoomKeepsTheNextRoomsSongs() {
        val old = MediaCache.forRoom(tmp.root)
        old.put(song)
        val new = MediaCache.forRoom(tmp.root)
        new.put(song)
        old.delete()
        assertFalse(old.videoFile(song).exists())
        assertTrue(new.videoFile(song).exists())
    }

    @Test fun leftoversGoButOtherFilesStay() {
        MediaCache.forRoom(tmp.root).put(song)
        File(tmp.root, "songs/$song").mkdirs() // layout of older versions
        File(tmp.root, "songs/$song/video.mp4").writeText("v")
        val other = tmp.newFile("other")
        MediaCache.deleteLeftovers(tmp.root)
        assertEquals(listOf(other), tmp.root.walk().filter { it.isFile }.toList())
    }
}
