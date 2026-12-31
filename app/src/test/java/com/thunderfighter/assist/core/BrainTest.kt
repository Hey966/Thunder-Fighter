package com.thunderfighter.assist.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.min

class BrainTest {
    private val w = 240
    private val h = 520

    private fun render(sim: ArenaSim): IntArray {
        val px = IntArray(w * h) { ArenaSim.BACKGROUND }
        sim.draw { x, y, hw, hh, c ->
            for (iy in (y - hh).toInt().coerceAtLeast(0) until (y + hh).toInt().coerceAtMost(h))
                for (ix in (x - hw).toInt().coerceAtLeast(0) until (x + hw).toInt().coerceAtMost(w))
                    px[iy * w + ix] = c
        }
        return px
    }

    /** Plays 60 s through rendered frames, with frames reaching the brain [delay] ticks late. */
    private fun play(seed: Int, bot: Boolean, options: Options = Options(), delay: Int = 5): ArenaSim {
        val sim = ArenaSim(w.toFloat(), h.toFloat(), seed)
        val brain = Brain(ColourEyes(ArenaSim.palette), options)
        val dt = 1f / 60
        val pending = ArrayDeque<IntArray>()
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
        val seeds = 1..6
        val runs = (seeds.map { it to false } + seeds.map { it to true })
            .parallelStream().map { (seed, bot) -> bot to play(seed, bot) }.toList()
        val idle = runs.filter { !it.first }.map { it.second }
        val bot = runs.filter { it.first }.map { it.second }
        val report = { l: List<ArenaSim> ->
            "hits=${l.sumOf { it.hits }} rams=${l.sumOf { it.rams }} kills=${l.sumOf { it.kills }} items=${l.sumOf { it.collected }}/${l.sumOf { it.itemsSpawned }}"
        }
        println("idle ${report(idle)}")
        println("bot  ${report(bot)}")
        assertTrue("dodging", bot.sumOf { it.hits } * 4 < idle.sumOf { it.hits })
        assertTrue("aiming", bot.sumOf { it.kills } * 2 > idle.sumOf { it.kills } * 3)
        assertTrue("collecting", bot.sumOf { it.collected } * 10 > bot.sumOf { it.itemsSpawned } * 6)
    }
}
