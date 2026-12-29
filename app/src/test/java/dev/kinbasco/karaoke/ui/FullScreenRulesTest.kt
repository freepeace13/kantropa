package dev.kinbasco.karaoke.ui

import dev.kinbasco.karaoke.ui.Hold.LANDSCAPE
import dev.kinbasco.karaoke.ui.Hold.NONE
import dev.kinbasco.karaoke.ui.Hold.PORTRAIT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullScreenRulesTest {
    @Test fun aPhoneFollowsHowItIsHeld() {
        assertTrue(isFullScreen(NONE, landscape = true, followsRotation = true))
        assertFalse(isFullScreen(NONE, landscape = false, followsRotation = true))
    }

    @Test fun theButtonWinsUntilThePhoneIsTurned() {
        assertTrue(isFullScreen(LANDSCAPE, landscape = false, followsRotation = true))
        assertFalse(isFullScreen(PORTRAIT, landscape = true, followsRotation = true))
    }

    @Test fun tabletsAndSplitScreenUseOnlyTheButton() {
        assertFalse(isFullScreen(NONE, landscape = true, followsRotation = false))
        assertTrue(isFullScreen(LANDSCAPE, landscape = true, followsRotation = false))
    }

    @Test fun turningThePhoneToMatchEndsTheHold() {
        assertEquals(listOf(true, true, false, false, false), listOf(90, 270, 0, 180, 45).map { heldLike(LANDSCAPE, it) })
        assertEquals(listOf(true, true, false, false, false), listOf(0, 350, 90, 270, 45).map { heldLike(PORTRAIT, it) })
        assertFalse(heldLike(LANDSCAPE, -1)) // lying flat
        assertFalse(heldLike(PORTRAIT, -1))
    }
}
