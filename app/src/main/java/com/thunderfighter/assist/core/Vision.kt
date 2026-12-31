package com.thunderfighter.assist.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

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
)

data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun contains(x: Int, y: Int) = x in left until right && y in top until bottom
}

/** Finds connected same-kind regions in a downscaled frame. Not thread safe. */
class Vision(private val palette: Palette, private val gaps: IntArray = NO_GAPS) {
    private var labels = ByteArray(0)
    private var stack = IntArray(0)

    fun detect(pixels: IntArray, w: Int, h: Int, ignore: Box? = null): List<Blob> {
        val n = w * h
        if (labels.size != n) {
            labels = ByteArray(n)
            stack = IntArray(n)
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
            if (blob.area >= MIN_AREA[blob.kind.ordinal]) out += blob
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
            area++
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

    private companion object {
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
}

/** Links blobs between frames so that each object gets a velocity. */
class Tracker {
    val tracks = ArrayList<Track>()

    private class Pair(val track: Track, val blob: Blob, val distance: Float)

    fun update(blobs: List<Blob>, dt: Float) {
        for (t in tracks) {
            t.x += t.vx * dt
            t.y += t.vy * dt
        }
        val pairs = ArrayList<Pair>()
        for (t in tracks) {
            val gate = if (t.age == 0) 4f + NEW_SPEED * dt else 6f + 120f * dt
            for (b in blobs) {
                if (b.kind != t.kind) continue
                val dx = abs(b.x - t.x)
                val dy = abs(b.y - t.y)
                if (dx <= gate && dy <= gate) pairs += Pair(t, b, dx * dx + dy * dy)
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
            val gain = if (t.kind == Kind.BULLET) max(0.12f, 1f / (t.age + 1)) else if (t.age == 0) 1f else 0.25f
            if (dt > 0f) {
                t.vx += gain * (p.blob.x - t.x) / dt
                t.vy += gain * (p.blob.y - t.y) / dt
            }
            t.x = p.blob.x
            t.y = p.blob.y
            t.halfW = p.blob.halfW
            t.halfH = p.blob.halfH
            t.age++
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
            if (t !in usedTracks && (t.age == 0 || ++t.misses > 2)) it.remove()
        }
        val known = usedTracks.filter { it.age >= 2 }
        for (b in blobs) if (b !in usedBlobs) tracks += Track(b.kind, b.x, b.y, b.halfW, b.halfH).also { t ->
            // Most likely part of the same salvo, or of the same object seen in pieces.
            val like = known.filter { it.kind == t.kind && hypot(it.x - t.x, it.y - t.y) < 45f }
                .minByOrNull { hypot(it.x - t.x, it.y - t.y) }
            if (like != null) {
                t.vx = like.vx
                t.vy = like.vy
                t.age = 1
            }
        }
    }

    private companion object {
        const val NEW_SPEED = 400f
    }
}
