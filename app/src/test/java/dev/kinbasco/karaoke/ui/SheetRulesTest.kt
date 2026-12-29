package dev.kinbasco.karaoke.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetRulesTest {
    @Test fun theVideoShrinksOnlyAsMuchAsTheSheetNeeds() {
        assertEquals(200, stageHeight(ideal = 200, space = 500, minLower = 200, minStage = 80)) // enough for both
        assertEquals(90, stageHeight(ideal = 200, space = 290, minLower = 200, minStage = 80))
    }

    @Test fun theVideoNeverDisappears() {
        assertEquals(80, stageHeight(ideal = 200, space = 150, minLower = 200, minStage = 80))
        assertEquals(60, stageHeight(ideal = 200, space = 60, minLower = 200, minStage = 80))
        assertEquals(0, stageHeight(ideal = 200, space = 0, minLower = 200, minStage = 80))
    }

    @Test fun aLongOrFastDragDownClosesTheSheet() {
        assertTrue(dragCloses(offset = 120f, height = 400f, velocity = 0f, flingVelocity = 800f))
        assertTrue(dragCloses(offset = 20f, height = 400f, velocity = 900f, flingVelocity = 800f))
        assertFalse(dragCloses(offset = 60f, height = 400f, velocity = 0f, flingVelocity = 800f))
        assertFalse(dragCloses(offset = 200f, height = 400f, velocity = -900f, flingVelocity = 800f)) // thrown back up
        assertFalse(dragCloses(offset = 0f, height = 400f, velocity = 900f, flingVelocity = 800f)) // scrolling a list, not dragging
    }

    @Test fun aSheetCoversAtMostHalfTheVideo() {
        assertEquals(100, sheetOverlap(stageHeight = 200, landscape = false, keyboard = false))
        assertEquals(0, sheetOverlap(stageHeight = 90, landscape = false, keyboard = true)) // it has shrunk already
        assertEquals(0, sheetOverlap(stageHeight = 200, landscape = true, keyboard = false)) // they're side by side
    }
}
