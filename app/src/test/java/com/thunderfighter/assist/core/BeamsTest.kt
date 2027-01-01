package com.thunderfighter.assist.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Lines drawn in the colours that were measured in videos of boss fights. */
class BeamsTest {
    private val w = 240
    private val h = 540
    private val frame = IntArray(w * h) { if (it % w in 150..175) 0x1450A0 else 0x1E1A24 }

    private fun line(x0: Int, y0: Int, x1: Int, y1: Int, vararg colours: Int) {
        for (y in y0 until min(y1, h)) {
            val x = x0 + (x1 - x0) * (y - y0) / (y1 - y0)
            for ((i, c) in colours.withIndex()) (x + i - colours.size / 2).let { if (it in 0 until w) frame[y * w + it] = c }
        }
    }

    private fun lines() = BeamFinder().find(frame, w, h)

    @Test
    fun seesWarningLines() {
        assertEquals(0, lines().size)
        line(60, 50, 60, h, 0x390C16, 0x870818, 0x880414, 0x3A0914)
        assertEquals(listOf(Line.WARNING), lines().map { it.line })
        assertEquals(60f, lines()[0].x0, 2f)
    }

    @Test
    fun redShotsAreNoWarning() {
        for (y in 120 until 500 step 30) line(60, y, 60, y + 14, 0xE03020, 0xFF5028, 0xE03020)
        assertEquals(0, lines().size)
    }

    @Test
    fun seesGreenLasersAndTheirCharging() {
        line(105, 230, 105, h, 0x6AEB1F, 0xACFE78, 0xF0FFE9, 0xCBFFB9, 0x74F120)
        assertEquals(listOf(Line.GREEN), lines().map { it.line })
        line(105, 230, 105, h, 0x1E1A24, 0x1E1A24, 0x1E1A24, 0x1E1A24, 0x1E1A24)
        for (y in -7..7) for (x in -7..7) {
            val d = hypot(x.toFloat(), y.toFloat())
            if (d < 7.5f) frame[(200 + y) * w + 90 + x] = if (d < 2f) 0xAEFED4 else if (d < 5f) 0x74E270 else 0x225505
        }
        assertEquals(listOf(Line.ORB), lines().map { it.line })
    }

    @Test
    fun seesCyanLasersAndTheirGlow() {
        for (y in -7..7) for (x in -7..7) {
            val d = hypot(x.toFloat(), y.toFloat())
            if (d < 7.5f) frame[(190 + y) * w + 90 + x] = if (d < 3f) 0xFFFFFF else 0x60D0FF
        }
        assertEquals(listOf(Line.GLOW), lines().map { it.line })
        line(90, 190, 90, h, 0x50B8F0, 0x80E0FF, 0x80E0FF, 0x80E0FF, 0x50B8F0)
        assertTrue(lines().any { it.line == Line.CYAN && abs(it.x0 - 90f) < 4f })
        // Our own goes up from us, and never reaches the bottom.
        for (y in 430 until h) for (x in 80..100) frame[y * w + x] = 0x1E1A24
        assertTrue(lines().none { it.line == Line.CYAN })
    }

    private fun charge(cx: Int, cy: Int, size: Float) {
        for (y in -20..20) for (x in -20..20) {
            val d = hypot(x.toFloat(), y.toFloat())
            if (d < size) frame[(cy + y) * w + cx + x] = if (d < 3f) 0xFFFFFF else if (d < 7f) 0x70D8F0 else 0x4A98A0
        }
    }

    /** The glow swells to a dim ball and shrinks again, one after the other on both sides. */
    @Test
    fun seesGlowsSwell() {
        charge(70, 160, 18f)
        charge(190, 160, 7.5f)
        val glows = lines().filter { it.line == Line.GLOW }.sortedBy { it.x0 }
        assertEquals(listOf(true, false), glows.map { it.swollen })
        assertEquals(70f, glows[0].x0, 3f)
        assertEquals(190f, glows[1].x0, 3f)
    }

    /** Charges two lasers, one right above the fighter; returns how far it is from the nearer one while they fire. */
    private fun charged(startX: Float, sides: List<Float>, swells: Boolean = true): Pair<Float, Int> {
        var x = startX
        var y = h * 0.8f
        var tx = 0f
        var ty = 0f
        var gap = Float.MAX_VALUE
        var lines = 0
        var beams = emptyList<Beam>()
        val brain = Brain(object : Eyes {
            override fun look(pixels: IntArray, w: Int, h: Int, ignore: Box?, px: Float, py: Float) =
                Sight(listOf(Blob(Kind.ENEMY, 148f, 120f, 45f, 40f, 5000)), x, y, beams = beams)
        }, Options())
        for (tick in 0 until 60) {
            val t = tick / 30f
            beams = if (t !in 0.5f..1.35f) emptyList() else sides.mapIndexed { i, side ->
                Beam(Line.GLOW, side, 160f, side, h.toFloat(), swells && (tick / 3 + i) % 3 == 0)
            }
            val d = brain.onFrame(IntArray(0), w, h, t.toDouble(), tx, ty)
            lines = max(lines, d.lines)
            val far = hypot(d.dx, d.dy)
            val k = if (far > 0.01f) min(1f, 14f / far) else 0f
            x += d.dx * k
            y += d.dy * k
            tx += d.dx * k
            ty += d.dy * k
            if (t in 1.35f..1.8f) gap = min(gap, sides.minOf { abs(it - x) })
        }
        return gap to lines
    }

    @Test
    fun leavesTheLineBeforeTheLaserFires() {
        for (x in listOf(85f, 96f, 110f, 190f, 199f, 210f)) {
            val (gap, _) = charged(x, listOf(96f, 199f))
            assertTrue("from $x only $gap away", gap >= 16f)
        }
    }

    /** Sparks of our own shots look alike, but are single or do not swell. */
    @Test
    fun sparksAreNoLasers() {
        assertEquals(0, charged(96f, listOf(96f)).second)
        assertEquals(0, charged(96f, listOf(96f, 199f), false).second)
    }

    @Test
    fun seesBlueLasersButNotOurShots() {
        for (i in 0..3) line(100 + i * 12, 300 - i * 70, 104 + i * 12, 250 - i * 70 + 110, 0x4480F0, 0xA0DAFF, 0xB7EFFF, 0x4A94EA)
        assertEquals(0, lines().size)
        line(225, 150, 185, 330, 0x4480F0, 0xA0DAFF, 0xB7EFFF, 0x4A94EA)
        val found = lines()
        assertEquals(listOf(Line.BLUE), found.map { it.line })
        assertEquals(185f, found[0].x1, 3f)
    }

    /** Our own shots cover the rest. What goes straight down is as short as they are, and is left alone. */
    @Test
    fun seesPartsOfBlueLasers() {
        line(162, 170, 138, 260, 0x4480F0, 0xA0DAFF, 0xB7EFFF, 0x4A94EA)
        line(60, 170, 60, 260, 0x4480F0, 0xA0DAFF, 0xB7EFFF, 0x4A94EA)
        val found = lines()
        assertEquals(listOf(Line.BLUE), found.map { it.line })
        assertEquals(138f, found[0].x1, 3f)
    }

    /** It comes down along itself, is partly hidden, and ends where the fighter is. */
    @Test
    fun avoidsALaserItSawOnlyForAMoment() {
        for (start in listOf(85f, 98f, 110f)) {
            var x = start
            var y = 390f
            var tx = 0f
            var ty = 0f
            var beams = emptyList<Beam>()
            val brain = Brain(object : Eyes {
                override fun look(pixels: IntArray, w: Int, h: Int, ignore: Box?, px: Float, py: Float) =
                    Sight(listOf(Blob(Kind.ENEMY, 110f, 120f, 45f, 40f, 5000)), x, y, beams = beams)
            }, Options())
            fun at(y: Float) = 162f - (y - 164f) * 0.27f
            for (tick in 0 until 50) {
                val t = tick / 30f
                val tip = 250f + (t - 0.3f) * 230f
                beams = if (t !in 0.3f..0.55f) emptyList() else listOf(Beam(Line.BLUE, at(tip - 90f), tip - 90f, at(tip), tip))
                val d = brain.onFrame(IntArray(0), w, h, t.toDouble(), tx, ty)
                val k = min(1f, 14f / max(0.01f, hypot(d.dx, d.dy)))
                x += d.dx * k
                y += d.dy * k
                tx += d.dx * k
                ty += d.dy * k
                if (y in tip - 118f..tip) assertTrue("from $start ${abs(at(y) - x)} away", abs(at(y) - x) > 12f)
            }
        }
    }

    /** Otherwise the fighter would avoid the line before it matters, or try to fetch the laser. */
    @Test
    fun linesAreNeitherShotsNorPickups() {
        val empty = frame.copyOf()
        fun watch(draw: (Int) -> Unit): List<Int> {
            val brain = Brain(GameEyes(emptyList(), 45), Options())
            val seen = (0 until 30).map {
                empty.copyInto(frame)
                draw(it)
                brain.onFrame(frame, w, h, it / 30.0, 0f, 0f)
            }
            return listOf(seen.maxOf { it.bullets }, seen.maxOf { it.items }, seen.maxOf { it.lines })
        }
        assertEquals(listOf(0, 0, 0), watch { })
        // Blinks: dark, bright, hardly there.
        assertEquals(listOf(0, 0, 1), watch {
            when (it / 4 % 3) {
                0 -> line(60, 50, 60, h, 0x390C16, 0x870818, 0x880414, 0x3A0914)
                1 -> line(60, 50, 60, h, 0x6E050F, 0xE6785A, 0xB83C1C, 0x6E050F)
                else -> for (y in 50 until h step 40) line(60, y, 60, y + 14, 0x390C16, 0x870818, 0x880414, 0x3A0914)
            }
        })
        assertEquals(listOf(0, 0, 1), watch { line(105, 230, 105, h, 0x6AEB1F, 0xACFE78, 0xF0FFE9, 0xCBFFB9, 0x74F120) })
        assertEquals(listOf(0, 0, 1), watch { line(90, 90 + it * 7, 50, 270 + it * 7, 0x4480F0, 0xA0DAFF, 0xB7EFFF, 0x4A94EA) })
    }
    @Test
    fun onlyLinesComingDownAreHostile() {
        fun fly(speed: Float): Int {
            val hazards = Hazards()
            for (i in 0..5) {
                val y = 250 + speed * i
                hazards.update(i / 60f, listOf(Beam(Line.BLUE, 100f, y - 130, 100f, y)), 440f, h, emptyList())
            }
            return hazards.size
        }
        assertEquals(1, fly(7f))
        assertEquals(0, fly(-7f))
    }

    @Test
    fun aWarningCountsUntilTheMissileHasPassed() {
        val hazards = Hazards()
        val beam = listOf(Beam(Line.WARNING, 100f, 0f, 100f, h.toFloat()))
        hazards.update(0f, beam, 440f, h, emptyList())
        assertTrue(hazards.update(0.05f, beam, 440f, h, emptyList()).single().heat < 1f)
        assertEquals(1f, hazards.update(1.5f - 0.6f, beam, 440f, h, emptyList()).single().let { hazards.update(1.8f, emptyList(), 440f, h, emptyList()).single().heat })
        assertEquals(0, hazards.update(2.0f, emptyList(), 440f, h, emptyList()).size)
    }

    /** A boss announces missiles and fires lasers where the fighter is; 40 s. Returns hits and share of time in line. */
    private fun fight(seed: Int, sees: Boolean): Pair<Int, Int> {
        val random = Random(seed)
        var px = w / 2f
        var py = h * 0.78f
        var tx = 0f
        var ty = 0f
        var goalX = 0f
        var goalY = 0f
        var lineX = Float.NaN
        var lineAt = 1f
        var laserX = 0f
        var lean = 0f
        var laserAt = 2.5f
        var hits = 0
        var lined = 0
        var safe = 0f
        var beams = emptyList<Beam>()
        var boss = w / 2f
        val brain = Brain(object : Eyes {
            override fun look(pixels: IntArray, w: Int, h: Int, ignore: Box?, px: Float, py: Float) =
                Sight(listOf(Blob(Kind.ENEMY, boss, 110f, 50f, 40f, 5000)), px, py, beams = if (sees) beams else emptyList())
        }, Options())
        for (tick in 0 until 2400) {
            val t = tick / 60f
            boss = w / 2f + 40f * sin(t * 0.5f)
            if (t > lineAt + 3.2f) {
                lineAt = t
                lineX = Float.NaN
            }
            if (t >= lineAt && lineX.isNaN()) lineX = px
            val age = t - lineAt
            val missile = 60f + (age - 2.1f) * 760f
            if (t > laserAt + 1.3f) {
                laserAt = t
                lean = random.nextFloat() * 0.3f - 0.15f
                laserX = px + random.nextInt(-30, 30)
            }
            val tip = 150f + (t - laserAt) * 420f
            val shown = ArrayList<Beam>()
            if (age in 0f..1.9f && age % 0.8f < 0.4f) shown += Beam(Line.WARNING, lineX, 0f, lineX, h.toFloat())
            val top = max(130f, tip - 170f)
            fun laser(y: Float) = laserX + (y - py) * lean
            if (t >= laserAt && min(tip, 520f) - top > 108f && random.nextFloat() > 0.3f) shown += Beam(Line.BLUE, laser(top), top, laser(min(tip, 520f)), min(tip, 520f))
            beams = shown
            val struck = !lineX.isNaN() && abs(missile - py) < 25f && abs(lineX - px) < 11f ||
                t >= laserAt && py in top..tip && abs(laser(py) - px) < 7f
            if (struck && t > safe) {
                hits++
                safe = t + 0.8f
            }
            if (abs(boss - px) < 50f) lined++
            if (tick % 2 == 0) {
                val d = brain.onFrame(IntArray(0), w, h, t.toDouble(), tx, ty)
                goalX = tx + d.dx
                goalY = ty + d.dy
            }
            val far = hypot(goalX - tx, goalY - ty)
            if (far > 0.01f) {
                val k = min(1f, 7f / far)
                px += (goalX - tx) * k
                py += (goalY - ty) * k
                tx += (goalX - tx) * k
                ty += (goalY - ty) * k
            }
        }
        return hits to lined * 100 / 2400
    }

    @Test
    fun keepsOutOfAnnouncedLines() {
        val seen = (1..8).map { fight(it, true) }
        val blind = (1..8).map { fight(it, false) }
        println("lines hits=${seen.sumOf { it.first }} blind=${blind.sumOf { it.first }} lined=${seen.sumOf { it.second } / 8}%")
        assertTrue(seen.sumOf { it.first } * 8 < blind.sumOf { it.first })
    }
}