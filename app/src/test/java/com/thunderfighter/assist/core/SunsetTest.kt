package com.thunderfighter.assist.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** A boss fight above clouds in the evening, in the colours of a recording in which it was lost. */
class SunsetTest {
    private val w = 240
    private val h = 544
    private val random = Random(5)

    /** Ragged beige and brown clouds. */
    private val frame = IntArray(w * h).also { p ->
        for (i in p.indices) p[i] = 0x5A4C50
        for (k in 0 until 160) {
            val cx = random.nextInt(w)
            val cy = random.nextInt(60, h)
            val size = random.nextInt(8, 30)
            for (y in cy - size / 2..cy + size / 2) for (x in cx - size..cx + size) {
                if (x in 0 until w && y in 0 until h && hypot((x - cx) / 2f, (y - cy).toFloat()) < size / 2f) {
                    val light = random.nextInt(-12, 12)
                    p[y * w + x] = ((214 + light) shl 16) or ((181 + light) shl 8) or (154 + light)
                }
            }
        }
    }

    private fun look() = GameEyes(emptyList(), 45).look(frame, w, h, null, 120f, 430f).blobs

    private fun ball(cx: Int, cy: Int) {
        for (y in -23..23) for (x in -23..23) {
            val d = hypot(x.toFloat(), y.toFloat())
            val c = when {
                d < 3f -> 0xB3FFFF
                d < 8f -> 0x44F0FC
                d < 12f -> 0x1EB0DF
                d < 18f -> 0x3E9ACD
                d < 23.5f -> 0x54BEDC
                else -> continue
            }
            frame[(cy + y) * w + cx + x] = c
        }
    }

    @Test
    fun cloudsAreNoEnemies() = assertEquals(emptyList<Blob>(), look())

    @Test
    fun enemiesAreStillSeenInFrontOfClouds() {
        for (y in 90..120) for (x in 100..140) frame[y * w + x] = if (x / 2 % 2 == 0) 0xB0B1B4 else 0xD8D9DC
        val found = look().single()
        assertEquals(Kind.ENEMY, found.kind)
        assertEquals(120f, found.x, 3f)
        assertEquals(105f, found.y, 3f)
    }

    @Test
    fun blueBombsAreThreatsNotPickups() {
        ball(102, 322)
        // Half outside the picture.
        ball(23, 250)
        val found = look().sortedBy { it.x }
        assertEquals(listOf(Kind.BULLET, Kind.BULLET), found.map { it.kind })
        assertEquals(102f, found[1].x, 2f)
        assertEquals(322f, found[1].y, 3f)
        assertTrue(found[1].halfW > 18f)
    }

    @Test
    fun staysAwayFromABlueBomb() {
        val planner = Planner(Options())
        var x = 120f
        var y = 430f
        var closest = 999f
        for (i in 0..180) {
            val bomb = Track(Kind.BULLET, 120f, 210f + i * 2f, 21f, 21f).also { it.vy = 120f; it.age = 9 }
            val to = planner.plan(x, y, w, h, listOf(bomb), emptyList(), emptyList())
            val far = hypot(to[0] - x, to[1] - y)
            if (far > 0.5f) {
                x += (to[0] - x) * minOf(1f, 7f / far)
                y += (to[1] - y) * minOf(1f, 7f / far)
            }
            closest = minOf(closest, hypot(x - bomb.x, y - bomb.y))
        }
        assertTrue("$closest", closest > 31f)
    }

    @Test
    fun aFanOfShotsLeavesRoomInBetween() {
        for (k in -2..2) for (d in 0..110) {
            val x = 120 + (d * sin(k * 0.4)).toInt()
            val y = 210 + (d * cos(k * 0.4)).toInt()
            for (e in -2..2) frame[y * w + x + e] = 0xF04818
        }
        val shots = look().filter { it.kind == Kind.BULLET }
        assertTrue("${shots.size}", shots.size > 15)
        assertTrue("$shots", shots.all { it.y < 240f || it.halfW < 12f })
        assertTrue("$shots", shots.none { kotlin.math.abs(it.x - 135f) < it.halfW && kotlin.math.abs(it.y - 300f) < it.halfH })
    }
}