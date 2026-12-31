package com.thunderfighter.assist.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class Options(
    val attack: Boolean = true,
    val collect: Boolean = true,
    /** Fastest the fighter is dragged, in frame pixels per second. */
    val maxSpeed: Float = 420f,
    /** First guess of the delay from a drag to seeing it on screen, in seconds; refined while playing. */
    val latency: Float = 0.09f,
)

/** Where to move next, relative to where the fighter is expected to be right now. */
data class Decision(
    val dx: Float, val dy: Float,
    val playerX: Float, val playerY: Float,
    val playerSeen: Boolean,
    val bullets: Int, val enemies: Int, val items: Int,
)

/** Picks a nearby position that avoids predicted collisions, then favours items and targets. */
class Planner(private val options: Options) {
    private var lastX = Float.NaN
    private var lastY = Float.NaN

    fun plan(
        px: Float, py: Float, w: Int, h: Int,
        threats: List<Track>, enemies: List<Track>, items: List<Track>,
    ): FloatArray {
        val minX = w * 0.06f
        val maxX = w * 0.94f
        // Stay low: shots reach the top anyway, and distance is time to dodge.
        val minY = h * 0.44f
        val maxY = h * 0.90f
        val homeY = h * 0.78f
        var goalX = w / 2f
        var goalY = homeY
        var pull = 0.10f

        // Let items come down, shooting meanwhile, rather than climbing up to the enemies for them.
        val item = if (options.collect)
            items.filter { it.y + it.vy * 0.5f > h * 0.48f }.minByOrNull { hypot(it.x - px, it.y - py) } else null
        val enemy = if (options.attack)
            enemies.filter { it.y < py }.minByOrNull { abs(it.x - px) - 0.15f * it.y } else null
        if (item != null) {
            val eta = min(1f, hypot(item.x - px, item.y - py) / options.maxSpeed)
            goalX = item.x + item.vx * eta
            goalY = max(item.y + item.vy * eta, h * 0.55f)
            pull = 0.35f
        } else if (enemy != null) {
            goalX = enemy.x + enemy.vx * 0.3f
            pull = 0.35f
        }
        // Right below an enemy there is no time to react, and it may ram us: aim from afar.
        val above = enemies.filter { it.y < h * 0.65f }
        for (e in above) if (abs(e.x - goalX) < e.halfW + side(e)) goalY = max(goalY, e.y + e.halfH + room(e))
        goalX = goalX.coerceIn(minX, maxX)
        goalY = goalY.coerceIn(minY, maxY)

        // Only threats whose path comes near the positions considered below can matter.
        val near = threats.filter { b ->
            val reachX = RADII.last() + REACH + b.halfW
            val reachY = RADII.last() + REACH + b.halfH
            val dx = b.x - px
            val dy = b.y - py
            val ex = dx + b.vx * HORIZON
            val ey = dy + b.vy * HORIZON
            min(dx, ex) < reachX && max(dx, ex) > -reachX && min(dy, ey) < reachY && max(dy, ey) > -reachY
        }
        var bestCost = Float.MAX_VALUE
        var bestX = px
        var bestY = py
        fun consider(cx: Float, cy: Float) {
            val x = cx.coerceIn(minX, maxX)
            val y = cy.coerceIn(minY, maxY)
            var cost = pull * hypot(x - goalX, y - goalY)
            for (e in above) if (abs(e.x - x) < e.halfW + side(e)) cost += 0.5f * max(0f, e.y + e.halfH + room(e) - y)
            if (!lastX.isNaN()) cost += 0.03f * min(60f, hypot(x - lastX, y - lastY))
            if (cost < bestCost) cost += danger(px, py, x, y, near)
            if (cost < bestCost) {
                bestCost = cost
                bestX = x
                bestY = y
            }
        }
        consider(px, py)
        consider(goalX, goalY)
        for (radius in RADII) for (i in 0 until 16) {
            val a = 2 * PI * i / 16
            consider(px + radius * cos(a).toFloat(), py + radius * sin(a).toFloat())
        }
        lastX = bestX
        lastY = bestY
        return floatArrayOf(bestX, bestY)
    }

    /** Free space to leave below an enemy, and beside it. */
    private fun room(e: Track) = if (e.halfW >= BIG) 150f else 80f
    private fun side(e: Track) = if (e.halfW >= BIG) 40f else 15f

    private fun danger(px: Float, py: Float, tx: Float, ty: Float, threats: List<Track>): Float {
        val distance = hypot(tx - px, ty - py)
        var total = 0f
        var t = 0f
        while (t <= HORIZON) {
            val f = if (distance < 0.01f) 1f else min(1f, options.maxSpeed * t / distance)
            val x = px + (tx - px) * f
            val y = py + (ty - py) * f
            val soon = 1.2f - t
            for (b in threats) {
                val dx = max(0f, abs(b.x + b.vx * t - x) - b.halfW)
                val dy = max(0f, abs(b.y + b.vy * t - y) - b.halfH)
                if (dx > REACH || dy > REACH) continue
                val gap = hypot(dx, dy) - BODY
                if (gap <= 0f) total += 400f * soon
                else if (gap < MARGIN) {
                    val k = 1f - gap / MARGIN
                    total += 25f * k * k * soon
                }
            }
            t += STEP
        }
        return total
    }

    private companion object {
        val RADII = floatArrayOf(7f, 16f, 32f, 60f, 100f)
        const val HORIZON = 0.9f
        const val STEP = 0.04f
        const val BODY = 6f
        const val MARGIN = 9f
        const val REACH = BODY + MARGIN
        const val BIG = 18f
    }
}

/** Frame in, drag out. Knows nothing about Android, so it can be tested against a simulation. */
class Brain(private val eyes: Eyes, private val options: Options) {
    private val tracker = Tracker()
    private val planner = Planner(options)
    private val delay = DelayEstimator(options.latency)
    val delaySeconds get() = delay.seconds

    /** Everything being followed, for diagnosis. */
    val tracks: List<Track> get() = tracker.tracks
    private var start = Double.NaN
    private var lastTime = 0f
    private var playerX = Float.NaN
    private var playerY = Float.NaN
    private var travelAtFix = floatArrayOf(0f, 0f)

    /** [travelX]/[travelY] is the total drag distance commanded so far, in frame pixels. */
    fun onFrame(
        pixels: IntArray, w: Int, h: Int, seconds: Double,
        travelX: Float, travelY: Float, ignore: Box? = null,
    ): Decision {
        if (start.isNaN()) start = seconds
        val now = (seconds - start).toFloat()
        val dt = (now - lastTime).coerceIn(0f, 0.2f)
        lastTime = now
        delay.record(now, travelX, travelY)
        val shown = delay.travelAt(now - delay.seconds)
        val shownX = shown[0]
        val shownY = shown[1]

        if (playerX.isNaN()) {
            playerX = w / 2f
            playerY = h * 0.78f
        } else {
            playerX = (playerX + shownX - travelAtFix[0]).coerceIn(0f, w.toFloat())
            playerY = (playerY + shownY - travelAtFix[1]).coerceIn(0f, h.toFloat())
        }
        travelAtFix = floatArrayOf(shownX, shownY)

        val sight = eyes.look(pixels, w, h, ignore, playerX, playerY)
        val seen = sight.x != null && sight.y != null
        if (sight.x != null && sight.y != null) {
            playerX = sight.x
            playerY = sight.y
            delay.observe(now, playerX, playerY)
        } else delay.lost()
        tracker.update(sight.blobs, dt)
        for (t in tracker.tracks) if (t.age == 0) {
            t.ours = hypot(t.x - playerX, t.y - playerY) < (if (t.kind == Kind.ENEMY) 40f else 24f)
        } else if (t.kind == Kind.ENEMY && t.age >= 3 && t.vy < -120f) t.ours = true // Our own missile.

        val lead = delay.seconds
        // Buttons and counters share colours with bullets and items, but never move.
        val ahead = tracker.tracks.filter { !it.ours && (it.kind == Kind.ENEMY || it.still < HUD_SECONDS) }.map { t ->
            Track(t.kind, t.x + t.vx * lead, t.y + t.vy * lead, t.halfW, t.halfH).also {
                it.vx = t.vx
                it.vy = t.vy
                it.age = t.age
            }
        }
        val enemies = ahead.filter { it.kind == Kind.ENEMY }
        // Crystals fly to the fighter by themselves; what is already on top of it needs no chasing either.
        val items = ahead.filter {
            val dx = playerX - it.x
            val dy = playerY - it.y
            val gap = hypot(dx, dy)
            it.kind == Kind.ITEM && it.age >= 2 && gap > 22f && (it.vx * dx + it.vy * dy) / gap < 90f
        }
        // Fast, straight-up projectiles are our own shots.
        val bullets = ahead.filter {
            it.kind == Kind.BULLET && !(it.age >= 1 && it.vy < -250f && abs(it.vx) < 80f)
        }
        val nowX = playerX + travelX - shownX
        val nowY = playerY + travelY - shownY
        val target = planner.plan(nowX, nowY, w, h, bullets + enemies, enemies, items)
        return Decision(
            target[0] - nowX, target[1] - nowY, nowX, nowY, seen,
            bullets.size, enemies.size, items.size,
        )
    }

    private companion object {
        const val HUD_SECONDS = 2f
    }
}

/** Learns how far the picture lags behind our drags by matching the fighter's motion to past drags. */
class DelayEstimator(initial: Float) {
    var seconds = initial
        private set
    private val history = ArrayDeque<FloatArray>()
    private val errors = FloatArray(LAGS)
    private var motion = 0f
    private var last: FloatArray? = null

    fun record(now: Float, x: Float, y: Float) {
        history.addLast(floatArrayOf(now, x, y))
        while (history.size > 2 && history[1][0] < now - 0.6f) history.removeFirst()
    }

    fun travelAt(time: Float): FloatArray {
        for (i in history.size - 1 downTo 1) {
            val a = history[i - 1]
            val b = history[i]
            if (time >= a[0]) {
                val f = if (b[0] > a[0]) ((time - a[0]) / (b[0] - a[0])).coerceIn(0f, 1f) else 1f
                return floatArrayOf(a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f)
            }
        }
        return floatArrayOf(history.first()[1], history.first()[2])
    }

    fun observe(now: Float, x: Float, y: Float) {
        val before = last
        last = floatArrayOf(now, x, y)
        if (before == null) return
        motion = motion * 0.98f + abs(x - before[1]) + abs(y - before[2])
        var best = 0
        for (i in 0 until LAGS) {
            val lag = i * 0.01f
            val a = travelAt(before[0] - lag)
            val b = travelAt(now - lag)
            errors[i] = errors[i] * 0.98f + abs(x - before[1] - b[0] + a[0]) + abs(y - before[2] - b[1] + a[1])
            if (errors[i] < errors[best]) best = i
        }
        if (motion > 60f && errors[best] < motion * 0.6f) seconds += (best * 0.01f - seconds) * 0.1f
    }

    fun lost() {
        last = null
    }

    private companion object {
        const val LAGS = 31
    }
}
