package com.thunderfighter.assist.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Red things that are not shots at us must not make the fighter dodge. Drawn here, as seen on the screen itself. */
class OwnShotsTest {
    private val w = 240
    private val h = 540
    private val pixels = IntArray(w * h) { 0x2A2632 }

    private fun box(x: Int, y: Int, halfW: Int, halfH: Int, rgb: Int) {
        for (cy in y - halfH..y + halfH) for (cx in x - halfW..x + halfW) pixels[cy * w + cx] = rgb
    }

    private fun missile(x: Int, y: Int) {
        box(x, y, 2, 9, 0xD8D4D6)
        box(x, y - 4, 2, 0, 0xC00030)
        box(x, y + 3, 2, 0, 0xC00030)
        box(x, y + 16, 2, 6, 0x66E020)
    }

    private fun star(x: Int, y: Int) {
        box(x, y, 3, 3, 0xF06018)
        box(x, y, 1, 1, 0xFFE0A0)
    }

    private fun bullets() = GameEyes(emptyList(), 45).look(pixels.map { it or (255 shl 24) }.toIntArray(), w, h, null, 120f, 430f)
        .blobs.filter { it.kind == Kind.BULLET }

    @Test
    fun ownMissilesAreNoThreat() {
        for (x in listOf(60, 90, 150)) missile(x, 300)
        assertEquals(emptyList<Blob>(), bullets())
    }

    @Test
    fun shotsBetweenOwnMissilesAreSeen() {
        missile(90, 300)
        missile(114, 300)
        star(102, 296)
        val found = bullets()
        assertEquals(1, found.size)
        assertEquals(102f, found[0].x, 2f)
    }

    @Test
    fun captionsAreNoThreat() {
        box(120, 250, 9, 5, 0xE86010)
        box(120, 250, 8, 4, 0xFFC020)
        assertEquals(emptyList<Blob>(), bullets())
    }

    @Test
    fun onlyBrightSpotsOnFlashingHullAreShots() {
        box(120, 200, 40, 30, 0xDC6E5A)
        box(95, 230, 2, 2, 0x8C2820)
        box(150, 231, 2, 2, 0x8C2820)
        assertEquals(emptyList<Blob>(), bullets())
        star(120, 236)
        assertTrue(bullets().any { it.x in 117f..123f })
    }
}