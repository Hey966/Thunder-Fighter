package com.thunderfighter.assist.core

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Flies against the kinds of fire that bosses were seen to use, seen late, shakily and with gaps. */
class BossTest {
    private class Shot(var x: Float, var y: Float, val vx: Float, val vy: Float, val halfW: Float, val halfH: Float)
    private class View(val blobs: List<Blob>, val x: Float, val y: Float)

    private enum class Fire { STARS, SPIRAL, RINGS, RAIN, STREAMS, MISSILES }

    private val w = 240
    private val h = 544

    private class Result(val hits: Int, val turns: Int, val lined: Int)

    /** A picture every [every] ticks, each of which takes [think] ticks to look at. */
    private fun fly(fire: Fire, seed: Int, bot: Boolean, every: Int = 2, think: Int = 0): Result {
        val random = Random(seed * 31 + fire.ordinal)
        var px = w / 2f
        var py = h * 0.78f
        var bossX = w / 2f
        val shots = ArrayList<Shot>()
        var tx = 0f
        var ty = 0f
        var goalX = 0f
        var goalY = 0f
        var due = -1
        var dueX = 0f
        var dueY = 0f
        val past = ArrayDeque<View>()
        var view = View(emptyList(), px, py)
        val brain = Brain(object : Eyes {
            fun off(by: Float) = (random.nextFloat() * 2 - 1) * by
            /** Our own shots cover some for a while, and everything flickers. */
            fun visible(b: Blob) = random.nextFloat() > 0.08f && (b.kind != Kind.BULLET || abs(b.x - view.x) > 14f || b.y > view.y || ((b.y + view.y) / 30).toInt() % 3 != 0)
            override fun look(pixels: IntArray, w: Int, h: Int, ignore: Box?, px: Float, py: Float): Sight {
                val blobs = view.blobs.filter { visible(it) }.map { it.copy(x = it.x + off(1.5f), y = it.y + off(1.5f)) }
                return if (random.nextFloat() < 0.3f) Sight(blobs, null, null) else Sight(blobs, view.x + off(3f), view.y + off(3f))
            }
        }, Options())
        val none = IntArray(0)
        var hits = 0
        var turns = 0
        var lined = 0
        var side = 0f
        var safeUntil = 0f
        val next = FloatArray(3) { 1f + it * 0.4f }
        var arm = 0f
        val dt = 1f / 60
        val ticks = 40 * 60
        fun shoot(x: Float, y: Float, angle: Float, speed: Float, hw: Float = 4f, hh: Float = 4f) {
            shots += Shot(x, y, cos(angle) * speed, sin(angle) * speed, hw, hh)
        }
        val down = PI.toFloat() / 2
        for (tick in 0 until ticks) {
            val t = tick * dt
            bossX = w / 2f + 55f * sin(t * 0.7f)
            val bossY = 120f
            val aim = atan2(py - bossY, px - bossX)
            when (fire) {
                Fire.STARS -> {
                    if (t > next[0]) {
                        next[0] = t + 1.1f
                        for (row in 0..1) for (i in -2..2) shoot(bossX, bossY + 30 - row * 32, aim + i * 0.2f, 150f)
                    }
                    if (t > next[1]) {
                        next[1] = t + 0.14f
                        if (tick / 90 % 3 != 0) for (s in intArrayOf(-1, 1))
                            shoot(bossX + s * 32, bossY + 40, down - s * (random.nextFloat() * 0.55f - 0.15f), 190f, 3f, 8f)
                    }
                }
                Fire.SPIRAL -> if (t > next[0]) {
                    next[0] = t + 0.1f
                    arm += 0.13f
                    for (i in 0 until 5) shoot(bossX, bossY, arm + i * 2 * PI.toFloat() / 5, 150f, 4f, 5f)
                }
                Fire.RINGS -> {
                    if (t > next[0]) {
                        next[0] = t + 0.7f
                        arm = random.nextFloat()
                        for (i in 0 until 30) shoot(bossX, bossY, arm + i * 2 * PI.toFloat() / 30, 140f)
                    }
                    if (t > next[1]) {
                        next[1] = t + 1.3f
                        for (i in -1..1) shoot(bossX, bossY, aim + i * 0.12f, 210f, 3f, 6f)
                    }
                }
                Fire.RAIN -> if (t > next[0]) {
                    next[0] = t + 0.08f
                    shoot(random.nextFloat() * w, 60f, down, 170f + random.nextFloat() * 60f, 3f, 9f)
                }
                // Two walls that sway with the boss, and more of them to the sides.
                Fire.STREAMS -> if (t > next[0]) {
                    next[0] = t + 0.1f
                    val sway = 0.14f * sin(t * 1.3f + seed)
                    if (t % 6 < 4.5f) for (s in intArrayOf(-1, 1)) {
                        shoot(bossX + s * 32, bossY + 40, down + sway, 210f, 4f, 10f)
                        shoot(bossX + s * 32, bossY + 40, down + sway - s * 0.9f, 210f, 7f, 7f)
                    }
                }
                // Twin shots straight down on both sides, and a large missile aimed at us.
                Fire.MISSILES -> {
                    if (t > next[0]) {
                        next[0] = t + 0.3f
                        for (s in intArrayOf(-1, 1)) for (i in 0..1) shoot(bossX + s * 30 + i * 12, bossY + 40, down - s * 0.1f, 190f, 3f, 9f)
                    }
                    if (t > next[1]) {
                        next[1] = t + 0.9f
                        shoot(bossX, bossY + 40, atan2(py - bossY - 40, px - bossX), 290f, 6f, 14f)
                    }
                }
            }
            for (s in shots) {
                s.x += s.vx * dt
                s.y += s.vy * dt
            }
            shots.removeAll { it.x < -20 || it.x > w + 20 || it.y < -20 || it.y > h + 20 }
            if (t > safeUntil && shots.any { hypot(maxOf(0f, abs(it.x - px) - it.halfW), maxOf(0f, abs(it.y - py) - it.halfH)) < 6f }) {
                hits++
                safeUntil = t + 1f
            }
            if (abs(bossX - px) < 50f) lined++
            if (!bot) continue
            if (tick % 2 == 0) {
                past.addLast(View(shots.map { Blob(Kind.BULLET, it.x, it.y, it.halfW, it.halfH, 40) } + Blob(Kind.ENEMY, bossX, bossY, 50f, 40f, 5000), px, py))
                if (past.size > 3) {
                    val seen = past.removeFirst()
                    if (tick % every == 0) {
                        view = seen
                        val d = brain.onFrame(none, w, h, t.toDouble(), tx, ty, think = think * dt)
                        due = tick + think
                        dueX = tx + d.dx
                        dueY = ty + d.dy
                    }
                }
            }
            if (tick == due) {
                goalX = dueX
                goalY = dueY
            }
            val dx = goalX - tx
            val dy = goalY - ty
            val far = hypot(dx, dy)
            if (far > 0.01f) {
                val k = min(1f, 420f * dt / far)
                tx += dx * k
                ty += dy * k
                px = (px + dx * k).coerceIn(5f, w - 5f)
                py = (py + dy * k).coerceIn(5f, h - 10f)
                if (abs(dx * k) > 0.5f) {
                    if (side * dx < 0) turns++
                    side = dx
                }
            }
        }
        return Result(hits, turns, lined * 100 / ticks)
    }

    @Test
    fun survivesBosses() {
        val seeds = 1..10
        val all = Fire.entries.flatMap { f -> seeds.flatMap { s -> listOf(Triple(f, s, true), Triple(f, s, false)) } }
            .parallelStream().map { it to fly(it.first, it.second, it.third) }.toList()
        var bot = 0
        var idle = 0
        for (f in Fire.entries) {
            val b = all.filter { it.first.first == f && it.first.third }.map { it.second }
            val i = all.filter { it.first.first == f && !it.first.third }.map { it.second }
            println("boss $f hits=${b.sumOf { it.hits }} idle=${i.sumOf { it.hits }} turns=%.2f lined=${b.sumOf { it.lined } / b.size}%%".format(b.sumOf { it.turns } / 400f))
            bot += b.sumOf { it.hits }
            idle += i.sumOf { it.hits }
        }
        println("boss total hits=$bot idle=$idle")
        assertTrue("dodging $bot of $idle", bot * 8 < idle)
    }

    /** A hot phone, or one that saves power, can take several times as long to look at a picture. */
    @Test
    fun survivesBossesOnASlowPhone() {
        for ((every, think) in listOf(4 to 2, 6 to 5, 10 to 9)) {
            val all = Fire.entries.flatMap { f -> (1..10).map { f to it } }.parallelStream()
                .map { it.first to fly(it.first, it.second, true, every, think) }.toList()
            println("slow $every $think hits=${all.sumOf { it.second.hits }} " + Fire.entries.joinToString(" ") { f -> "$f=${all.filter { it.first == f }.sumOf { it.second.hits }}" } +
                " turns=%.2f".format(all.sumOf { it.second.turns } / 2400f))
            // Still about 1480 when standing still; below ten pictures per second nothing helps.
            if (every < 10) assertTrue("dodging at $every", all.sumOf { it.second.hits } < (if (every == 4) 90 else 300))
        }
    }
}