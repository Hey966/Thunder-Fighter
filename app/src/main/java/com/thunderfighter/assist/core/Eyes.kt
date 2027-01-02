package com.thunderfighter.assist.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Whether this is where the bomb is, or above it the second skill that some modes have. */
internal fun isButton(x: Float, y: Float, w: Int, h: Int) = x < w * 0.20f && y > h * 0.74f && y < h * 0.93f

/** What was found in one frame. [x]/[y] is the fighter, or null when it is not on screen. */
class Sight(val blobs: List<Blob>, val x: Float?, val y: Float?, val talk: Boolean = false, val beams: List<Beam> = emptyList())

/**
 * Whether people are talking: a wide blue panel, light at the top, dark further down and lighter again at the
 * very bottom. What is behind shows through a little, so only rows without text or borders are compared.
 */
internal fun hasDialogue(pixels: IntArray, w: Int, h: Int): Boolean {
    val from = w * 30 / 100
    val to = w * 70 / 100

    /** How green a row is on average, or -1 if it is not one even blue. */
    fun row(y: Int): Int {
        var r = 0
        var g = 0
        var b = 0
        var n = 0
        for (x in from until to step 2) {
            val c = pixels[y * w + x]
            r += (c shr 16) and 255
            g += (c shr 8) and 255
            b += c and 255
            n++
        }
        r /= n
        g /= n
        b /= n
        if (r > 60 || g !in 25..115 || b - g < 20 || g - r < 12) return -1
        var same = 0
        for (x in from until to step 2) {
            val c = pixels[y * w + x]
            if (abs(((c shr 16) and 255) - r) <= 26 && abs(((c shr 8) and 255) - g) <= 20 && abs((c and 255) - b) <= 28) same++
        }
        return if (same * 100 >= n * 85) g else -1
    }

    /** Whether the panel goes on to the edge of the screen; the question whether to pay for a new life does not. */
    fun wide(y: Int, green: Int) = listOf(w * 4 / 100..w * 6 / 100, w * 94 / 100..w * 96 / 100).any { side ->
        side.all { x ->
            listOf(y + 2, y + 3).all {
                val c = pixels[it * w + x]
                abs(((c shr 8) and 255) - green) <= 24 && (c and 255) - ((c shr 16) and 255) >= 50
            }
        }
    }

    // The height follows from the width, which is that of the screen.
    val dark = w * 18 / 100
    val bottom = w * 205 / 1000
    for (y in h * 20 / 100 until min(h * 60 / 100, h - bottom - 4)) {
        val top = row(y)
        if (top < 58 || row(y + 1) < 55 || !wide(y, top)) continue
        val low = row(y + dark)
        if (low < 0 || low > top - 18 || row(y + dark - 2) < 0) continue
        for (d in bottom - 2..bottom + 2) if (row(y + d) >= low + 10 && row(y + d - 2) >= low + 5) return true
    }
    return false
}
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
        return Sight(blobs.filter { it.kind != Kind.PLAYER }, seen?.x, y, hasDialogue(pixels, w, h))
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

    /** The rows that were counted. */
    private var top = 0
    private var bottom = 0

    /** Quality of the last match; 100 is perfect. */
    var score = 0f
        private set

    /** Searches within [reach] of ([px], [py]), or everywhere, but then only for a clear match, without it. */
    fun find(pixels: IntArray, w: Int, h: Int, px: Float, py: Float, reach: Float?): Pair<Int, Int>? {
        // Nothing further away than that is looked at below.
        if (reach == null) sum(pixels, w, 0, h, h)
        else sum(pixels, w, (py - reach).toInt() - LAG_Y - 20, (py + reach).toInt() + LAG_Y + 20, h)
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
            // The skill buttons are bright, and purple skies pass for flames next to them.
            if (reach == null && isButton(cx.toFloat(), cy.toFloat(), w, h)) continue
            val left = wing(w, h, cx + leftX, cy + flameY)
            val right = wing(w, h, cx + rightX, cy + flameY)
            // One wingman may be outside the picture or covered.
            val wings = when {
                left == null -> (right ?: 0f) * 0.9f
                right == null -> left * 0.9f
                else -> min(left, right) * 0.7f + max(left, right) * 0.3f
            }
            // A bright spot without wingmen, such as the bomb button, is not the fighter.
            if (wings < MIN_WINGS) continue
            val body = count(hull, w, h, cx - 9, cy - 10, cx + 9, cy + 10)
            val core = count(hull, w, h, cx - 4, cy - 7, cx + 4, cy + 7)
            val s = wings * 60f + min(body, FULL_HULL) * 20f / FULL_HULL + core * 20f / 135f - 0.3f * far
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
            // The bomb button is brighter than any hull.
            if (hypot(cx - w * 0.11f, cy - h * 0.88f) < 13f) continue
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
        // The bomb button is drawn over the wingman.
        if (x < w * 0.20f && y > h * 0.83f && y < h * 0.95f) return null
        val fire = min(1f, count(flame, w, h, x - 3, y - 5, x + 3, y + 5) / FULL_FLAME)
        val above = min(
            1f,
            (count(flame, w, h, x - 3, y - 17, x + 3, y - 9) + count(hull, w, h, x - 3, y - 17, x + 3, y - 9)) / FULL_FLAME,
        )
        return max(0f, fire - 0.9f * above)
    }

    private fun sum(pixels: IntArray, w: Int, from: Int, to: Int, h: Int) {
        top = from.coerceIn(0, h)
        bottom = to.coerceIn(top, h)
        stride = w + 1
        if (hull.size != stride * (h + 1)) {
            hull = IntArray(stride * (h + 1))
            flame = IntArray(stride * (h + 1))
        }
        hull.fill(0, top * stride, (top + 1) * stride)
        flame.fill(0, top * stride, (top + 1) * stride)
        for (y in top until bottom) {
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
        val t = y0.coerceIn(top, bottom) * stride
        val b = (y1 + 1).coerceIn(top, bottom) * stride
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
        val DEFAULT get() = Formation(-37, 37, 10)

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
    private val lines = BeamFinder()
    private val dart = Dart()

    /** Above zero while the fighter looks like a [Dart]; changes slowly, as one is flown for a whole stage. */
    private var teal = 0f
    private var missed = LOST
    private var clean = IntArray(0)
    private var clear = IntArray(0)
    private var ring = BooleanArray(0)
    private var ringSum = IntArray(0)
    private var scores = ByteArray(0)

    /** Quality of the last fighter match, for diagnosis. */
    val match get() = if (teal > 0f) dart.score else formation.score

    override fun look(pixels: IntArray, w: Int, h: Int, ignore: Box?, px: Float, py: Float): Sight {
        val raw = pixels
        // Every millisecond counts on a phone that is busy with the game, so its processors share the work.
        val beams = Helpers.run { hasDialogue(raw, w, h) to lines.find(raw, w, h) }
        val marks = Helpers.run { Marks(orbs(raw, w, h), gifts(raw, w, h), redShip(raw, w, h)) }
        val at: Pair<Int, Int>?
        val found: List<Blob>
        val pixels: IntArray
        try {
            pixels = withoutSunset(raw, w, h)
            at = fighter(pixels, raw, w, h, px, py, if (missed < LOST) 26f + 5f * missed else null)
            found = vision.detect(withoutClouds(pixels, w, h, pixels !== raw), w, h, ignore)
        } finally {
            // They read the same picture, which is overwritten once this returns.
            beams.join()
            marks.join()
        }
        return look(pixels, raw, w, h, px, py, at, found, marks.get(), beams.get().first, beams.get().second)
    }

    private fun look(
        pixels: IntArray, raw: IntArray, w: Int, h: Int, px: Float, py: Float, at: Pair<Int, Int>?,
        found: List<Blob>, marks: Marks, talk: Boolean, beams: List<Beam>,
    ): Sight {
        // Found somewhere else, keep looking everywhere until that place is trusted.
        missed = if (at == null) missed + 1 else if (hypot(at.first - px, at.second - py) < 30f) 0 else max(missed, LOST)
        val orbs = marks.orbs
        val gifts = marks.gifts.filter { g ->
            orbs.none { hypot(it.x - g.x, it.y - g.y) < 30f } && !inBeam(raw, w, h, g.x.toInt(), g.y.toInt())
        }
        val ship = marks.ship
        val sorted = (joined(found.mapNotNull { sort(it, w, h) }, h)
            .filter { ship == null || it.kind != Kind.ENEMY || abs(it.x - ship.x) > ship.halfW || abs(it.y - ship.y) > ship.halfH } + listOfNotNull(ship))
            .filter { b -> b.kind == Kind.ENEMY && b.halfW > 14f || gifts.none { hypot(it.x - b.x, it.y - b.y) < 12f } } + gifts
        val hulls = sorted.filter { it.kind == Kind.ENEMY && it.halfW >= 12f }
        val blobs = sorted.mapNotNull { b ->
            when {
                // Red and shiny details of an enemy move with it and are covered by its own outline.
                b.kind != Kind.ENEMY && hulls.any { e -> abs(b.x - e.x) < e.halfW - 2f && abs(b.y - e.y) < e.halfH - 4f } -> null
                // Their bright middle looks like a pickup.
                b.halfW <= ORB && orbs.any { hypot(it.x - b.x, it.y - b.y) < ORB + 8f } -> null
                b.kind == Kind.ITEM && b !in gifts && inStream(b, raw, w, h) -> null
                b.kind == Kind.BULLET -> if (isDust(b, raw, w, h) || isOwnRing(b, raw, w, h) || isPaint(b, raw, w, h) || isCaption(b, raw, w, h) || isPlate(b, raw, w, h)) null else withRocket(b, pixels, w, h)
                else -> b
            }
        } + orbs
        if (at != null) {
            // Parts of the hull look like crystals.
            val others = blobs.filter { it.kind != Kind.ITEM || hypot(it.x - at.first, it.y - at.second) > 18f }
            return Sight(others, at.first.toFloat(), at.second.toFloat(), talk, beams)
        }
        // Fighters without such wingmen can still be found by colours the user has picked.
        val own = found.filter { it.kind == Kind.PLAYER }.maxByOrNull { it.area - hypot(it.x - px, it.y - py) }
        return Sight(blobs, own?.x, own?.y, talk, beams)
    }

    private class Marks(val orbs: List<Blob>, val gifts: List<Blob>, val ship: Blob?)

    /** Both kinds of fighter are tried all the time, as a look that fits one sometimes also fits the other. */
    private fun fighter(pixels: IntArray, raw: IntArray, w: Int, h: Int, px: Float, py: Float, reach: Float?): Pair<Int, Int>? {
        val wings = formation.find(pixels, w, h, px, py, reach)
        // While it is not in use, it must not depend on where the other one believes the fighter to be.
        val nose = dart.find(raw, w, h, px, py, if (teal > 0f && reach != null) reach * 1.5f else null)
        if (dart.score >= 80f) teal = min(SURE, teal + 1f)
        else if (formation.score >= 60f && dart.score < 72f) teal = max(-SURE, teal - 0.3f)
        return if (teal > 0f) nose else wings
    }

    /**
     * Blanks clouds lit by a low sun. They are as beige as some enemies, but also fill the lower half of the
     * picture, where enemies are few.
     */
    private fun withoutSunset(pixels: IntArray, w: Int, h: Int): IntArray {
        var warm = 0
        var all = 0
        for (y in h * 55 / 100 until h * 95 / 100 step 2) for (x in 0 until w step 2) {
            val c = pixels[y * w + x]
            val r = (c shr 16) and 255
            val b = c and 255
            if (isWarm(c) && r >= 150 && r - b >= 25) warm++
            all++
        }
        if (warm * 100 < all * SUNSET) return pixels
        if (clear.size != pixels.size) clear = IntArray(pixels.size)
        for (i in pixels.indices) clear[i] = if (isWarm(pixels[i])) 0 else pixels[i]
        return clear
    }

    private fun isWarm(c: Int): Boolean {
        val r = (c shr 16) and 255
        val g = (c shr 8) and 255
        val b = c and 255
        return b >= 90 && r >= g && g >= b - 4 && r - b in 16..90 && r - g < 45
    }

    /** Large blue bombs: a glowing middle inside a transparent cyan ball, several times the size of a pickup. */
    private fun orbs(pixels: IntArray, w: Int, h: Int): List<Blob> {
        val out = ArrayList<Blob>()
        for (y in h / 10 until h * 95 / 100) for (x in 2 until w - 2) {
            val c = pixels[y * w + x]
            if ((c and 255) < 245 || ((c shr 8) and 255) < 240 || ((c shr 16) and 255) > 205) continue
            if (out.any { hypot(it.x - x, it.y - y) < ORB } ||
                ballAt(pixels, w, h, x, y, 5, true) < 7 || ballAt(pixels, w, h, x, y, 13, false) < 7 ||
                ballAt(pixels, w, h, x, y, 19, false) < 7 || ballAt(pixels, w, h, x, y, 30, false) > 3
            ) continue
            // The middle of the glow, not its upper edge.
            var n = 0
            var sx = 0
            var sy = 0
            for (cy in y..min(h - 1, y + 10)) for (cx in max(0, x - 8)..min(w - 1, x + 8)) {
                val k = pixels[cy * w + cx]
                if ((k and 255) >= 240 && ((k shr 8) and 255) >= 235) {
                    n++
                    sx += cx
                    sy += cy
                }
            }
            if (!inBeam(pixels, w, h, sx / n, sy / n)) out += Blob(Kind.BULLET, sx.toFloat() / n, sy.toFloat() / n, ORB, ORB, 1400)
        }
        return out
    }

    /** Whether it is cyan above and below the ball too, as in the wide beam of our own transformed fighter. */
    private fun inBeam(pixels: IntArray, w: Int, h: Int, x: Int, y: Int): Boolean {
        var n = 0
        var all = 0
        for (side in -1..1 step 2) for (d in 26..40 step 2) for (dx in -4..4 step 4) {
            val cx = x + dx
            val cy = y + side * d
            if (cx !in 0 until w || cy !in 0 until h) continue
            all++
            if (isCyan(pixels[cy * w + cx])) n++
        }
        return n * 3 >= all && n > 0
    }

    /** Whether the cyan goes on above or below something that looks like a crystal: then it is part of that beam. */
    private fun inStream(b: Blob, pixels: IntArray, w: Int, h: Int): Boolean = (-1..1 step 2).any { side ->
        var n = 0
        var all = 0
        for (d in 5..13 step 2) for (dx in -2..2 step 2) {
            val x = b.x.toInt() + dx
            val y = (b.y + side * (b.halfH + d)).toInt()
            if (x !in 0 until w || y !in 0 until h) continue
            all++
            if (isCyan(pixels[y * w + x])) n++
        }
        all > 0 && n * 10 >= all * 7
    }

    private fun isCyan(c: Int): Boolean {
        val b = c and 255
        return b >= 140 && ((c shr 8) and 255) >= 115 && b - ((c shr 16) and 255) >= 60
    }

    /** In how many of 8 directions it is cyan at this distance, outside the picture included. */
    private fun ballAt(pixels: IntArray, w: Int, h: Int, x: Int, y: Int, far: Int, bright: Boolean): Int {
        var n = 0
        for (i in 0 until 8) {
            val qx = x + (far * cos(i * PI / 4)).roundToInt()
            val qy = y + (far * sin(i * PI / 4)).roundToInt()
            if (qx !in 0 until w || qy !in 0 until h) {
                if (far < 30) n++
                continue
            }
            val c = pixels[qy * w + qx]
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val b = c and 255
            if (if (bright) g >= 185 && b >= 215 && r <= 170 else isCyan(c)) n++
        }
        return n
    }

    /**
     * Blanks clouds and white flashes, which look like huge grey enemies. Unlike hulls, they have wide
     * areas without any detail.
     */
    private fun withoutClouds(pixels: IntArray, w: Int, h: Int, sunset: Boolean): IntArray {
        if (clean.size != pixels.size) clean = IntArray(pixels.size)
        pixels.copyInto(clean)
        // Smooth spots mark coarse cells; everything white in or next to a marked cell goes.
        val cols = w / CELL + 3
        val near = BooleanArray(cols * (h / CELL + 3))
        for (y in SMOOTH until h - SMOOTH step 2) for (x in SMOOTH until w - SMOOTH step 2) {
            val i = y * w + x
            val c = pixels[i]
            if (!isWhite(c)) continue
            val g = (c shr 8) and 255
            if (abs(((pixels[i - SMOOTH] shr 8) and 255) - g) > 9 || abs(((pixels[i + SMOOTH] shr 8) and 255) - g) > 9 ||
                abs(((pixels[i - SMOOTH * w] shr 8) and 255) - g) > 9 || abs(((pixels[i + SMOOTH * w] shr 8) and 255) - g) > 9
            ) continue
            val cell = (y / CELL + 1) * cols + x / CELL + 1
            for (cy in -1..1) for (cx in -1..1) near[cell + cy * cols + cx] = true
        }
        for (y in 0 until h) for (x in 0 until w)
            if (near[(y / CELL + 1) * cols + x / CELL + 1] && isWhite(pixels[y * w + x])) clean[y * w + x] = 0
        // Our own pale shots turn lilac in front of beige clouds.
        if (sunset) for (i in clean.indices) {
            val c = clean[i]
            val g = (c shr 8) and 255
            val b = c and 255
            if (b - g >= 8 && classify((c shr 16) and 255, g, b) == Kind.ENEMY) clean[i] = 0
        }
        return clean
    }

    /** Pickups worth fetching: a yellow, green or cyan symbol inside a turning cyan ring. */
    private fun gifts(pixels: IntArray, w: Int, h: Int): List<Blob> {
        val stride = w + 1
        if (ringSum.size != stride * (h + 1)) {
            ringSum = IntArray(stride * (h + 1))
            ring = BooleanArray(w * h)
            scores = ByteArray(w * h)
        }
        for (y in 0 until h) {
            var n = 0
            for (x in 0 until w) {
                val on = isRing(pixels[y * w + x])
                ring[y * w + x] = on
                if (on) n++
                ringSum[(y + 1) * stride + x + 1] = ringSum[y * stride + x + 1] + n
            }
        }
        scores.fill(-1)
        val out = ArrayList<Blob>()
        for (y in h / 10 and -2 until h - RING - 2 step 2) for (x in 4 until w - 4 step 2) {
            if (!isSymbol(pixels[y * w + x]) || ringIn(x, y, RING + 8, w, h) < RING_AREA) continue
            if (out.any { hypot(it.x - x, it.y - y) < RING }) continue
            var best = 0
            var bx = 0
            var by = 0
            for (cy in max(0, y - 8)..min(h - RING - 2, y + 8) step 2) for (cx in max(0, x - 8)..min(w - 1, x + 8) step 2) {
                val i = cy * w + cx
                if (scores[i] < 0) scores[i] = if (ringIn(cx, cy, RING, w, h) < RING_AREA) 0 else ringAt(cx, cy, w, h).toByte()
                if (scores[i] > best) {
                    best = scores[i].toInt()
                    bx = cx
                    by = cy
                }
            }
            if (best < RING_MIN) continue
            // Beams crossing by chance leave the middle empty.
            var full = 0
            for (cy in by - 5..by + 5) for (cx in bx - 5..bx + 5)
                if (cx in 0 until w && cy in 0 until h && isSymbol(pixels[cy * w + cx])) full++
            if (full >= 40) out += Blob(Kind.ITEM, bx.toFloat(), by.toFloat(), 12f, 12f, full)
        }
        return out
    }

    private fun ringIn(x: Int, y: Int, reach: Int, w: Int, h: Int): Int {
        val l = max(0, x - reach)
        val r = min(w, x + reach + 1)
        val t = max(0, y - reach) * (w + 1)
        val b = min(h, y + reach + 1) * (w + 1)
        return ringSum[b + r] - ringSum[b + l] - ringSum[t + r] + ringSum[t + l]
    }

    /** In how many of 24 directions there is a ring around this point; 0 as soon as it cannot be one. */
    private fun ringAt(cx: Int, cy: Int, w: Int, h: Int): Int {
        var n = 0
        for (i in 0 until 24) {
            if (n + 24 - i < RING_MIN) return 0
            for (k in i * 4 until i * 4 + 4) {
                val qx = cx + RING_X[k]
                val qy = cy + RING_Y[k]
                if (qx in 0 until w && qy in 0 until h && ring[qy * w + qx]) {
                    n++
                    break
                }
            }
        }
        return n
    }
    private fun isRing(c: Int): Boolean {
        val r = (c shr 16) and 255
        val b = c and 255
        return b >= 170 && ((c shr 8) and 255) >= 130 && b - r >= 70
    }

    private fun isSymbol(c: Int): Boolean {
        val r = (c shr 16) and 255
        val g = (c shr 8) and 255
        val b = c and 255
        return (r >= 200 && g >= 120 && b <= 90) || (g >= 110 && g - r >= 50 && g - b >= 50) || (r <= 60 && g >= 190 && b >= 190)
    }

    private fun isWhite(c: Int): Boolean {
        val r = (c shr 16) and 255
        val g = (c shr 8) and 255
        val b = c and 255
        return minOf(r, g, b) >= 135 && maxOf(r, g, b) - minOf(r, g, b) <= 45
    }

    /** Bosses fall into many pieces, by colour and by the flashes of hits; joins what touches. */
    private fun joined(blobs: List<Blob>, h: Int): List<Blob> {
        val (pieces, others) = blobs.partition { it.kind == Kind.ENEMY && it.y < h * 0.55f }
        val out = ArrayList<Blob>()
        for (piece in pieces) {
            var b = piece
            while (true) {
                val near = out.firstOrNull {
                    abs(it.x - b.x) <= it.halfW + b.halfW + 5f && abs(it.y - b.y) <= it.halfH + b.halfH + 5f &&
                        max(it.x + it.halfW, b.x + b.halfW) - min(it.x - it.halfW, b.x - b.halfW) <= HULL &&
                        max(it.y + it.halfH, b.y + b.halfH) - min(it.y - it.halfH, b.y - b.halfH) <= HULL
                } ?: break
                out.remove(near)
                val l = min(near.x - near.halfW, b.x - b.halfW)
                val r = max(near.x + near.halfW, b.x + b.halfW)
                val t = min(near.y - near.halfH, b.y - b.halfH)
                val d = max(near.y + near.halfH, b.y + b.halfH)
                b = Blob(Kind.ENEMY, (l + r) / 2, (t + d) / 2, (r - l) / 2, (d - t) / 2, near.area + b.area)
            }
            out += b
        }
        return out + others
    }

    /**
     * Our own missiles are silver with two crimson rings and a green flame. A video washes the thin rings out, but
     * on the screen itself they are as red as hostile shots, and there are always some right in front of us.
     */
    internal fun isOwnRing(b: Blob, pixels: IntArray, w: Int, h: Int): Boolean {
        if (b.part || b.halfW > RING_SIZE || b.halfH > RING_SIZE) return false
        val x = b.x.toInt()
        val y = b.y.toInt()
        var silver = 0
        var green = 0
        var cold = 0
        var red = 0
        for (cy in max(0, y - FLAME)..min(h - 1, y + FLAME)) for (cx in max(0, x - FLAME)..min(w - 1, x + FLAME)) {
            val c = pixels[cy * w + cx]
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val v = c and 255
            if (g >= 120 && g - r >= 45 && g - v >= 60) green++
            if (abs(cx - x) > b.halfW + 3f || abs(cy - y) > b.halfH + 3f) continue
            if (minOf(r, g, v) >= 105 && maxOf(r, g, v) - minOf(r, g, v) <= 50) silver++
            if (classify(r, g, v) == Kind.BULLET) {
                red++
                if (v >= g - 12) cold++
            }
        }
        // Hostile shots are orange, or have nothing silver next to them.
        return silver >= 4 && cold * 2 > red && (green >= 6 || silver >= 9)
    }

    /** Shaded edges of an enemy that flashes salmon are redder than the rest of it, but much duller than shots. */
    internal fun isPaint(b: Blob, pixels: IntArray, w: Int, h: Int): Boolean {
        if (b.part || b.halfW > 12f || b.halfH > 12f) return false
        var salmon = 0
        var all = 0
        for (y in max(0, (b.y - b.halfH).toInt() - 5)..min(h - 1, (b.y + b.halfH).toInt() + 5))
            for (x in max(0, (b.x - b.halfW).toInt() - 5)..min(w - 1, (b.x + b.halfW).toInt() + 5)) {
                val c = pixels[y * w + x]
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val v = c and 255
                all++
                if (r >= 130 && g in 60..135 && r - g in 45..125 && abs(g - v) <= 24) salmon++
                if (abs(x - b.x) <= b.halfW + 1f && abs(y - b.y) <= b.halfH + 1f && r >= 200 && (g - v >= 35 || g <= 60 || g >= 190)) return false
            }
        return salmon * 100 >= all * 18
    }

    /**
     * Lit windows of a city, rings and sparks: a few thin spots close to each other. Every shot is solid somewhere.
     * Videos wash such small spots out, while the screen itself shows them in full colour.
     */
    internal fun isDust(b: Blob, pixels: IntArray, w: Int, h: Int): Boolean {
        val x0 = max(1, (b.x - b.halfW).toInt())
        val x1 = min(w - 2, (b.x + b.halfW).toInt())
        val y0 = max(1, (b.y - b.halfH).toInt())
        val y1 = min(h - 2, (b.y + b.halfH).toInt())
        for (y in y0..y1) for (x in x0..x1) {
            if (!isWarmShot(pixels[y * w + x])) continue
            var n = 0
            for (cy in y - 1..y + 1) for (cx in x - 1..x + 1) if (isWarmShot(pixels[cy * w + cx])) n++
            if (n >= SOLID) return false
        }
        return true
    }

    /** Any colour of a hostile shot, from its red edge to its nearly white middle. */
    private fun isWarmShot(c: Int): Boolean {
        val r = (c shr 16) and 255
        val g = (c shr 8) and 255
        val b = c and 255
        return classify(r, g, b) == Kind.BULLET || r >= 215 && r - b >= 25 && r >= g || r >= 245 && g >= 150 ||
            r >= 130 && r - g >= 45 && b >= g + 10 && b <= r // Pink ones.
    }

    /** A boss that is red all over, and so has the colour of shots rather than that of other enemies. */
    internal fun redShip(pixels: IntArray, w: Int, h: Int): Blob? {
        val columns = w / TILE
        val rows = h / 2 / TILE
        val hot = BooleanArray(columns * rows)
        val red = BooleanArray(columns * rows) { i ->
            var n = 0
            var bright = 0
            for (y in 1 until TILE step 2) for (x in 1 until TILE step 2) {
                val c = pixels[(i / columns * TILE + y) * w + i % columns * TILE + x]
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                if (r >= 80 && g * 10 <= r * 4 && (c and 255) * 10 <= r * 4) n++
                if (r >= 235 && g >= 110) bright++
            }
            hot[i] = bright >= 2
            n >= TILE * TILE / 4 * 30 / 100
        }
        var best: Blob? = null
        val queue = IntArray(red.size)
        for (first in red.indices) {
            if (!red[first]) continue
            red[first] = false
            queue[0] = first
            var size = 1
            var k = 0
            var fire = 0
            var left = columns
            var right = 0
            var top = rows
            var low = 0
            while (k < size) {
                val x = queue[k] % columns
                val y = queue[k] / columns
                if (hot[queue[k++]]) fire++
                left = min(left, x)
                right = max(right, x)
                top = min(top, y)
                low = max(low, y)
                // Across gaps, as our own shots cover parts of it.
                for (cy in max(0, y - 1)..min(rows - 1, y + 1)) for (cx in max(0, x - 3)..min(columns - 1, x + 3)) {
                    val j = cy * columns + cx
                    if (!red[j]) continue
                    red[j] = false
                    queue[size++] = j
                }
            }
            val halfW = (right - left + 1) * TILE / 2f
            val halfH = (low - top + 1) * TILE / 2f
            // The warning before a boss is red too, but as wide as the screen.
            if (size < 30 || fire * 3 > size || halfW !in 35f..w * 0.3f || halfH !in 22f..h * 0.16f || size <= (best?.area ?: 0) / (TILE * TILE)) continue
            // Shots in a fan leave more room between them.
            if (size * 100 < (right - left + 1) * (low - top + 1) * 38) continue
            best = Blob(Kind.ENEMY, left * TILE + halfW, top * TILE + halfH, halfW, halfH, size * TILE * TILE)
        }
        return best
    }

    /** Parts of a big red ship: plain red all over, where every shot has a bright middle. */
    internal fun isPlate(b: Blob, pixels: IntArray, w: Int, h: Int): Boolean {
        if (b.y > h * 0.5f) return false
        for (y in max(0, (b.y - b.halfH).toInt())..min(h - 1, (b.y + b.halfH).toInt()))
            for (x in max(0, (b.x - b.halfW).toInt())..min(w - 1, (b.x + b.halfW).toInt())) {
                val c = pixels[y * w + x]
                if ((c shr 16) and 255 >= 235 && (c shr 8) and 255 >= 110) return false
            }
        var red = 0
        var all = 0
        for (y in max(0, b.y.toInt() - PLATE)..min(h - 1, b.y.toInt() + PLATE) step 2)
            for (x in max(0, b.x.toInt() - PLATE)..min(w - 1, b.x.toInt() + PLATE) step 2) {
                val c = pixels[y * w + x]
                val r = (c shr 16) and 255
                all++
                if (r >= 90 && (c shr 8) and 255 <= r / 3 && c and 255 <= r / 3) red++
            }
        return red * 100 >= all * 33
    }

    /** The edges of golden captions, such as the multiplier where an enemy blew up, and of the signs in pickups. */
    internal fun isCaption(b: Blob, pixels: IntArray, w: Int, h: Int): Boolean {
        if (b.part || b.halfW > 12f || b.halfH > 9f) return false
        var gold = 0
        for (y in max(0, b.y.toInt() - 8)..min(h - 1, b.y.toInt() + 8)) for (x in max(0, b.x.toInt() - 8)..min(w - 1, b.x.toInt() + 8)) {
            val c = pixels[y * w + x]
            if ((c shr 16) and 255 >= 225 && (c shr 8) and 255 in 140..215 && c and 255 <= 75) gold++
        }
        return gold >= 32
    }

    /** Falling rockets are black with a flame on top; only the flame has a colour of its own. */
    private fun withRocket(b: Blob, pixels: IntArray, w: Int, h: Int): Blob {
        val top = (b.y + b.halfH).toInt() + 2
        val x = b.x.toInt()
        if (x < 2 || x >= w - 2 || top + ROCKET >= h) return b
        var dark = 0
        for (y in top until top + ROCKET) for (cx in x - 1..x + 1) {
            val c = pixels[y * w + cx]
            val high = maxOf((c shr 16) and 255, (c shr 8) and 255, c and 255)
            val low = minOf((c shr 16) and 255, (c shr 8) and 255, c and 255)
            if (high < 75 && high - low <= 16) dark++
        }
        if (dark < ROCKET * 3 * 8 / 10) return b
        val half = ROCKET / 2f + 1f
        return b.copy(y = b.y + half, halfH = b.halfH + half)
    }

    /** Corrects or drops blobs by position and shape. */
    private fun sort(b: Blob, w: Int, h: Int): Blob? {
        // Score and boss bars at the top, navigation bar at the bottom, skill buttons in the corner.
        if (b.y < h * 0.08f || b.y > h * 0.97f) return null
        if (b.kind != Kind.BULLET && isButton(b.x, b.y, w, h)) return null
        return when (b.kind) {
            // Wide red things are damaged enemies, but the missiles of bosses are wide too, and longer still.
            Kind.BULLET -> if (!b.part && b.halfW > 7f && (b.halfW > 12f || b.halfH < b.halfW * 1.2f)) b.copy(kind = Kind.ENEMY) else b
            Kind.ENEMY -> b.takeIf { it.halfW >= 7f && it.halfH >= 6f && it.area >= 40 && it.area > 0.5f * it.halfW * it.halfH }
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
        private const val SMOOTH = 3
        private const val SURE = 6f

        /** Largest size of an enemy. */
        private const val HULL = 170f
        private const val CELL = 6

        /** Share of beige in the lower half, in percent, that only clouds reach. */
        private const val SUNSET = 8

        /** Radius of a blue bomb. */
        private const val ORB = 21f
        private const val ROCKET = 18

        /** Largest half size of the red rings on our own missiles, and how far from them their flame can be. */
        private const val RING_SIZE = 7f
        private const val FLAME = 17
        private const val PLATE = 14
        private const val TILE = 8
        private const val SOLID = 7
        private const val RING = 14
        private const val RING_MIN = 15
        private const val RING_AREA = 50
        private val RING_X = IntArray(96) { ((RING - 3 + it % 4) * cos(it / 4 * PI / 12)).roundToInt() }
        private val RING_Y = IntArray(96) { ((RING - 3 + it % 4) * sin(it / 4 * PI / 12)).roundToInt() }

        fun classify(r: Int, g: Int, b: Int): Kind {
            val high = maxOf(r, g, b)
            val low = minOf(r, g, b)
            return when {
                // Large enemies are beige and flash salmon red when hit; shots are a purer red or orange.
                r >= 130 && g in 60..135 && r - g in 45..125 && abs(g - b) <= 24 -> Kind.ENEMY
                low >= 105 && r >= g && g >= b && high - low in 25..75 && high >= 150 -> Kind.ENEMY
                r >= 110 && r - g >= 60 && r - b >= 60 && abs(g - b) <= 110 && g <= 170 -> Kind.BULLET
                b >= 200 && g >= 205 && r in 80..200 && b - r >= 30 && abs(g - b) <= 40 -> Kind.ITEM
                g >= 170 && g - r >= 70 && b >= 80 && g - b >= 20 -> Kind.ITEM
                // Pipes and bolts of the fortress below are as bright, but lilac.
                low >= 150 && high - low <= 45 && !(b - g >= 8 && r > g) -> Kind.ENEMY
                else -> Kind.BACKGROUND
            }
        }
    }
}