package com.thunderfighter.assist.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class Kind(val label: String) {
    BACKGROUND("背景"),
    PLAYER("我的戰機"),
    BULLET("敵方子彈"),
    ENEMY("敵機"),
    ITEM("道具"),
}

data class Sample(val kind: Kind, val rgb: Int)

/**
 * Maps every colour to the kind of its nearest sample. Colours without a close sample
 * fall back to [base], or to background.
 */
class Palette(
    val samples: List<Sample>, tolerance: Int,
    base: (r: Int, g: Int, b: Int) -> Kind = { _, _, _ -> Kind.BACKGROUND },
) {
    private val lut = ByteArray(32768)

    init {
        val limit = tolerance * tolerance
        for (i in lut.indices) {
            val r = ((i shr 10) and 31) * 255 / 31
            val g = ((i shr 5) and 31) * 255 / 31
            val b = (i and 31) * 255 / 31
            var best = limit + 1
            var kind = base(r, g, b)
            for (s in samples) {
                val dr = r - ((s.rgb shr 16) and 255)
                val dg = g - ((s.rgb shr 8) and 255)
                val db = b - (s.rgb and 255)
                val d = dr * dr + dg * dg + db * db
                if (d < best) {
                    best = d
                    kind = s.kind
                }
            }
            lut[i] = kind.ordinal.toByte()
        }
    }

    fun has(kind: Kind) = samples.any { it.kind == kind }

    fun classify(argb: Int): Int =
        lut[((argb shr 9) and 0x7C00) or ((argb shr 6) and 0x3E0) or ((argb shr 3) and 0x1F)].toInt()
}

data class Blob(
    val kind: Kind, val x: Float, val y: Float,
    val halfW: Float, val halfH: Float, val area: Int,
    /** A piece of something long, such as a beam. */
    val part: Boolean = false,
    /** Which beam it is a piece of, if so. */
    val reach: Reach? = null,
)

/** A piece of a beam: [dx]/[dy] is a step of length 1 down along it, [beam] the same for all its pieces. */
class Reach(val dx: Float, val dy: Float, val beam: Int, val tip: Boolean)

data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun contains(x: Int, y: Int) = x in left until right && y in top until bottom
}

/** Finds connected same-kind regions in a downscaled frame. Not thread safe. */
class Vision(private val palette: Palette, private val gaps: IntArray = NO_GAPS) {
    private var labels = ByteArray(0)
    private var stack = IntArray(0)
    private var members = IntArray(0)

    fun detect(pixels: IntArray, w: Int, h: Int, ignore: Box? = null): List<Blob> {
        val n = w * h
        if (labels.size != n) {
            labels = ByteArray(n)
            stack = IntArray(n)
            members = IntArray(n)
        }
        for (i in 0 until n) labels[i] = palette.classify(pixels[i]).toByte()
        if (ignore != null) {
            for (y in ignore.top.coerceIn(0, h) until ignore.bottom.coerceIn(0, h))
                for (x in ignore.left.coerceIn(0, w) until ignore.right.coerceIn(0, w))
                    labels[y * w + x] = 0
        }
        val out = ArrayList<Blob>()
        for (i in 0 until n) if (labels[i].toInt() != 0) {
            val blob = fill(i, w, h)
            if (blob.area < MIN_AREA[blob.kind.ordinal]) continue
            // Long ones, and fans of shots that touch where they start; damaged enemies are solid.
            if (blob.kind == Kind.BULLET && (
                    blob.halfH >= LONG && blob.halfW <= WIDE && blob.halfH > blob.halfW * 1.6f ||
                        blob.halfH >= FLAT && blob.halfW > 12f && blob.area < SPARSE * 4f * blob.halfW * blob.halfH
                    )
            ) slice(blob, w, out)
            else out += blob
        }
        return out
    }

    private fun fill(start: Int, w: Int, h: Int): Blob {
        val label = labels[start]
        var top = 0
        stack[top++] = start
        labels[start] = 0
        var minX = w
        var maxX = 0
        var minY = h
        var maxY = 0
        var area = 0
        val gap = gaps[label.toInt()]
        while (top > 0) {
            val p = stack[--top]
            val x = p % w
            val y = p / w
            members[area++] = p
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            for (ny in maxOf(0, y - gap)..minOf(h - 1, y + gap))
                for (nx in maxOf(0, x - gap)..minOf(w - 1, x + gap)) {
                    val q = ny * w + nx
                    if (labels[q] == label) {
                        labels[q] = 0
                        stack[top++] = q
                    }
                }
        }
        return Blob(
            Kind.entries[label.toInt()],
            (minX + maxX + 1) / 2f, (minY + maxY + 1) / 2f,
            (maxX - minX + 1) / 2f, (maxY - minY + 1) / 2f, area,
        )
    }

    /** Beams bend and lean, so one box around them would cover much free space, or hide what is between two. */
    private fun slice(b: Blob, w: Int, out: ArrayList<Blob>) {
        val left = (b.x - b.halfW).toInt()
        val bottom = (b.y + b.halfH).toInt() - 1
        val count = (b.halfH * 2).toInt() / SLICE + 1
        val cols = (b.halfW * 2).toInt() + 1
        // Counted from the lower end, so that the slices of an advancing beam advance with it.
        val used = IntArray(count * cols)
        for (i in 0 until b.area) used[(bottom - members[i] / w) / SLICE * cols + members[i] % w - left]++
        val rows = ArrayList<List<Piece>>()
        for (k in 0 until count) {
            val row = ArrayList<Piece>()
            var x = 0
            while (x < cols) {
                if (used[k * cols + x] == 0) {
                    x++
                    continue
                }
                val from = x
                var to = x
                var area = 0
                while (x < cols && x - to <= 3) {
                    if (used[k * cols + x] > 0) {
                        to = x
                        area += used[k * cols + x]
                    }
                    x++
                }
                if (area >= 6) row += Piece(left + (from + to + 1) / 2f, (to - from + 1) / 2f, area)
            }
            rows += row
        }
        // Which piece goes on in which one above it.
        for (k in 0 until count - 1) for (p in rows[k]) {
            p.above = rows[k + 1].minByOrNull { abs(it.x - p.x) }?.takeIf { abs(it.x - p.x) < it.halfW + p.halfW + 4f }
            p.above?.tip = false
        }
        for (k in 0 until count) for (p in rows[k]) {
            if (p.beam == 0) p.beam = ++beams
            p.above?.let { if (it.beam == 0) it.beam = p.beam }
            var up = p
            var steps = 0
            while (steps < 3) {
                up = up.above ?: break
                steps++
            }
            // The uppermost ones go the same way as those below them.
            if (steps == 3 || steps > 0 && p.tip) {
                val dx = p.x - up.x
                val dy = steps * SLICE.toFloat()
                val length = hypot(dx, dy)
                p.dx = dx / length
                p.dy = dy / length
            }
            p.above?.let {
                it.dx = p.dx
                it.dy = p.dy
            }
            val half = SLICE / 2f
            out += Blob(
                b.kind, p.x, bottom + 1 - k * SLICE - half, p.halfW, half, p.area, true,
                if (b.halfH > b.halfW * 0.6f) Reach(p.dx, p.dy, p.beam, p.tip) else null,
            )
        }
    }

    private class Piece(val x: Float, val halfW: Float, val area: Int) {
        var above: Piece? = null
        var tip = true
        var beam = 0
        var dx = 0f
        var dy = 1f
    }

    private var beams = 0

    private companion object {
        const val LONG = 18f
        const val FLAT = 10f
        const val WIDE = 30f
        const val SLICE = 16
        const val SPARSE = 0.28f

        // Indexed by Kind.ordinal, in pixels of the downscaled frame.
        val MIN_AREA = intArrayOf(0, 12, 3, 30, 8)

        // How far apart pixels of one object may be; 1 means touching.
        val NO_GAPS = intArrayOf(1, 1, 1, 1, 1)
    }
}

class Track(
    val kind: Kind, var x: Float, var y: Float,
    var halfW: Float, var halfH: Float,
) {
    var vx = 0f
    var vy = 0f
    var age = 0
    var misses = 0

    /** First seen on top of our own fighter, so it is a shot, a flash or a caption of ours. */
    var ours = false

    /** Not looked at yet by [Brain]. */
    var fresh = true

    /** Seconds this object has stayed in one place. */
    var still = 0f
    var anchorX = x
    var anchorY = y

    /** Set while it is a piece of a beam; [tip] for its lower end. */
    var reach: Reach? = null
    var tip = false

    /** In how many seconds it begins to exist, for what is only announced so far. */
    var from = 0f

    /** How much being touched by it matters now; less while it is only announced. */
    var heat = 1f
}

/** Links blobs between frames so that each object gets a velocity. */
class Tracker {
    val tracks = ArrayList<Track>()

    private class Pair(val track: Track, val blob: Blob, val distance: Float)

    fun update(blobs: List<Blob>, dt: Float) {
        val sources = blobs.filter { it.kind == Kind.ENEMY && it.halfW >= 10f }
        for (t in tracks) {
            t.x += t.vx * dt
            t.y += t.vy * dt
        }
        val pairs = ArrayList<Pair>()
        for (t in tracks) {
            val gate = if (t.age == 0) 4f + NEW_SPEED * dt else 6f + 120f * dt
            for (b in blobs) {
                if (b.kind != t.kind || (t.reach == null) != (b.reach == null) || t.tip != (b.reach?.tip == true)) continue
                val dx = abs(b.x - t.x)
                val dy = abs(b.y - t.y)
                // Large enemies flash and lose pieces, which moves their middle, but they stay the same size roughly.
                val slack = if (t.kind == Kind.ENEMY) 0.5f else 0f
                if (dx > gate + slack * min(t.halfW, 60f) || dy > gate + slack * min(t.halfH, 60f)) continue
                val dw = (b.halfW - t.halfW) * slack
                val dh = (b.halfH - t.halfH) * slack
                pairs += Pair(t, b, dx * dx + dy * dy + dw * dw + dh * dh)
            }
        }
        pairs.sortBy { it.distance }
        val usedTracks = HashSet<Track>()
        val usedBlobs = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Blob, Boolean>())
        for (p in pairs) {
            if (p.track in usedTracks || p.blob in usedBlobs) continue
            usedTracks += p.track
            usedBlobs += p.blob
            val t = p.track
            // x/y already hold the prediction, so the residual corrects the velocity.
            val gain = if (t.kind == Kind.BULLET) max(0.12f, 1f / (t.age + 1)) else if (t.age == 0) 1f else if (t.halfW >= 18f) 0.1f else 0.25f
            if (dt > 0f) {
                t.vx += gain * (p.blob.x - t.x) / dt
                t.vy += gain * (p.blob.y - t.y) / dt
            }
            t.x = p.blob.x
            t.y = p.blob.y
            t.halfW = p.blob.halfW
            t.halfH = p.blob.halfH
            t.age++
            t.reach = p.blob.reach
            if (abs(t.x - t.anchorX) < 3f && abs(t.y - t.anchorY) < 3f) {
                t.still += dt
            } else {
                t.still = 0f
                t.anchorX = t.x
                t.anchorY = t.y
            }
            t.misses = 0
        }
        val it = tracks.iterator()
        while (it.hasNext()) {
            val t = it.next()
            // Shots keep coming while our own beams cover them.
            val patience = if (t.kind == Kind.BULLET && t.age >= 4) 5 else 2
            if (t !in usedTracks && (t.age == 0 || ++t.misses > patience)) it.remove()
        }
        val known = usedTracks.filter { it.age >= 2 }
        for (b in blobs) if (b !in usedBlobs) tracks += Track(b.kind, b.x, b.y, b.halfW, b.halfH).also { t ->
            // Most likely part of the same salvo, or of the same object seen in pieces.
            val like = known.filter { it.kind == t.kind && (it.reach == null) == (b.reach == null) && hypot(it.x - t.x, it.y - t.y) < 45f }
                .minByOrNull { hypot(it.x - t.x, it.y - t.y) }
            if (like != null) {
                t.vx = like.vx
                t.vy = like.vy
                t.age = 1
            }
            t.reach = b.reach
            t.tip = b.reach?.tip == true
        }
        aimBeams(sources)
    }

    /**
     * Beams look the same all along, so their pieces seem to stand still or even to go back. They all go where the
     * beam points, as fast as its tip.
     */
    private fun aimBeams(sources: List<Blob>) {
        val beams = HashMap<Int, ArrayList<Track>>()
        for (t in tracks) if (t.misses == 0) t.reach?.let { beams.getOrPut(it.beam) { ArrayList() } += t }
        for (beam in beams.values) {
            val tip = beam.firstOrNull { it.tip }
            val r = tip?.reach
            var speed = 0f
            if (tip != null && r != null && tip.age >= 3) speed = tip.vx * r.dx + tip.vy * r.dy
            // Once the tip has left the picture, its lower end only seems to stand still.
            if (speed in 90f..700f) pace += (speed - pace) * 0.1f else speed = pace
            val muzzle = beam.minByOrNull { it.y }!!
            val top = muzzle.y
            val low = beam.maxOf { it.y }
            val x = beam.sumOf { it.x.toDouble() }.toFloat() / beam.size
            // Some are fired upwards: those begin at an enemy below them.
            val from = sources.minByOrNull { hypot(it.x - x, it.y - (top + low) / 2) }
            if (from != null && from.y > low - 8f && from.y - low < from.halfH + 40f) speed = -speed
            for (t in beam) {
                val q = t.reach ?: continue
                // Walls of shots from a gun that sways are bent, yet every shot in them flies straight away from it.
                val dx = t.x - muzzle.x
                val dy = t.y - muzzle.y
                val far = hypot(dx, dy)
                t.vx = (if (far > 48f) dx / far else q.dx) * speed
                t.vy = (if (far > 48f) dy / far else q.dy) * speed
                t.still = 0f
            }
        }
    }

    /** How fast beams are, learned from those whose tip can be seen. */
    private var pace = 280f

    private companion object {
        const val NEW_SPEED = 400f
    }
}
