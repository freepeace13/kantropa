package dev.kinbasco.karaoke.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueManagerTest {
    private fun QueueManager.addAs(id: String, video: String = "UesYMJsMI9E", host: Boolean = false) =
        add(video, "t", "c", 200_000, null, id, id.uppercase(), host)

    @Test fun addsAndAdvancesInOrder() {
        val q = QueueManager()
        val a = (q.addAs("ana") as AddResult.Added).item
        val b = (q.addAs("ben") as AddResult.Added).item
        assertNull(q.current())
        assertEquals(a.id, q.advance()?.id)
        assertEquals(b.id, q.advance()?.id)
        assertNull(q.advance())
        assertEquals(ItemState.DONE, q.get(a.id)?.state)
    }

    @Test fun guestCapCountsOnlyWaitingSongs() {
        val q = QueueManager(guestCap = 2)
        q.addAs("ana"); q.addAs("ana")
        val third = q.addAs("ana")
        assertTrue(third is AddResult.Rejected && third.code == "cap" && third.limit == 2)
        q.advance() // the first song is now playing, so only one is still waiting
        assertTrue(q.addAs("ana") is AddResult.Added)
        assertTrue(q.addAs("host", host = true) is AddResult.Added) // Host has no cap
    }

    @Test fun permissionsAndValidation() {
        val q = QueueManager(guestsCanAdd = false)
        assertEquals(AddResult.Rejected("denied"), q.addAs("ana"))
        assertTrue(q.addAs("host", host = true) is AddResult.Added)
        assertEquals(AddResult.Rejected("bad"), q.add("../../etc", "t", "c", 0, null, "h", "H", true))
    }

    @Test fun onlyOwnerOrHostRemoves() {
        val q = QueueManager()
        val a = (q.addAs("ana") as AddResult.Added).item
        q.addAs("ben")
        assertFalse(q.remove(a.id, "ben", isHost = false))
        assertTrue(q.remove(a.id, "ana", isHost = false))
    }

    @Test fun failedItemsLeaveThePreloadWindow() {
        val q = QueueManager()
        val ids = (1..4).map { (q.addAs("g$it") as AddResult.Added).item.id }
        q.advance()
        q.update(ids[1]) { it.copy(state = ItemState.FAILED) }
        assertEquals(listOf(ids[0], ids[2], ids[3]), q.preloadWindow().map { it.id })
    }

    @Test fun singerDefaultsToWhoeverAddedIt() {
        val q = QueueManager()
        val a = (q.addAs("ana") as AddResult.Added).item
        assertEquals("ANA", a.singer)
        val b = (q.add("UesYMJsMI9E", "t", "c", 0, null, "ana", "ANA", false, singer = " Liza\n") as AddResult.Added).item
        assertEquals("Liza", b.singer)
        assertFalse(q.setSinger(a.id, "Ben", "ben", isHost = false))
        assertTrue(q.setSinger(a.id, "Ben", "ana", isHost = false))
        assertEquals("Ben", q.get(a.id)?.singer)
        assertTrue(q.setSinger(a.id, "  ", "host", isHost = true))
        assertEquals("ANA", q.get(a.id)?.singer)
    }

    @Test fun restorePutsASongBackInItsPlace() {
        val q = QueueManager()
        val ids = (1..4).map { (q.addAs("g$it") as AddResult.Added).item.id }
        q.advance()
        q.update(ids[2]) { it.copy(state = ItemState.READY, progress = 100) }
        assertTrue(q.remove(ids[2], "g3", isHost = false))
        assertEquals(AddResult.Rejected("denied"), q.restore(ids[2], "g1", isHost = false))
        assertTrue(q.restore(ids[2], "g3", isHost = false) is AddResult.Added)
        assertEquals(ids, q.all.map { it.id })
        assertEquals(ItemState.QUEUED, q.get(ids[2])?.state) // preloaded again
        assertEquals(AddResult.Rejected("bad"), q.restore(ids[2], "host", isHost = true)) // only once
    }

    @Test fun restoreNeverLandsBeforeTheCurrentSong() {
        val q = QueueManager()
        val ids = (1..3).map { (q.addAs("g$it") as AddResult.Added).item.id }
        q.advance()
        q.remove(ids[1], "host", isHost = true)
        q.advance() // the third song is now current
        q.restore(ids[1], "host", isHost = true)
        assertEquals(ids[2], q.currentId)
        assertEquals(listOf(ids[1]), q.upcoming().map { it.id })
    }

    @Test fun restoreAfterTheQueueRanOut() {
        val q = QueueManager()
        val ids = (1..2).map { (q.addAs("g$it") as AddResult.Added).item.id }
        q.advance()
        q.remove(ids[1], "host", isHost = true)
        assertNull(q.advance())
        q.restore(ids[1], "host", isHost = true)
        assertEquals(ids[1], q.advance()?.id)
    }

    @Test fun restoreRespectsTheCap() {
        val q = QueueManager(guestCap = 1)
        val a = (q.addAs("ana") as AddResult.Added).item
        q.remove(a.id, "ana", isHost = false)
        q.addAs("ana")
        assertEquals(AddResult.Rejected("cap", 1), q.restore(a.id, "ana", isHost = false))
        assertTrue(q.restore(a.id, "host", isHost = true) is AddResult.Added)
    }

    @Test fun postponeSwapsTheCurrentSongWithTheNext() {
        val q = QueueManager()
        val ids = (1..3).map { (q.addAs("g$it") as AddResult.Added).item.id }
        q.advance()
        assertTrue(q.postponeCurrent())
        assertEquals(ids[1], q.currentId)
        assertEquals(listOf(ids[0], ids[2]), q.upcoming().map { it.id })
        q.update(ids[1]) { it.copy(state = ItemState.PLAYING) }
        assertFalse(q.postponeCurrent()) // already playing
    }

    @Test fun postponeNeedsAnotherSong() {
        val q = QueueManager()
        q.addAs("ana"); q.advance()
        assertFalse(q.postponeCurrent())
    }

    @Test fun thumbnailsAndNames() {
        assertEquals("https://i.ytimg.com/vi/x/mqdefault.jpg", Validation.cleanThumb("https://i.ytimg.com/vi/x/mqdefault.jpg"))
        assertNull(Validation.cleanThumb("https://evil.com/ytimg.com.jpg"))
        assertNull(Validation.cleanThumb("http://i.ytimg.com/x.jpg"))
        assertEquals("Guest", Validation.cleanName("\u0000 "))
        assertEquals(32, Validation.cleanName("x".repeat(50)).length)
    }
}
