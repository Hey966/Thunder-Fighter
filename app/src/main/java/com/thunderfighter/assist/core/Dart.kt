package com.thunderfighter.assist.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the dark teal fighter with a thin blue nose, a golden cockpit and an orange flame. It is too dark
 * for [Formation], and its purple shots look like the flames of wingmen, but its middle never changes.
 */
class Dart {
    /** Quality of the last match; 100 is perfect. */
    var score = 0f
        private set

    /** Searches within [reach] of ([px], [py]), or everywhere, but then only for a clear match, without it. */
    fun find(pixels: IntArray, w: Int, h: Int, px: Float, py: Float, reach: Float?): Pair<Int, Int>? {
        var best = 0f
        var bx = 0
        var by = 0
        val r = reach?.toInt() ?: max(w, h)
        // What is below the picture of the game is black.
        val end = h * 97 / 100
        for (y in max(h / 6, py.toInt() - r)..min(end, py.toInt() + r)) for (x in max(6, px.toInt() - r)..min(w - 7, px.toInt() + r)) {
            if (!isGold(pixels[y * w + x]) || !isGold(pixels[(y - 2) * w + x])) continue
            val far = if (reach == null) 0f else hypot(x - px, y + MIDDLE - py)
            if (reach != null && far > reach) continue
            val s = rate(pixels, w, end, x, y) - 0.15f * far
            if (s > best) {
                best = s
                bx = x
                by = y
            }
        }
        score = best
        return if (best < (if (reach == null) CLEAR else ACCEPT)) null else bx to min(h - 1, by + MIDDLE)
    }

    private fun rate(pixels: IntArray, w: Int, end: Int, x: Int, y: Int): Float {
        var nose = 0
        for (cy in y - 20..y - 9) if ((-1..1).any { isNose(pixels[cy * w + x + it]) }) nose++
        if (nose < 6) return 0f
        var gold = 0
        var all = 0
        for (cy in y - 5..min(end, y + 3)) for (cx in x - 1..x + 1) {
            all++
            if (isGold(pixels[cy * w + cx])) gold++
        }
        // The dark frame around the cockpit, on both sides.
        var frame = 0
        var room = 0
        var dark = 0
        for (cy in y - 4..min(end, y + 12)) for (d in 4..9) for (side in -1..1 step 2) {
            val cx = x + side * d
            if (cx !in 0 until w) continue
            room++
            val c = pixels[cy * w + cx]
            if (isFrame(c)) frame++
            if (max((c shr 16) and 255, max((c shr 8) and 255, c and 255)) < 75) dark++
        }
        // Everything else with a golden middle below something blue, such as the other fighter, is bright all over.
        if (dark * 100 < room * 18) return 0f
        var fire = 0
        var below = 0
        for (cy in y + 22..y + 30) {
            if (cy > end) break
            below++
            if ((-1..1).any { isFire(pixels[cy * w + x + it]) }) fire++
        }
        val parts = nose / 12f * 35f + gold.toFloat() / all * 25f + frame.toFloat() / max(1, room) * 20f
        return if (below < 4) parts / 0.8f else parts + 20f * fire / below
    }

    private companion object {
        /** From the cockpit down to the middle of the hull. */
        const val MIDDLE = 4
        const val ACCEPT = 55f
        const val CLEAR = 68f

        fun isGold(c: Int): Boolean {
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            return r >= 150 && g >= 110 && r - (c and 255) >= 20 && r - g <= 90
        }

        fun isNose(c: Int): Boolean {
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val b = c and 255
            return b >= 75 && b - r >= 35 && g - r >= 15 && abs(b - g) <= 90
        }

        fun isFrame(c: Int): Boolean {
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val b = c and 255
            return max(r, max(g, b)) < 75 || b - r >= 15 && g - r >= 10 && r < 140
        }

        fun isFire(c: Int): Boolean {
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            return r >= 120 && g >= 60 && r - (c and 255) >= 60 && r > g
        }
    }
}