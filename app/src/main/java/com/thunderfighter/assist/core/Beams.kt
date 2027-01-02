package com.thunderfighter.assist.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What a line across the picture means. A red one only announces a missile, which then comes down right
 * there, too fast to be dodged on sight. A green orb or a cyan glow announces a laser straight below it.
 */
enum class Line { WARNING, ORB, GLOW, GREEN, CYAN, BLUE }

/** A line from its upper to its lower end; [swollen] if the glow above it is at its largest. */
class Beam(val line: Line, val x0: Float, val y0: Float, val x1: Float, val y1: Float, val swollen: Boolean = false) {
    fun at(y: Float) = if (y1 - y0 < 1f) x0 else x0 + (x1 - x0) * (y - y0) / (y1 - y0)
}

/** Finds warning lines and lasers, which are too thin and too long for [Vision]. Not thread safe. */
class BeamFinder {
    private var start = IntArray(0)
    private var count = IntArray(0)
    private var columns = IntArray(0)

    fun find(pixels: IntArray, w: Int, h: Int): List<Beam> {
        val out = ArrayList<Beam>()
        upright(pixels, w, h, out)
        orb(pixels, w, h, out)
        glow(pixels, w, h, out)
        blue(pixels, w, h, out)
        return out
    }

    /** Straight down from the top to the bottom. */
    private fun upright(pixels: IntArray, w: Int, h: Int, out: ArrayList<Beam>) {
        val redTop = h * 20 / 100
        val greenTop = h * 50 / 100
        // Our own wide beam is cyan too, but never below us.
        val cyanLow = h * 82 / 100
        val end = h * 94 / 100
        if (columns.size != w * 4) columns = IntArray(w * 4)
        columns.fill(0)
        // Row by row, in the order in which the picture lies in memory.
        for (y in redTop until end step 2) {
            for (x in 4 until w - 4) {
                val i = y * w + x
                val c = pixels[i]
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                if (r >= 110 && r - g >= 60 && r - b >= 60 &&
                    r - ((pixels[i - 3] shr 16) and 255) >= 40 && r - ((pixels[i + 3] shr 16) and 255) >= 40
                ) columns[x * 4]++
                if (y < greenTop) continue
                if (g >= 190 && g - r >= 60 && g - b >= 90) columns[x * 4 + 1]++
                if (isCyan(c)) {
                    columns[x * 4 + 2]++
                    if (y >= cyanLow) columns[x * 4 + 3]++
                }
            }
        }
        for (x in 4 until w - 4) {
            val red = columns[x * 4]
            val green = columns[x * 4 + 1]
            val cyan = columns[x * 4 + 2]
            val low = columns[x * 4 + 3]
            val line = when {
                red * 2 >= (end - redTop) * 60 / 100 -> Line.WARNING
                green * 2 >= (end - greenTop) * 60 / 100 -> Line.GREEN
                cyan * 2 >= (end - greenTop) * 60 / 100 && low * 2 >= (end - cyanLow) * 85 / 100 -> Line.CYAN
                else -> null
            }
            if (line != null && out.none { it.line == line && x - it.x0 < 8f }) {
                out += Beam(line, x + 0.5f, if (line == Line.WARNING) 0f else h * 0.3f, x + 0.5f, h.toFloat())
            }
        }
    }

    /** A green glowing ball with a white middle, where a laser is being charged. */
    private fun orb(pixels: IntArray, w: Int, h: Int, out: ArrayList<Beam>) {
        for (y in h * 20 / 100 until h * 60 / 100) for (x in 12 until w - 12) {
            val c = pixels[y * w + x]
            val g = (c shr 8) and 255
            if (g < 240 || g - ((c shr 16) and 255) < 30 || g - (c and 255) < 20) continue
            if (out.any { it.line == Line.ORB && abs(it.x0 - x) < 12f && abs(it.y0 - y) < 12f }) continue
            var near = 0
            var far = 0
            for (k in DIRECTIONS.indices step 2) {
                if (isGreen(pixels[(y + DIRECTIONS[k + 1] * 3) * w + x + DIRECTIONS[k] * 3], 150)) near++
                if (isGreen(pixels[(y + DIRECTIONS[k + 1] * 9) * w + x + DIRECTIONS[k] * 9], 200)) far++
            }
            if (near >= 7 && far <= 1) out += Beam(Line.ORB, x + 0.5f, y.toFloat(), x + 0.5f, h.toFloat())
        }
    }

    private fun isCyan(c: Int): Boolean {
        val r = (c shr 16) and 255
        val g = (c shr 8) and 255
        val b = c and 255
        return b >= 190 && g >= 140 && b - r >= 50 && b >= g - 10
    }

    private fun isTeal(c: Int): Boolean {
        val r = (c shr 16) and 255
        val g = (c shr 8) and 255
        val b = c and 255
        return b >= 90 && b - r >= 30 && g - r >= 25 && b >= g - 5
    }

    /** The same, but neither as bright as our wide beam nor as blue as engines. */
    private fun isMist(c: Int) = isTeal(c) && c and 255 <= 220 && (c and 255) - ((c shr 8) and 255) <= 50

    /** A white spot where a cyan laser is being charged in a cyan glow, which swells and shrinks. */
    private fun glow(pixels: IntArray, w: Int, h: Int, out: ArrayList<Beam>) {
        for (y in h * 24 / 100 until h * 50 / 100) for (x in 12 until w - 12) {
            val c = pixels[y * w + x]
            if ((c shr 16) and 255 < 220 || (c shr 8) and 255 < 235 || c and 255 < 240) continue
            if (out.any { it.line == Line.GLOW && abs(it.x0 - x) < 14f && abs(it.y0 - y) < 14f }) continue
            var near = 0
            for (k in DIRECTIONS.indices step 2) {
                for (far in 4..20) {
                    val cx = x + DIRECTIONS[k] * far
                    if (cx in 0 until w && isTeal(pixels[(y + DIRECTIONS[k + 1] * far) * w + cx])) {
                        near++
                        break
                    }
                }
            }
            if (near < 6) continue
            // Our own wide beam has such spots too, but goes on below them.
            var below = 0
            for (cy in y + 30 until y + 90 step 2) if (isCyan(pixels[cy * w + x]) || pixels[cy * w + x] and 0xFFFF >= 0xE6F0) below++
            if (below > 10) continue
            var ring = 0
            for (k in DIRECTIONS.indices step 2) if ((9..24).any { far ->
                    val cx = x + DIRECTIONS[k] * far
                    cx in 0 until w && isMist(pixels[(y + DIRECTIONS[k + 1] * far) * w + cx])
                }) ring++
            out += Beam(Line.GLOW, x + 0.5f, y.toFloat(), x + 0.5f, h.toFloat(), ring >= 7)
        }
    }

    private fun isGreen(c: Int, least: Int): Boolean {
        val g = (c shr 8) and 255
        return g >= least && g - ((c shr 16) and 255) >= 30 && g - (c and 255) >= 25
    }

    private fun isBlue(pixels: IntArray, i: Int): Boolean {
        val c = pixels[i]
        val g = (c shr 8) and 255
        val b = c and 255
        return b >= 190 && g >= 120 && b - ((c shr 16) and 255) >= 45 &&
            g - ((pixels[i - 5] shr 8) and 255) >= 40 && g - ((pixels[i + 5] shr 8) and 255) >= 40
    }

    /** Thin slanted lasers. Our own shots have the same colour, but are much shorter. */
    private fun blue(pixels: IntArray, w: Int, h: Int, out: ArrayList<Beam>) {
        if (start.size != w * h) {
            start = IntArray(w * h)
            count = IntArray(w * h)
        }
        start.fill(-1)
        val top = h * 12 / 100
        val end = h * 96 / 100
        for (y in top until end) for (x in 6 until w - 6) {
            val i = y * w + x
            if (!isBlue(pixels, i)) continue
            // Goes on from the longest line that ended just above.
            var from = i
            var n = 1
            for (back in 1..5) {
                if (y - back < top) break
                for (dx in -back..back) {
                    val j = i - back * w + dx
                    if (start[j] >= 0 && count[j] + 1 > n) {
                        n = count[j] + 1
                        from = start[j]
                    }
                }
                if (n > 1) break
            }
            start[i] = from
            count[i] = n
        }
        val long = h * SHORT / 100
        var found = 0
        for (y in end - 1 downTo top + long) for (x in 6 until w - 6) {
            val i = y * w + x
            if (start[i] < 0 || y - start[i] / w < long) continue
            val y0 = start[i] / w
            val beam = Beam(Line.BLUE, start[i] % w + 0.5f, y0.toFloat(), x + 0.5f, y.toFloat())
            if (out.any { it.line == Line.BLUE && abs(it.at(y0.toFloat()) - beam.x0) < 6f && abs(it.at(y.toFloat()) - beam.x1) < 6f }) continue
            var on = 0
            for (cy in y0..y) {
                val cx = beam.at(cy.toFloat()).toInt()
                if ((cx - 1..cx + 1).any { it in 0 until w && start[cy * w + it] >= 0 }) on++
            }
            if (on * 100 < (y - y0 + 1) * 88) continue
            // Often only a part of a laser can be seen, but our own shots that look as long fly nearly straight up.
            if (y - y0 < h * LONG / 100 && abs(beam.x1 - beam.x0) < (y - y0) * 0.08f) continue
            out += beam
            if (++found >= MOST) return
        }
    }

    private companion object {
        /** Length of a laser and the least of it that must be seen, in percent of the height of the picture. */
        const val LONG = 20
        const val SHORT = 15
        const val MOST = 16
        val DIRECTIONS = intArrayOf(1, 0, 1, 1, 0, 1, -1, 1, -1, 0, -1, -1, 0, -1, 1, -1)
    }
}

/** Remembers lines, as they blink, and turns them into things to keep away from. */
class Hazards {
    private class Known(var beam: Beam, val since: Float) {
        var seen = since
        var times = 1
        var hostile = false
        var falls = 0

        /** The most of a [Line.BLUE] that was seen at once; less of it says little about where it is going. */
        var whole = beam
        var swollen = if (beam.swollen) 1 else 0
    }

    private val known = ArrayList<Known>()

    /** Those being avoided, for diagnosis. */
    internal val avoided get() = known.filter { sure(it) }.map { it.beam }

    /** How many lines are being avoided. */
    var size = 0
        private set

    fun update(now: Float, beams: List<Beam>, playerY: Float, h: Int, enemies: List<Track>): List<Track> {
        for (b in beams) {
            // Only bosses charge lasers.
            if (b.line == Line.ORB && enemies.none { it.halfW >= 18f && abs(it.x - b.x0) < it.halfW && abs(it.y - b.y0) < it.halfH + 25f }) continue
            val k = known.firstOrNull { same(it.beam, b) }
            if (k == null) {
                known += Known(b, now)
                continue
            }
            // Our own shots fly up; lasers come down, or are below us already.
            if (b.line == Line.BLUE) {
                if (b.y1 - k.beam.y1 > 3f && b.y0 >= k.beam.y0 - 3f) k.falls++
                if (b.y1 - b.y0 >= h * 0.2f && (b.y1 > playerY + 15f || k.falls > 0) || k.falls >= 2) k.hostile = true
            }
            // Measured from where it began: what drifts away is a falling pickup.
            if (b.line == Line.BLUE) {
                if (b.y1 - b.y0 >= (k.whole.y1 - k.whole.y0) * 0.95f) k.whole = b
                // It moves along itself.
                k.beam = Beam(b.line, k.whole.at(b.y0), b.y0, k.whole.at(b.y1), b.y1)
            } else if (b.line != Line.ORB && b.line != Line.GLOW) k.beam = b
            k.seen = now
            k.times++
            if (b.swollen) k.swollen++
        }
        known.removeAll { now - it.seen > hold(it.beam.line) }
        val out = ArrayList<Track>()
        size = 0
        for (k in known) {
            val b = k.beam
            if (!sure(k)) continue
            size++
            if (b.line == Line.BLUE) {
                // Everything further down is next. It takes a whole life too.
                val moved = (now - k.seen) * SPEED
                var y = b.y0 + moved + PIECE / 2
                while (y < h) {
                    out += piece(b.at(y), y, 3f, PIECE / 2, DEADLY).also { it.from = max(0f, (y - b.y1 - moved) / SPEED - EARLIER) }
                    y += PIECE
                }
            } else {
                // Until the missile or laser is due, the line may still be crossed.
                val due = if (b.line == Line.WARNING) 1.4f else 0.8f
                val heat = if (b.line == Line.GREEN || b.line == Line.CYAN || now - k.since >= due) 1f else EARLY
                val y = (b.y0 + h) / 2
                val halfH = (h - b.y0) / 2
                out += when (b.line) {
                    // Wide, and takes a whole life at once; but until then there is time to choose a way out.
                    Line.GLOW -> piece(b.x0, y, WIDE, halfH, DEADLY).also { it.from = max(0f, due - (now - k.since)) }
                    Line.CYAN -> piece(b.x0, y, WIDE, halfH, heat)
                    else -> piece(b.x0, y, 5f, halfH, heat)
                }
            }
        }
        return out
    }

    /** Whether this is a bit of such a line, which has the colour of a shot or of a pickup. */
    fun owns(t: Track) = t.halfW <= 6f && (t.reach != null || abs(t.vx) < 40f && abs(t.vy) < 40f) && known.any {
        abs(it.beam.x0 - t.x) < 5f && when (it.beam.line) {
            Line.WARNING, Line.GREEN, Line.CYAN -> t.y + t.halfH >= it.beam.y0
            Line.ORB, Line.GLOW -> sure(it) && abs(it.beam.y0 - t.y) < 8f
            Line.BLUE -> false
        }
    }

    private fun sure(k: Known) = when (k.beam.line) {
        Line.WARNING, Line.GREEN, Line.CYAN -> k.times >= 2
        // Pickups and sparks are green too, but never stay in one place.
        Line.ORB -> k.times >= 6 && k.seen - k.since >= 0.3f
        // Sparks of our own shots look similar, but only bosses have two side by side that swell.
        Line.GLOW -> k.times >= 4 && k.seen - k.since >= 0.15f && known.any {
            it.beam.line == Line.GLOW && it.times >= 4 && it.swollen + k.swollen >= 2 && abs(it.beam.y0 - k.beam.y0) < 6f && abs(it.beam.x0 - k.beam.x0) in 90f..115f
        }
        Line.BLUE -> k.hostile
    }

    private fun piece(x: Float, y: Float, halfW: Float, halfH: Float, heat: Float) =
        Track(Kind.BULLET, x, y, halfW, halfH).also { it.heat = heat }

    private fun same(a: Beam, b: Beam): Boolean {
        if (a.line != b.line) return false
        if (a.line != Line.BLUE) return abs(a.x0 - b.x0) < 8f && abs(a.y0 - b.y0) < 8f
        // Compared where both are, as one may have moved along itself.
        val from = max(a.y0, b.y0)
        val to = min(a.y1, b.y1)
        return to - from > 20f && abs(a.at(from) - b.at(from)) < 8f && abs(a.at(to) - b.at(to)) < 8f
    }

    /** How long a line counts after it was last seen: the missile comes after its warning has gone. */
    private fun hold(line: Line) = when (line) {
        Line.WARNING -> 1.0f
        Line.ORB -> 0.6f
        // It goes out where the laser begins, which lasts for about half a second.
        Line.GLOW -> 0.8f
        Line.GREEN, Line.CYAN -> 0.2f
        // Parts of it get lost among our own shots.
        Line.BLUE -> 0.5f
    }

    private companion object {
        const val PIECE = 16f
        const val EARLY = 0.15f
        const val DEADLY = 3f
        const val WIDE = 8f

        /** How fast slanted lasers come down, in pixels per second, and by how much they may be early. */
        const val SPEED = 230f
        const val EARLIER = 0.25f
    }
}