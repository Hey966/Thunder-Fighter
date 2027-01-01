package com.thunderfighter.assist.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** The dark teal fighter, drawn with the colours and sizes measured in recordings. */
class DartTest {
    private val w = 240
    private val h = 544

    private fun rgb(r: Int, g: Int, b: Int) = (255 shl 24) or (r shl 16) or (g shl 8) or b

    private fun scene() = IntArray(w * h) { if (it / w % 9 < 5) rgb(50, 46, 66) else rgb(36, 32, 50) }

    private fun IntArray.box(x0: Int, y0: Int, x1: Int, y1: Int, c: Int) {
        for (y in maxOf(0, y0)..minOf(h * 97 / 100, y1)) for (x in maxOf(0, x0)..minOf(w - 1, x1)) this[y * w + x] = c
    }

    /** ([x], [y]) is the middle of the cockpit. */
    private fun IntArray.fighter(x: Int, y: Int) {
        box(x - 24, y + 2, x + 24, y + 6, rgb(110, 150, 170))
        box(x - 9, y - 6, x + 9, y + 12, rgb(20, 45, 55))
        box(x - 7, y - 4, x - 6, y + 10, rgb(60, 140, 150))
        box(x + 6, y - 4, x + 7, y + 10, rgb(60, 140, 150))
        box(x - 1, y - 21, x + 1, y - 7, rgb(50, 130, 175))
        box(x - 1, y - 6, x + 1, y + 3, rgb(240, 200, 90))
        box(x - 2, y + 14, x + 2, y + 32, rgb(220, 150, 30))
    }

    private fun eyes() = GameEyes(emptyList(), 40)

    @Test
    fun findsTheFighterEvenAtTheEdges() {
        for ((x, y) in listOf(120 to 400, 20 to 430, 225 to 330, 130 to 505)) {
            val p = scene().apply { fighter(x, y) }
            val at = Dart().find(p, w, h, 120f, 300f, null)
            assertNotNull("$x,$y", at)
            assertTrue("$x,$y but $at", abs(at!!.first - x) <= 2 && abs(at.second - y - 4) <= 4)
        }
    }

    @Test
    fun nothingWithoutTheFighter() {
        val p = scene()
        // A golden pickup under one of our blue shots.
        p.box(119, 380, 121, 394, rgb(60, 130, 240))
        p.box(112, 395, 128, 410, rgb(250, 200, 30))
        assertEquals(null, Dart().find(p, w, h, 120f, 400f, null))
    }

    @Test
    fun followsItAsItMoves() {
        val eyes = eyes()
        var px = 120f
        var py = 430f
        for (i in 0 until 60) {
            val x = 60 + i * 2
            val seen = eyes.look(scene().apply { fighter(x, 420) }, w, h, null, px, py)
            if (i < 15) continue
            assertNotNull("frame $i", seen.x)
            px = seen.x!!
            py = seen.y!!
            assertTrue("frame $i at $px,$py", hypot(px - x, py - 424) < 5f)
        }
    }

    @Test
    fun pipesOfTheFortressAreNoEnemies() {
        val p = scene()
        p.box(60, 180, 90, 210, rgb(200, 192, 212))
        p.box(140, 180, 170, 210, rgb(200, 200, 200))
        // Not one even area, which would be a cloud.
        for (y in 180..210) for (x in 60..170) if (x % 4 == 0 || y % 4 == 0) if (p[y * w + x] != rgb(50, 46, 66) && p[y * w + x] != rgb(36, 32, 50)) p[y * w + x] = if (x < 100) rgb(185, 176, 198) else rgb(165, 165, 165)
        val enemies = eyes().look(p, w, h, null, 120f, 430f).blobs.filter { it.kind == Kind.ENEMY }
        assertTrue("$enemies", enemies.isNotEmpty() && enemies.all { it.x > 130f })
    }

    @Test
    fun ourWideBeamIsNeitherBombsNorCrystals() {
        val p = scene()
        // Glowing segments, one above the other.
        for (y in 100..380) for (x in 96..144) {
            val d = hypot((x - 120).toFloat(), ((y % 40) - 20).toFloat())
            p[y * w + x] = if (d < 8) rgb(150, 250, 255) else if (abs(x - 120) < 20) rgb(40, 190, 235) else rgb(30, 60, 200)
        }
        val seen = eyes().look(p, w, h, null, 120f, 430f).blobs.filter { it.x in 90f..150f && it.y in 130f..350f }
        assertTrue("$seen", seen.isEmpty())
    }
}