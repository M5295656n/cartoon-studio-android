package com.cartoonstudio

import org.junit.Assert.assertEquals
import org.junit.Test

class CharacterPartSizingTest {
    @Test
    fun fitPreservesSourceAspectRatioOnWideCanvas() {
        val size = CharacterPartSizing.fit(400, 200, 16f / 9f)
        val displayedPixelRatio = size.width / size.height * (16f / 9f)
        assertEquals(2f, displayedPixelRatio, 0.0001f)
    }

    @Test
    fun fitKeepsVeryTallImageInsideCanvasWithoutDistortion() {
        val size = CharacterPartSizing.fit(100, 1000, 16f / 9f)
        val displayedPixelRatio = size.width / size.height * (16f / 9f)
        assertEquals(0.1f, displayedPixelRatio, 0.0001f)
        assertEquals(0.9f, size.height, 0.0001f)
    }

    @Test
    fun resizingCalculatesMatchingHeight() {
        val height = CharacterPartSizing.heightForWidth(0.4f, 300, 200, 16f / 9f)
        assertEquals(0.474074f, height, 0.0001f)
    }
}
