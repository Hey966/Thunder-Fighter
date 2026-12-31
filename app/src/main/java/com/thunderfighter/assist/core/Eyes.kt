package com.thunderfighter.assist.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** What was found in one frame. [x]/[y] is the fighter, or null when it is not on screen. */
class Sight(val blobs: List<Blob>, val x: Float?, val y: Float?)

interface Eyes {
    /** ([px], [py]) is where the fighter should be. */
    fun look(pixels: IntArray, w: Int, h: Int, ignore: Box?, px: Float, py: Float): Sight
}

/** Tells everything apart by colour alone, for scenes with a plain background. */
class ColourEyes(palette: Palette) : Eyes {
    private val vision = Vision(palette)

    override fun look(pixels: IntArray, w: Int, h: Int, ignore: Box?, px: Float, py: Float): Sight {
        val blobs = vision.detect(pixels, w, h, ignore)
        val seen = blobs.filter { it.kind == Kind.PLAYER }.maxByOrNull { it.area - hypot(it.x - px, it.y - py) }
        // Our own beam often shares the fighter's colours and stretches the blob upwards.
        val y = seen?.let { it.y + it.halfH - min(it.halfH, w * 0.10f) }
        return Sight(blobs.filter { it.kind != Kind.PLAYER }, seen?.x, y)
    }
}

/**
 * Finds the fighter by its layout: a bright hull with a purple wingman flame at a fixed distance on
 * either side. Colours of the hull change as it rolls and glows, but this layout stays the same.
 */
class Formation(private val leftX: Int, private val rightX: Int, private val flameY: Int) {
    private var hull = IntArray(0)
    private var flame = IntArray(0)
    private var stride = 0

    /** Quality of the last match; 100 is perfect. */
    var score = 0f
        private set

    /** Searches within [reach] of ([px], [py]), or everywhere, but then only for a clear match, without it. */
    fun find(pixels: IntArray, w: Int, h: Int, px: Float, py: Float, reach: Float?): Pair<Int, Int>? {
        sum(pixels, w, h)
        // The pair of wingmen first. In fast moves they trail behind, so the hull may be off their middle.
        var best = 0f
        var mx = 0
        var my = 0
        val r = reach?.toInt() ?: max(w, h)
        val pace = if (reach == null) 2 else 1
        val xs = max(8, px.toInt() - r)..min(w - 9, px.toInt() + r) step pace
        for (cy in max(h / 5, py.toInt() - r)..min(h - 21, py.toInt() + r) step pace) for (cx in xs) {
            val far = if (reach == null) 0f else hypot(cx - px, cy - py)
            if (reach != null && far > reach) continue
            val left = wing(w, h, cx + leftX, cy + flameY)
            val right = wing(w, h, cx + rightX, cy + flameY)
            // One wingman may be outside the picture.
            val wings = when {
                left == null -> (right ?: 0f) * 0.9f
                right == null -> left * 0.9f
                else -> min(left, right) * 0.7f + max(left, right) * 0.3f
            }
            // A bright spot without wingmen, such as the bomb button, is not the fighter.
            if (wings < MIN_WINGS) continue
            val body = count(hull, w, h, cx - 9, cy - 10, cx + 9, cy + 10)
            val core = count(hull, w, h, cx - 4, cy - 7, cx + 4, cy + 7)
            val s = wings * 60f + min(body, FULL_HULL) * 20f / FULL_HULL + core * 20f / 135f - 0.12f * far
            if (s > best) {
                best = s
                mx = cx
                my = cy
            }
        }
        score = best
        if (best < (if (reach == null) CLEAR else ACCEPT)) return null
        var x = mx
        var y = my
        var top = 0f
        for (cy in max(0, my - LAG_Y)..min(h - 1, my + LAG_Y)) for (cx in max(0, mx - LAG_X)..min(w - 1, mx + LAG_X)) {
            // The narrow inner box rewards being centred, where the wide one has stopped growing.
            val s = count(hull, w, h, cx - 4, cy - 7, cx + 4, cy + 7) * 25f / 135f +
                min(count(hull, w, h, cx - 9, cy - 10, cx + 9, cy + 10), FULL_HULL) * 15f / FULL_HULL -
                0.3f * hypot((cx - mx).toFloat(), (cy - my).toFloat()) -
                (if (reach == null) 0f else 0.1f * hypot(cx - px, cy - py))
            if (s > top) {
                top = s
                x = cx
                y = cy
            }
        }
        return if (top < MIN_BODY) null else x to y
    }
    /** 0..1 for a flame with a dark wingman, not the rest of a beam, right above it; null when off screen. */
    private fun wing(w: Int, h: Int, x: Int, y: Int): Float? {
        if (x < 3 || x >= w - 3) return null
        val fire = min(1f, count(flame, w, h, x - 3, y - 5, x + 3, y + 5) / FULL_FLAME)
        val above = min(
            1f,
            (count(flame, w, h, x - 3, y - 17, x + 3, y - 9) + count(hull, w, h, x - 3, y - 17, x + 3, y - 9)) / FULL_FLAME,
        )
        return max(0f, fire - 0.9f * above)
    }

    private fun sum(pixels: IntArray, w: Int, h: Int) {
        stride = w + 1
        if (hull.size != stride * (h + 1)) {
            hull = IntArray(stride * (h + 1))
            flame = IntArray(stride * (h + 1))
        }
        for (y in 0 until h) {
            var a = 0
            var b = 0
            for (x in 0 until w) {
                val c = pixels[y * w + x]
                if (isHull(c)) a++
                if (isFlame(c)) b++
                val i = (y + 1) * stride + x + 1
                hull[i] = hull[i - stride] + a
                flame[i] = flame[i - stride] + b
            }
        }
    }

    private fun count(sums: IntArray, w: Int, h: Int, x0: Int, y0: Int, x1: Int, y1: Int): Float {
        val l = x0.coerceIn(0, w)
        val r = (x1 + 1).coerceIn(0, w)
        val t = y0.coerceIn(0, h) * stride
        val b = (y1 + 1).coerceIn(0, h) * stride
        return (sums[b + r] - sums[b + l] - sums[t + r] + sums[t + l]).toFloat()
    }

    override fun toString() = "$leftX,$rightX,$flameY"

    companion object {
        private const val MIN_BODY = 6f
        private const val LAG_X = 28
        private const val LAG_Y = 22
        private const val FULL_HULL = 200f
        private const val FULL_FLAME = 28f
        private const val MIN_WINGS = 0.25f
        private const val ACCEPT = 34f
        private const val CLEAR = 45f

        /** Measured in a recording of one fighter with its usual two wingmen. */
        val DEFAULT = Formation(-37, 37, 10)

        private fun isHull(c: Int): Boolean {
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val b = c and 255
            return minOf(r, g, b) >= 120 || (b >= 165 && g >= 135 && b >= r)
        }

        private fun isFlame(c: Int): Boolean {
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val b = c and 255
            return r >= 100 && b >= 110 && r - g >= 35 && b - g >= 45
        }
    }
}

/**
 * Reads the real game: hostile shots are red, enemies are grey, white or flash dark red, and pickups are
 * cyan or green. Our own fighter shares its colours with rivers and beams, so it is found by its layout.
 */
class GameEyes(samples: List<Sample>, tolerance: Int, private val formation: Formation = Formation.DEFAULT) : Eyes {
    private val vision = Vision(Palette(samples, tolerance, ::classify), intArrayOf(1, 1, 1, 3, 2))
    private var missed = LOST

    /** Quality of the last fighter match, for diagnosis. */
    val match get() = formation.score

    override fun look(pixels: IntArray, w: Int, h: Int, ignore: Box?, px: Float, py: Float): Sight {
        val at = formation.find(pixels, w, h, px, py, if (missed < LOST) 36f + 14f * missed else null)
        missed = if (at == null) missed + 1 else 0
        val found = vision.detect(pixels, w, h, ignore)
        val blobs = found.mapNotNull { sort(it, w, h) }
        if (at != null) {
            // Parts of the hull look like crystals.
            val others = blobs.filter { it.kind != Kind.ITEM || hypot(it.x - at.first, it.y - at.second) > 18f }
            return Sight(others, at.first.toFloat(), at.second.toFloat())
        }
        // Fighters without such wingmen can still be found by colours the user has picked.
        val own = found.filter { it.kind == Kind.PLAYER }.maxByOrNull { it.area - hypot(it.x - px, it.y - py) }
        return Sight(blobs, own?.x, own?.y)
    }

    /** Corrects or drops blobs by position and shape. */
    private fun sort(b: Blob, w: Int, h: Int): Blob? {
        // Score bar at the top, navigation bar at the bottom, bomb button in the corner.
        if (b.y < h * 0.05f || b.y > h * 0.97f) return null
        if (b.x < w * 0.20f && b.y > h * 0.83f && b.y < h * 0.93f) return null
        return when (b.kind) {
            Kind.BULLET -> if (b.halfW > 7f) b.copy(kind = Kind.ENEMY) else b
            Kind.ENEMY -> b.takeIf { it.halfW >= 7f && it.halfH >= 6f && it.area >= 40 }
            Kind.ITEM -> b.takeIf {
                it.halfW >= 3f && it.halfH >= 2.5f && it.halfH < it.halfW * 1.7f && it.halfW < it.halfH * 2.5f &&
                    it.halfW < 16f && it.area >= 14
            }
            else -> null
        }
    }

    companion object {
        // Frames without a match before its last position stops mattering.
        private const val LOST = 10

        fun classify(r: Int, g: Int, b: Int): Kind {
            val high = maxOf(r, g, b)
            val low = minOf(r, g, b)
            return when {
                r >= 110 && r - g >= 60 && r - b >= 60 && abs(g - b) <= 110 && g <= 170 -> Kind.BULLET
                b >= 175 && g >= 170 && r in 80..200 && b - r >= 30 && abs(g - b) <= 40 -> Kind.ITEM
                g >= 170 && g - r >= 70 && b >= 80 && g - b >= 20 -> Kind.ITEM
                low >= 150 && high - low <= 45 -> Kind.ENEMY
                else -> Kind.BACKGROUND
            }
        }
    }
}