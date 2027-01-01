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

    private fun hull(x: Int, y: Int, halfW: Int, halfH: Int) {
        box(x, y, halfW, halfH, 0x303030)
        for (cx in x - halfW..x + halfW step 4) box(cx, y, 1, halfH, 0xD8D8D8)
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
    fun cloudsAreNotEnemies() {
        for (cy in 300..380) for (cx in 0..150) {
            val edge = minOf(cy - 300, 380 - cy, 150 - cx, 30)
            frame[cy * w + cx] = (170 + edge * 2) * 0x010101
        }
        assertEquals(emptyList<Blob>(), look().blobs)
    }

    @Test
    fun rocketsReachBelowTheirFlame() {
        box(100, 250, 4, 6, 0xF08020)
        box(100, 268, 4, 11, 0x181818)
        val rocket = look().blobs.single()
        assertEquals(Kind.BULLET, rocket.kind)
        assertEquals(276f, rocket.y + rocket.halfH, 5f)
    }

    @Test
    fun aimsAtAnEnemyFromAfar() {
        val enemy = Track(Kind.ENEMY, 150f, 280f, 10f, 10f).also { it.age = 9 }
        val planner = Planner(Options())
        // It waits a moment before following an enemy.
        val to = (0..9).map { planner.plan(120f, 330f, w, h, listOf(enemy), listOf(enemy), emptyList()) }.last()
        assertEquals(true, to[1] > 360f)
        assertEquals(true, to[0] > 130f)
    }

    @Test
    fun keepsAwayFromTheBoss() {
        val boss = Track(Kind.ENEMY, 120f, 140f, 60f, 50f)
        val to = Planner(Options()).plan(120f, 250f, w, h, listOf(boss), listOf(boss), emptyList())
        assertEquals(true, to[1] > 300f)
    }

    @Test
    fun tellsShotsEnemiesAndItemsApart() {
        box(60, 200, 3, 14, 0xE04020)
        hull(120, 120, 14, 12)
        box(200, 250, 6, 6, 0x90E0F0)
        val kinds = look().blobs.associate { it.kind to it.x }
        assertEquals(setOf(Kind.BULLET, Kind.ENEMY, Kind.ITEM), kinds.keys)
        assertEquals(60f, kinds[Kind.BULLET]!!, 2f)
        assertEquals(120f, kinds[Kind.ENEMY]!!, 2f)
        assertEquals(200f, kinds[Kind.ITEM]!!, 2f)
    }

    @Test
    fun leaningBeamsLeaveTheSpaceBesideThemFree() {
        for (y in 200..400) box(80 + (y - 200) / 5, y, 3, 0, 0xF04020)
        val blobs = look().blobs
        assertEquals(setOf(Kind.BULLET), blobs.map { it.kind }.toSet())
        assertEquals(true, blobs.all { it.halfW < 7f })
        assertEquals(true, blobs.none { kotlin.math.abs(it.x - 110f) < it.halfW + 5f && kotlin.math.abs(it.y - 220f) < it.halfH })
    }

    @Test
    fun aBossInPiecesIsOneEnemy() {
        box(85, 130, 15, 20, 0xC06050)
        box(122, 134, 18, 26, 0xC06050)
        val boss = look().blobs.single { it.kind == Kind.ENEMY }
        assertEquals(105f, boss.x, 3f)
    }

    @Test
    fun skillButtonsAreNotEnemies() {
        hull(27, 432, 12, 12)
        assertEquals(emptyList<Blob>(), look().blobs.filter { it.kind == Kind.ENEMY })
    }

    /** The see-through panel of a dialogue: lighter next to its edges, with a face at one end and some text. */
    @Test
    fun litWindowsAreNoShots() {
        for (y in 200..320 step 6) for (x in 30..110 step 5) box(x, y, 0, 1, 0xE07028)
        assertEquals(0, look().blobs.count { it.kind == Kind.BULLET })
        box(200, 260, 3, 3, 0xE04018)
        box(200, 260, 1, 1, 0xFFF0B0)
        assertEquals(1, look().blobs.count { it.kind == Kind.BULLET })
    }

    @Test
    fun aRedHullIsNoSwarmOfShots() {
        box(120, 110, 45, 30, 0x901010)
        for (y in 84..136 step 13) for (x in 80..160 step 16) box(x, y, 5, 4, 0xC82020)
        assertEquals(0, look().blobs.count { it.kind == Kind.BULLET })
        box(60, 220, 3, 3, 0xE04018)
        box(60, 220, 1, 1, 0xFFF0B0)
        assertEquals(1, look().blobs.count { it.kind == Kind.BULLET })
    }

    /** Such a boss is one enemy to aim at, while fire as red as it is none. */
    @Test
    fun aRedBossIsOneEnemy() {
        for (i in 0..4) box(80 + i * 20, 110 + i % 2 * 10, 9, 30, 0xB01818)
        val ship = look().blobs.single { it.kind == Kind.ENEMY }
        assertEquals(120f, ship.x, 8f)
        assertEquals(50f, ship.halfW, 9f)
        for (x in 76..164 step 6) for (y in 80..150 step 6) box(x, y, 1, 1, 0xFFC060)
        assertEquals(0, look().blobs.count { it.kind == Kind.ENEMY && it.halfW > 40f && it.halfH > 25f && it.area > 4000 })
    }

    private fun dialogue(top: Int, halfW: Int = 117) {
        for (y in top..top + 52) {
            val c = if (y < top + 6) 0x144A83 else if (y < top + 44) 0x0D264C else 0x083A70
            box(120, y, halfW, 0, c)
        }
        box(30, top + 26, 24, 24, 0x38A0B0)
        box(120, top + 16, 40, 3, 0xF0F0F0)
    }

    @Test
    fun noticesDialogues() {
        fighter(120, 418)
        assertEquals(false, look().talk)
        dialogue(152)
        assertEquals(true, look().talk)
        dialogue(280)
        assertEquals(true, look().talk)
    }

    /** The offer to buy a new life looks alike, but is narrower, and nothing may be tapped then. */
    @Test
    fun offersAreNoDialogue() {
        fighter(120, 418)
        dialogue(232, 98)
        assertEquals(false, look().talk)
    }

    @Test
    fun waterIsNoDialogue() {
        fighter(120, 418)
        box(120, 200, 117, 25, 0x1450A0)
        box(120, 300, 117, 80, 0x144A83)
        assertEquals(false, look().talk)
    }
}