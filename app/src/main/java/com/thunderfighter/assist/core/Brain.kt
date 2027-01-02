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

/** Where to move next, relative to where the finger was when the picture was handed over. */
data class Decision(
    val dx: Float, val dy: Float,
    val playerX: Float, val playerY: Float,
    val playerSeen: Boolean,
    val bullets: Int, val enemies: Int, val items: Int,
    /** People are talking: the fight waits until the screen is tapped. */
    val talk: Boolean = false,
    /** Warning lines and lasers being avoided. */
    val lines: Int = 0,
    /** The fighter does not follow the finger, which has to be lifted and put down again. */
    val stuck: Boolean = false,
)

/**
 * Holds still unless there is a reason to move: an item to fetch, an enemy to line up with, or something
 * about to hit. Avoiding collisions always comes first.
 */
class Planner(private val options: Options) {
    private var lastX = Float.NaN
    private var lastY = Float.NaN
    private var dodging = false
    private var calm = 0
    private var aimX = Float.NaN
    private var idle = 0
    private var itemX = Float.NaN
    private var itemY = Float.NaN

    fun plan(
        px: Float, py: Float, w: Int, h: Int,
        threats: List<Track>, enemies: List<Track>, items: List<Track>,
    ): FloatArray {
        val minX = w * 0.06f
        val maxX = w * 0.94f
        // Stay low: shots reach the top anyway, and distance is time to dodge.
        val minY = h * 0.48f
        val maxY = h * 0.90f
        var goalX = px
        var goalY = py.coerceIn(h * 0.66f, h * 0.84f)
        var pull = 0.2f

        // Let items come down, shooting meanwhile, rather than climbing up to the enemies for them.
        val hitting = options.attack && enemies.any { it.y < py && it.age >= KNOWN && abs(it.x - px) < it.halfW + BEAM }
        val low = h * (if (hitting) 0.56f else 0.48f)
        val item = if (options.collect)
            items.filter {
                // Small ones must be falling, and not trail us: glints of our own exhaust look like crystals.
                it.age >= STEADY && it.y + it.vy * 0.5f > low && (it.halfW >= 10f ||
                    it.vy > 10f && (it.y < py + 8f || hypot(it.x - px, it.y - py) > 45f))
            }.minByOrNull {
                // Power-ups first, and no wavering between two.
                hypot(it.x - px, it.y - py) - (if (it.halfW >= 10f) 60f else 0f) -
                    (if (hypot(it.x - itemX, it.y - itemY) < 15f) 40f else 0f)
            } else null
        itemX = item?.x ?: Float.NaN
        itemY = item?.y ?: Float.NaN
        if (item != null) {
            val eta = min(1f, hypot(item.x - px, item.y - py) / options.maxSpeed)
            goalX = item.x + item.vx * eta
            goalY = item.y + item.vy * eta
            pull = 0.35f
            aimX = Float.NaN
        } else if (options.attack) goalX = aim(px, py, enemies)
        // Right below an enemy there is no time to react, and it may ram us: aim from afar.
        val above = enemies.filter { it.y < h * 0.65f }
        for (e in above) if (abs(e.x - goalX) < e.halfW + side(e)) goalY = max(goalY, e.y + e.halfH + room(e))
        goalY = goalY.coerceIn(minY, maxY)
        // The skill buttons hide the fighter and the shots around it.
        goalX = goalX.coerceIn(if (goalY > h * CORNER_Y) w * CORNER_X else minX, maxX)
        if (hypot(goalX - px, goalY - py) < 7f) {
            goalX = px
            goalY = py
        }

        val boss = enemies.any { it.halfW >= HUGE }

        // Only threats whose path comes near the positions considered below can matter.
        val far = max(RADII.last(), hypot(goalX - px, goalY - py)) + REACH + ROOMY + MISSILE
        val near = steady(threats.filter { sure(it, px, py) }).filter { b ->
            val reachX = far + b.halfW
            val reachY = far + b.halfH
            val dx = b.x - px
            val dy = b.y - py
            val ex = dx + b.vx * HORIZON
            val ey = dy + b.vy * HORIZON
            min(dx, ex) < reachX && max(dx, ex) > -reachX && min(dy, ey) < reachY && max(dy, ey) > -reachY
        }
        // Moving by choice needs plenty of room; without it, wait here as long as here is safe.
        // After a dodge, move only once that has been safe for a moment; otherwise we would shake.
        val stay = goalX == px && goalY == py
        calm = if (danger(px, py, goalX, goalY, near, if (stay) 0f else ROOMY) < SLIGHT) calm + 1 else 0
        val free = calm > 0 && (!dodging || calm >= CALM)
        if (free || (!stay && danger(px, py, px, py, near, 0f) < SLIGHT)) {
            if (free) {
                dodging = false
                return floatArrayOf(goalX, goalY)
            }
            // Come as close as there is room.
            if (!dodging) for (part in PARTS) {
                val x = px + (goalX - px) * part
                val y = py + (goalY - py) * part
                if (danger(px, py, x, y, near, ROOMY) < SLIGHT) return floatArrayOf(x, y)
            }
            return floatArrayOf(px, py)
        }
        if (!dodging) {
            dodging = true
            lastX = Float.NaN
        }

        var bestCost = Float.MAX_VALUE
        var bestX = px
        var bestY = py
        var lastCost = 0f
        fun consider(cx: Float, cy: Float) {
            val x = cx.coerceIn(minX, maxX)
            val y = cy.coerceIn(minY, maxY)
            var cost = pull * hypot(x - goalX, y - goalY) + 0.05f * hypot(x - px, y - py)
            for (e in above) if (abs(e.x - x) < e.halfW + side(e)) cost += 0.5f * max(0f, e.y + e.halfH + room(e) - y)
            if (x < w * CORNER_X && y > h * CORNER_Y) cost += 15f
            // Flying up means meeting shots sooner, and being close to what fires them.
            cost += CLIMB * max(0f, h * 0.63f - y)
            // Bosses fire walls of shots that push us against the edge, where there is no way out.
            if (boss) cost += 2f * max(0f, w * EDGE - min(x, w - x))
            // Changing our mind halfway is what leads into shots, so another way out has to be clearly better.
            if (!lastX.isNaN() && hypot(x - lastX, y - lastY) > 5f) cost += 8f + 0.3f * lastCost
            if (cost < bestCost) cost += danger(px, py, x, y, near, 0f)
            if (cost < bestCost) {
                bestCost = cost
                bestX = x
                bestY = y
            }
        }
        lastCost = 0f
        if (!lastX.isNaN()) {
            consider(lastX, lastY)
            lastCost = min(bestCost, 1000f)
        }
        consider(px, py)
        consider(goalX, goalY)
        for (radius in RADII) for (i in 0 until 16) {
            val a = 2 * PI * i / 16
            consider(px + radius * cos(a).toFloat(), py + radius * sin(a).toFloat())
        }
        lastX = bestX
        lastY = bestY
        if (hypot(bestX - px, bestY - py) < 4f) return floatArrayOf(px, py)
        return floatArrayOf(bestX, bestY)
    }

    /** Where to be to hit something; right here if we already do. Once moving, it goes for the middle. */
    private fun aim(px: Float, py: Float, enemies: List<Track>): Float {
        val ready = enemies.filter { it.y < py && it.age >= KNOWN && it.vy < 150f }
        // A boss comes before the small ones around it, and there is no need to look for its middle.
        val targets = ready.filter { it.halfW >= BIG }.ifEmpty { ready }
        if (aimX.isNaN()) {
            // Many lose sight of each other for a moment, or pass by: only move once nothing is in line for a while.
            if (targets.isEmpty() || targets.any { abs(it.x - px) < it.halfW + BEAM }) idle = 0
            if (targets.isEmpty() || idle++ < PATIENCE) return px
            idle = 0
        }
        val from = if (aimX.isNaN()) px else aimX
        val target = targets.minByOrNull { abs(it.x - from) - 0.15f * it.y }
        aimX = target?.let { it.x + it.vx.coerceIn(-80f, 80f) * 0.3f } ?: Float.NaN
        if (aimX.isNaN()) return px
        if (abs(aimX - px) < 7f) {
            aimX = Float.NaN
            return px
        }
        return aimX
    }

    /** Sparks and glints last a picture or two and seem to fly anywhere; a real shot that far away leaves time to be sure. */
    private fun sure(b: Track, px: Float, py: Float) = b.kind != Kind.BULLET || b.age >= SURE ||
        max(abs(b.x - px) - b.halfW, abs(b.y - py) - b.halfH) < CLOSE

    /**
     * Enemies flash and fall into pieces, which looks like sudden speed; taken seriously, it sends us into real shots.
     * Running into one costs several times as much as a shot does.
     */
    private fun steady(threats: List<Track>) = threats.filter { it.kind != Kind.ENEMY || it.age >= STEADY }.map { e ->
        if (e.kind != Kind.ENEMY) e else Track(e.kind, e.x, e.y, e.halfW, e.halfH).also {
            // What is covered in shots is most likely made of them.
            if (threats.count { s -> s.kind == Kind.BULLET && abs(s.x - e.x) < e.halfW + 4f && abs(s.y - e.y) < e.halfH + 4f } < 2) it.heat = RAM
            val top = if (e.halfW >= BIG) 80f else 200f
            it.vx = e.vx.coerceIn(-top, top)
            it.vy = e.vy.coerceIn(-top, top)
        }
    }

    /** Missiles of bosses hurt most, and already did when they seemed to pass just beside us. */
    private fun isMissile(b: Track) = b.kind == Kind.BULLET && b.halfW >= 5f && b.halfH >= 10f

    /** Free space to leave below an enemy, and beside it. */
    private fun room(e: Track) = if (e.halfW >= BIG) 150f else 80f
    private fun side(e: Track) = if (e.halfW >= BIG) 40f else 15f

    private fun danger(px: Float, py: Float, tx: Float, ty: Float, threats: List<Track>, extra: Float): Float {
        val distance = hypot(tx - px, ty - py)
        var total = 0f
        var t = 0f
        while (t <= HORIZON) {
            val f = if (distance < 0.01f) 1f else min(1f, options.maxSpeed * PACE * t / distance)
            val x = px + (tx - px) * f
            val y = py + (ty - py) * f
            val soon = 1f - t
            for (b in threats) {
                if (t < b.from) continue
                val dx = max(0f, abs(b.x + b.vx * t - x) - b.halfW - (if (isMissile(b)) MISSILE else 0f))
                // Shots may be a little less far than they seem, so do not cut in right behind them.
                val off = y - b.y - b.vy * t
                val tail = if (b.kind == Kind.BULLET && off * b.vy < 0f) min(TAIL, abs(b.vy) * 0.04f) else 0f
                val dy = max(0f, abs(off) - b.halfH - tail)
                if (dx > REACH + extra || dy > REACH + extra) continue
                val gap = hypot(dx, dy) - BODY - extra
                // Grazing the wings is better than being hit in the middle, when there is no clean way out.
                if (gap <= 0f) total += b.heat * 400f * soon * (0.2f + 0.8f * min(1f, -gap / BODY))
                else if (gap < MARGIN) {
                    val k = 1f - gap / MARGIN
                    total += min(1f, b.heat) * 25f * k * k * soon
                }
            }
            t += STEP
        }
        return total
    }

    private companion object {
        val RADII = floatArrayOf(7f, 16f, 32f, 60f, 100f)
        val PARTS = floatArrayOf(0.7f, 0.4f)
        const val HORIZON = 0.7f
        const val STEP = 0.04f
        const val BODY = 12f
        const val MARGIN = 7f

        /** Frames something must have been seen before it is worth moving for. */
        const val STEADY = 4
        const val CALM = 4
        const val SURE = 3
        const val CLOSE = 60f

        /** The same for enemies to line up with, which flash and explode a lot. */
        const val KNOWN = 6

        /** Our shots are this wide to either side, and how many frames to wait before following an enemy. */
        const val BEAM = 3f
        const val PATIENCE = 4

        /** Danger not worth moving for: a near miss, far ahead. */
        const val SLIGHT = 12f
        const val ROOMY = 2f
        const val REACH = BODY + MARGIN
        const val BIG = 18f
        const val CORNER_X = 0.25f
        const val CORNER_Y = 0.70f
        const val EDGE = 0.33f
        const val HUGE = 30f
        const val MISSILE = 6f
        const val RAM = 3f
        const val CLIMB = 0.5f
        const val TAIL = 10f

        /** Share of the top speed to count on; hoping for more would send us across the path of shots. */
        const val PACE = 0.7f
    }
}

/** Frame in, drag out. Knows nothing about Android, so it can be tested against a simulation. */
class Brain(private val eyes: Eyes, private val options: Options) {
    private val tracker = Tracker()
    private val planner = Planner(options)
    private val hazards = Hazards()
    private val delay = DelayEstimator(options.latency)
    val delaySeconds get() = delay.seconds

    /** Everything being followed, for diagnosis. */
    val tracks: List<Track> get() = tracker.tracks
    private var start = Double.NaN
    private var lastTime = 0f
    private var playerX = Float.NaN
    private var playerY = Float.NaN
    private var travelAtFix = floatArrayOf(0f, 0f)
    private var found = false
    private var talking = 0
    private var strayX = 0f
    private var strayY = 0f
    private var strays = 0
    private var seenX = 0f
    private var seenY = 0f
    private var chain = 0
    private var trustedAt = 0f

    /** Time, sighting and drag so far, for the last moments in which the fighter was seen. */
    private val obeyed = ArrayDeque<FloatArray>()

    /** Where the finger was last sent, as a drag distance. */
    private var sentX = Float.NaN
    private var sentY = Float.NaN

    /**
     * [travelX]/[travelY] is the total drag distance commanded so far, in frame pixels. [think] is how many
     * seconds pass until the decision is carried out, which is long on a phone that is hot or saves power.
     */
    fun onFrame(
        pixels: IntArray, w: Int, h: Int, seconds: Double,
        travelX: Float, travelY: Float, ignore: Box? = null, think: Float = 0f,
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
        val trust = if (sight.x != null && sight.y != null) trust(now, sight.x, sight.y, shownX, shownY) else 0f
        val seen = trust > 0f
        val stuck = sight.x != null && sight.y != null && isStuck(now, sight.x, sight.y, shownX, shownY)
        if (stuck) {
            playerX = sight.x!!
            playerY = sight.y!!
        }
        if (sight.x != null && sight.y != null && seen) {
            playerX += (sight.x - playerX) * trust
            playerY += (sight.y - playerY) * trust
            delay.observe(now, sight.x, sight.y)
        } else delay.lost()
        tracker.update(sight.blobs, dt)
        for (t in tracker.tracks) if (t.fresh) {
            t.fresh = false
            // Not if something hostile was there already: shots merge and split while they arrive.
            t.ours = hypot(t.x - playerX, t.y - playerY) < (if (t.kind == Kind.ENEMY) 40f else 24f) &&
                tracker.tracks.none {
                    it !== t && !it.fresh && !it.ours && it.kind == t.kind &&
                        abs(it.x - t.x) < it.halfW + t.halfW + 20f && abs(it.y - t.y) < it.halfH + t.halfH + 20f
                }
        } else if (t.kind == Kind.ENEMY && t.age >= 3 && t.vy < -120f) t.ours = true // Our own missile.

        // Meanwhile shots fly on, and the finger goes where it was sent before.
        val lead = delay.seconds + think
        // Buttons and counters share colours with bullets and items, but never move.
        val ahead = tracker.tracks.filter { !it.ours && (it.kind == Kind.ENEMY || it.still < HUD_SECONDS) }.map { t ->
            Track(t.kind, t.x + t.vx * lead, t.y + t.vy * lead, t.halfW, t.halfH).also {
                it.vx = t.vx
                it.vy = t.vy
                it.age = t.age
                it.reach = t.reach
            }
        }
        val enemies = ahead.filter { it.kind == Kind.ENEMY }
        val lines = hazards.update(now, sight.beams, playerY, h, enemies)
        // Crystals fly to the fighter by themselves; what is already on top of it needs no chasing either.
        val items = ahead.filter {
            val dx = playerX - it.x
            val dy = playerY - it.y
            val gap = hypot(dx, dy)
            it.kind == Kind.ITEM && it.age >= 2 && gap > 22f && !hazards.owns(it) && (it.vx * dx + it.vy * dy) / gap < 90f
        }
        // Fast, straight-up projectiles are our own shots.
        val bullets = ahead.filter {
            it.kind == Kind.BULLET && !hazards.owns(it) && !(it.age >= 1 && it.vy < -250f && abs(it.vx) < 80f)
        }
        val restX = if (sentX.isNaN()) 0f else sentX - travelX
        val restY = if (sentY.isNaN()) 0f else sentY - travelY
        val k = min(1f, options.maxSpeed * think / max(0.01f, hypot(restX, restY)))
        val nowX = playerX + travelX - shownX + restX * k
        val nowY = playerY + travelY - shownY + restY * k
        talking = if (sight.talk) min(talking + 1, TALK * 2) else max(0, talking - 1)
        if (talking >= TALK) {
            // The portraits look like enemies, but there is nothing to do.
            sentX = Float.NaN
            return Decision(0f, 0f, nowX, nowY, seen, 0, 0, 0, true)
        }
        val target = planner.plan(nowX, nowY, w, h, bullets + enemies + lines, enemies, items)
        sentX = target[0] - nowX + restX * k + travelX
        sentY = target[1] - nowY + restY * k + travelY
        return Decision(
            sentX - travelX, sentY - travelY, nowX, nowY, seen,
            bullets.size, enemies.size, items.size, lines = hazards.size, stuck = stuck,
        )
    }

    /**
     * Whether the finger went far while the fighter stayed where it was. The game ignores a touch that began while
     * it did not take any, as when a boss enters, for as long as that finger stays down.
     */
    private fun isStuck(now: Float, x: Float, y: Float, shownX: Float, shownY: Float): Boolean {
        obeyed.addLast(floatArrayOf(now, x, y, shownX, shownY))
        while (now - obeyed.first()[0] > 0.7f) obeyed.removeFirst()
        if (obeyed.size < 8 || now - obeyed.first()[0] < 0.3f) return false
        if (obeyed.any { abs(it[1] - x) > 5f || abs(it[2] - y) > 5f }) return false
        if (obeyed.none { hypot(it[3] - shownX, it[4] - shownY) > 24f }) return false
        obeyed.clear()
        return true
    }

    /**
     * How far to follow a sighting. The fighter goes exactly where it is dragged, so where it should be is
     * known better than what a single picture shows; only a lasting disagreement proves that wrong.
     */
    private fun trust(now: Float, x: Float, y: Float, shownX: Float, shownY: Float): Float {
        val steady = hypot(x - seenX, y - seenY) < 25f
        seenX = x
        seenY = y
        chain = if (steady) chain + 1 else 0
        if (hypot(x - playerX, y - playerY) < NEAR) {
            strays = 0
            trustedAt = now
            found = true
            // Evens out small measuring errors, which would make the fighter tremble.
            return 0.25f
        }
        // Sightings elsewhere vote for a place relative to the finger; wrong ones are scattered or do not follow it.
        val ex = x - shownX - strayX
        val ey = y - shownY - strayY
        if (hypot(ex, ey) < 16f) {
            strays++
            strayX += ex * 0.25f
            strayY += ey * 0.25f
        } else if (--strays <= 0) {
            strays = 1
            strayX = x - shownX
            strayY = y - shownY
        }
        // Should the finger tell nothing, for example while the player steers, go by the pictures alone.
        val astray = now - trustedAt > ASTRAY && chain >= 4
        if (found && strays < STRAYS && !astray) return 0f
        strays = 0
        trustedAt = now
        found = true
        return 1f
    }
    private companion object {
        const val HUD_SECONDS = 2f
        const val NEAR = 18f
        const val STRAYS = 10

        /** Frames in a row before a dialogue is believed. */
        const val TALK = 4
        const val ASTRAY = 0.4f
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
