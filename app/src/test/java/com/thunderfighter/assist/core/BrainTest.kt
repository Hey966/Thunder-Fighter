package com.thunderfighter.assist.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class BrainTest {
    private val w = 240
    private val h = 520
    private val path = java.util.concurrent.ConcurrentHashMap<Int, Float>()
    private val turns = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    private fun render(sim: ArenaSim): IntArray {
        val px = IntArray(w * h) { ArenaSim.BACKGROUND }
        sim.draw { x, y, hw, hh, c ->
            for (iy in (y - hh).toInt().coerceAtLeast(0) until (y + hh).toInt().coerceAtMost(h))
                for (ix in (x - hw).toInt().coerceAtLeast(0) until (x + hw).toInt().coerceAtMost(w))
                    px[iy * w + ix] = c
        }
        return px
    }

    /** Sees as badly as the game eyes do: shaky, with gaps, and with shots falling into pieces. */
    private class PoorEyes(private val eyes: Eyes, seed: Int) : Eyes {
        private val random = kotlin.random.Random(seed)
        private fun off(by: Float) = (random.nextFloat() * 2 - 1) * by
        override fun look(pixels: IntArray, w: Int, h: Int, ignore: Box?, px: Float, py: Float): Sight {
            val s = eyes.look(pixels, w, h, ignore, px, py)
            val blobs = s.blobs.filter { random.nextFloat() > 0.08f }.map { it.copy(x = it.x + off(2f), y = it.y + off(2f)) }
            return if (random.nextFloat() < 0.08f) Sight(blobs, null, null) else Sight(blobs, s.x?.plus(off(3f)), s.y?.plus(off(3f)))
        }
    }

    /** Plays 60 s through rendered frames, with frames reaching the brain [delay] ticks late. */
    private fun play(seed: Int, bot: Boolean, options: Options = Options(), delay: Int = 5, poor: Boolean = false): ArenaSim {
        val sim = ArenaSim(w.toFloat(), h.toFloat(), seed)
        val brain = Brain(ColourEyes(ArenaSim.palette).let { if (poor) PoorEyes(it, seed) else it }, options)
        val dt = 1f / 60
        val pending = ArrayDeque<IntArray>()
        var side = 0f
        var travelX = 0f
        var travelY = 0f
        var goalX = 0f
        var goalY = 0f
        for (tick in 0 until 3600) {
            sim.step(dt)
            if (!bot) continue
            if (tick % 2 == 0) {
                pending.addLast(render(sim))
                if (pending.size > delay / 2) {
                    val d = brain.onFrame(pending.removeFirst(), w, h, tick / 60.0, travelX, travelY)
                    goalX = travelX + d.dx
                    goalY = travelY + d.dy
                }
            }
            val dx = goalX - travelX
            val dy = goalY - travelY
            val len = hypot(dx, dy)
            if (len > 0.01f) {
                val k = min(1f, options.maxSpeed * dt / len)
                travelX += dx * k
                travelY += dy * k
                sim.drag(dx * k, dy * k)
                path.merge(seed, hypot(dx * k, dy * k), Float::plus)
                if (kotlin.math.abs(dx * k) > 0.5f) {
                    if (side * dx < 0) turns.merge(seed, 1, Int::plus)
                    side = dx
                }
            }
        }
        return sim
    }

    @Test
    fun detectsEachKind() {
        val sim = ArenaSim(240f, 520f)
        sim.enemies += ArenaSim.Body(60f, 80f, 0f, 0f)
        sim.items += ArenaSim.Body(150f, 200f, 0f, 0f)
        sim.bullets += ArenaSim.Body(100f, 300f, 0f, 0f)
        val blobs = Vision(ArenaSim.palette).detect(render(sim), w, h)
        assertEquals(setOf(Kind.PLAYER, Kind.ENEMY, Kind.ITEM, Kind.BULLET), blobs.map { it.kind }.toSet())
        assertEquals(4, blobs.size)
        assertEquals(150f, blobs.first { it.kind == Kind.ITEM }.x, 1f)
    }

    @Test
    fun ignoredAreaIsNotDetected() {
        val sim = ArenaSim(240f, 520f)
        val blobs = Vision(ArenaSim.palette).detect(render(sim), w, h, Box(100, 380, 140, 430))
        assertTrue(blobs.isEmpty())
    }

    @Test
    fun trackerMeasuresVelocity() {
        val tracker = Tracker()
        for (i in 0..10) tracker.update(listOf(Blob(Kind.BULLET, 50f + i * 2, 50f + i * 4, 3f, 3f, 30)), 1f / 30)
        assertEquals(1, tracker.tracks.size)
        assertEquals(60f, tracker.tracks[0].vx, 5f)
        assertEquals(120f, tracker.tracks[0].vy, 5f)
    }

    /** All of a beam looks alike, so its pieces seemed to stand still while it came down. */
    @Test
    fun piecesOfABeamMoveWithItsTip() {
        val tracker = Tracker()
        val vision = Vision(ArenaSim.palette)
        fun show(top: Int, low: Int) =
            tracker.update(vision.detect(frame(intArrayOf(100, top, 108, low, ArenaSim.BULLET)), w, h).filter { it.kind == Kind.BULLET }, 1f / 30)
        for (i in 0..14) show(40, 100 + i * 10)
        assertTrue(tracker.tracks.size > 8)
        for (t in tracker.tracks.filter { it.misses == 0 }) assertTrue("vy=${t.vy}", t.vy in 200f..400f)
    }

    @Test
    fun noticesWhenTheFighterIgnoresTheFinger() {
        fun count(follows: Boolean): Int {
            val eyes = SetEyes(120f, 400f)
            val brain = Brain(eyes, Options())
            return (0..60).count { i ->
                val travel = max(0, i - 20) * 2f
                if (follows) eyes.x = 120f + travel
                brain.onFrame(IntArray(w * h), w, h, i / 30.0, travel, 0f).stuck
            }
        }
        assertEquals(0, count(true))
        assertTrue(count(false) in 1..4)
    }

    /** Small enemies cross the screen in rows, and ramming one costs most of a life. */
    @Test
    fun getsOutOfTheWayOfSmallEnemies() {
        for (from in 0..3) {
            val planner = Planner(Options())
            var x = 120f
            var y = 400f
            for (i in 0..90) {
                val drones = (0..2).map { k ->
                    Track(Kind.ENEMY, -20f - k * 45 + i * 5, 385f + from * 10, 11f, 9f).also {
                        it.vx = 150f
                        it.age = 20
                    }
                }
                val to = planner.plan(x, y, w, h, drones, drones, emptyList())
                val far = hypot(to[0] - x, to[1] - y)
                val part = if (far < 10f) 1f else 10f / far
                x += (to[0] - x) * part
                y += (to[1] - y) * part
                assertTrue("row $from at $i", drones.none { abs(it.x - x) < it.halfW + 8 && abs(it.y - y) < it.halfH + 8 })
            }
        }
    }

    private fun frame(vararg rects: IntArray): IntArray {
        val px = IntArray(w * h) { ArenaSim.BACKGROUND }
        for ((l, t, r, b, c) in rects) for (y in t until b) for (x in l until r) px[y * w + x] = c
        return px
    }

    @Test
    fun ownBeamDoesNotMoveTheFighter() {
        val px = frame(
            intArrayOf(110, 390, 130, 410, ArenaSim.PLAYER),
            intArrayOf(116, 100, 124, 390, ArenaSim.PLAYER),
        )
        val d = Brain(ColourEyes(ArenaSim.palette), Options()).onFrame(px, w, h, 0.0, 0f, 0f)
        assertEquals(120f, d.playerX, 2f)
        assertTrue("y=${d.playerY}", d.playerY in 380f..410f)
    }

    @Test
    fun fixedButtonsStopCountingAsBullets() {
        val px = frame(
            intArrayOf(110, 390, 130, 410, ArenaSim.PLAYER),
            intArrayOf(200, 400, 215, 415, ArenaSim.BULLET),
        )
        val brain = Brain(ColourEyes(ArenaSim.palette), Options())
        assertEquals(1, brain.onFrame(px, w, h, 0.0, 0f, 0f).bullets)
        var last = 1
        for (i in 1..90) last = brain.onFrame(px, w, h, i / 30.0, 0f, 0f).bullets
        assertEquals(0, last)
    }

    @Test
    fun learnsTheRealDelay() {
        val e = DelayEstimator(0.09f)
        val pos = { t: Float -> 120f + 60f * kotlin.math.sin(t * 5f) }
        for (i in 0..300) {
            val t = i / 30f
            e.record(t, pos(t), 0f)
            e.observe(t, pos(t - 0.15f), 0f)
        }
        assertEquals(0.15f, e.seconds, 0.02f)
    }

    @Test
    fun beatsStandingStill() {
        // Kills vary by a tenth between sets of six arenas.
        val seeds = 1..36
        val runs = (seeds.map { it to false } + seeds.map { it to true })
            .parallelStream().map { (seed, bot) -> bot to play(seed, bot) }.toList()
        val idle = runs.filter { !it.first }.map { it.second }
        val bot = runs.filter { it.first }.map { it.second }
        val report = { l: List<ArenaSim> ->
            "hits=${l.sumOf { it.hits }} rams=${l.sumOf { it.rams }} kills=${l.sumOf { it.kills }} items=${l.sumOf { it.collected }}/${l.sumOf { it.itemsSpawned }}"
        }
        println("idle ${report(idle)}")
        println("bot  ${report(bot)} speed=${path.values.sum().toInt() / 2160} turns=${turns.values.sum() / 2160f}")
        assertTrue("dodging", bot.sumOf { it.hits } * 4 < idle.sumOf { it.hits })
        // Holding still and keeping clear of shots matter more than the last few kills.
        assertTrue("aiming", bot.sumOf { it.kills } * 4 > idle.sumOf { it.kills } * 5)
        assertTrue("shaking", turns.values.sum() / 2160f < 2f)
        assertTrue("collecting", bot.sumOf { it.collected } * 10 > bot.sumOf { it.itemsSpawned } * 6)
    }

    @Test
    fun staysCalmWithPoorSight() {
        val bot = (1..6).toList().parallelStream().map { play(it, true, poor = true) }.toList()
        println(
            "poor hits=${bot.sumOf { it.hits }} rams=${bot.sumOf { it.rams }} kills=${bot.sumOf { it.kills }} " +
                "items=${bot.sumOf { it.collected }} speed=${path.values.sum().toInt() / 360} turns=${turns.values.sum() / 360f}",
        )
        assertTrue("dodging", bot.sumOf { it.hits } < 60)
        assertTrue("shaking", turns.values.sum() / 360f < 5f)
    }

    @Test
    fun holdsStillWithoutAReason() {
        val brain = Brain(ColourEyes(ArenaSim.palette), Options())
        for (i in 0..60) {
            // Already below the enemy, and the shot passes well clear.
            val px = frame(
                intArrayOf(110, 390, 130, 410, ArenaSim.PLAYER),
                intArrayOf(100, 60, 130, 80, ArenaSim.ENEMY),
                intArrayOf(200, 100 + i * 5, 206, 106 + i * 5, ArenaSim.BULLET),
            )
            val d = brain.onFrame(px, w, h, i / 30.0, 0f, 0f)
            assertEquals(0f, hypot(d.dx, d.dy), 0.01f)
        }
    }

    @Test
    fun shotsFallingApartNextToTheFighterStillCount() {
        val brain = Brain(ColourEyes(ArenaSim.palette), Options())
        var d: Decision? = null
        for (i in 0..14) {
            val y = 320 + i * 4
            // One long streak splits in two just before it arrives.
            val shot = if (i < 13) arrayOf(intArrayOf(124, y - 20, 130, y, ArenaSim.BULLET))
            else arrayOf(intArrayOf(124, y - 20, 130, y - 12, ArenaSim.BULLET), intArrayOf(124, y - 8, 130, y, ArenaSim.BULLET))
            d = brain.onFrame(frame(intArrayOf(110, 390, 130, 410, ArenaSim.PLAYER), *shot), w, h, i / 30.0, 0f, 0f)
        }
        assertEquals(2, d!!.bullets)
        assertTrue("dx=${d.dx}", d.dx < -5f)
    }

    /** Shows the fighter wherever it is told to. */
    private class SetEyes(var x: Float, var y: Float) : Eyes {
        override fun look(pixels: IntArray, w: Int, h: Int, ignore: Box?, px: Float, py: Float) = Sight(emptyList(), x, y)
    }

    @Test
    fun aGlimpseElsewhereDoesNotMoveTheFighter() {
        val eyes = SetEyes(120f, 400f)
        val brain = Brain(eyes, Options())
        val px = IntArray(w * h)
        for (i in 0..20) brain.onFrame(px, w, h, i / 50.0, 0f, 0f)
        eyes.x = 28f
        eyes.y = 470f
        for (i in 21..25) {
            val d = brain.onFrame(px, w, h, i / 50.0, 0f, 0f)
            assertEquals(120f, d.playerX, 1f)
            assertEquals(false, d.playerSeen)
        }
    }

    @Test
    fun believesALastingChangeOfPlace() {
        val eyes = SetEyes(120f, 400f)
        val brain = Brain(eyes, Options())
        val px = IntArray(w * h)
        for (i in 0..20) brain.onFrame(px, w, h, i / 50.0, 0f, 0f)
        eyes.x = 190f
        var d: Decision? = null
        for (i in 21..45) d = brain.onFrame(px, w, h, i / 50.0, 0f, 0f)
        assertEquals(190f, d!!.playerX, 2f)
    }

    @Test
    fun staysOutFromUnderTheSkillButtons() {
        val planner = Planner(Options())
        val to = planner.plan(30f, 440f, w, h, emptyList(), emptyList(), emptyList())
        assertTrue("x=${to[0]}", to[0] >= w * 0.24f)
    }

    @Test
    fun rememberShotsBehindOurOwnBeam() {
        val tracker = Tracker()
        for (i in 0..8) tracker.update(listOf(Blob(Kind.BULLET, 100f, 100f + i * 4, 4f, 4f, 40)), 1f / 30)
        for (i in 9..12) tracker.update(emptyList(), 1f / 30)
        assertEquals(1, tracker.tracks.size)
        assertEquals(148f, tracker.tracks[0].y, 4f)
        for (i in 13..20) tracker.update(emptyList(), 1f / 30)
        assertEquals(0, tracker.tracks.size)
    }

    @Test
    fun waitsWhilePeopleTalk() {
        var talk = false
        val portrait = Blob(Kind.ENEMY, 30f, 170f, 20f, 20f, 1000)
        val brain = Brain(object : Eyes {
            override fun look(pixels: IntArray, w: Int, h: Int, ignore: Box?, px: Float, py: Float) =
                Sight(listOf(portrait), 180f, 400f, talk)
        }, Options())
        fun run(from: Int, to: Int): Decision {
            var d: Decision? = null
            for (i in from until to) d = brain.onFrame(IntArray(0), w, h, i / 30.0, 0f, 0f)
            return d!!
        }
        assertTrue(hypot(run(0, 30).dx, 0f) > 5f)
        talk = true
        // A single frame proves nothing.
        assertEquals(false, run(30, 31).talk)
        val d = run(31, 40)
        assertEquals(true, d.talk)
        assertEquals(0f, hypot(d.dx, d.dy), 0f)
        talk = false
        assertEquals(false, run(40, 50).talk)
    }
}