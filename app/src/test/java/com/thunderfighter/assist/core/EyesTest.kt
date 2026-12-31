package com.thunderfighter.assist.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Uses drawn shapes in the game's colours, since pictures of the game itself stay out of the repository. */
class EyesTest {
    private val w = 240
    private val h = 536
    private val frame = IntArray(w * h) { if (it % w in 150..175) 0x1450A0 else 0x2D4A32 }

    private fun box(x: Int, y: Int, halfW: Int, halfH: Int, rgb: Int) {
        for (cy in y - halfH..y + halfH) for (cx in x - halfW..x + halfW) if (cx in 0 until w && cy in 0 until h) frame[cy * w + cx] = rgb
    }

    private fun fighter(x: Int, y: Int, lag: Int = 0) {
        box(x, y, 6, 11, 0xC0E8FF)
        for (side in intArrayOf(-37, 37)) {
            box(x + side + lag, y - 3, 4, 5, 0x203060)
            box(x + side + lag, y + 10, 2, 5, 0xA040E0)
        }
    }

    private fun look(px: Float = 120f, py: Float = 418f) = GameEyes(emptyList(), 45).look(frame, w, h, null, px, py)

    private fun assertFound(x: Float, y: Float) {
        val sight = look()
        assertEquals(x, sight.x!!, 6f)
        assertEquals(y, sight.y!!, 6f)
    }

    @Test
    fun findsFighterAnywhere() {
        fighter(80, 300)
        assertFound(80f, 300f)
    }

    @Test
    fun findsFighterWithTrailingWingmen() {
        fighter(110, 380, lag = -18)
        assertFound(110f, 380f)
    }

    @Test
    fun findsFighterAtTheEdge() {
        fighter(16, 400)
        assertFound(16f, 400f)
    }

    @Test
    fun bombButtonIsNotTheFighter() {
        box(28, 468, 13, 13, 0xD0F0FF)
        val sight = look(28f, 468f)
        assertNull(sight.x)
        assertEquals(0, sight.blobs.size)
    }

    @Test
    fun tellsShotsEnemiesAndItemsApart() {
        box(60, 200, 3, 14, 0xE04020)
        box(120, 120, 14, 12, 0xD8D8D8)
        box(200, 250, 6, 6, 0x90E0F0)
        val kinds = look().blobs.associate { it.kind to it.x }
        assertEquals(setOf(Kind.BULLET, Kind.ENEMY, Kind.ITEM), kinds.keys)
        assertEquals(60f, kinds[Kind.BULLET]!!, 2f)
        assertEquals(120f, kinds[Kind.ENEMY]!!, 2f)
        assertEquals(200f, kinds[Kind.ITEM]!!, 2f)
    }
}