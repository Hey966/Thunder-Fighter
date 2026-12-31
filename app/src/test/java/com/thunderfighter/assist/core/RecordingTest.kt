package com.thunderfighter.assist.core

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Replays a private recording, to see what the game eyes make of it. Skipped unless THUNDER_FRAMES names a
 * folder of f_<seconds>.png frames, 240 pixels wide. A travel.csv of seconds,x,y tells where the finger had
 * dragged by then, as shown below the picture; the fighter must follow it, which tells whether it was found.
 */
class RecordingTest {
    @Test
    fun replay() {
        val dir = System.getenv("THUNDER_FRAMES").orEmpty()
        assumeTrue(dir.isNotEmpty())
        val files = File(dir).listFiles { f -> f.name.startsWith("f_") }!!.sortedBy { it.name }
        fun time(f: File) = f.nameWithoutExtension.drop(2).toDouble()
        fun load(f: File) = ImageIO.read(f).let { it.getRGB(0, 0, it.width, it.height, null, 0, it.width) to it }
        val image = load(files.first()).second
        val w = image.width
        val h = image.height
        val eyes = GameEyes(emptyList(), 45)
        val brain = Brain(eyes, Options())
        val shots = System.getenv("THUNDER_SHOTS").orEmpty().split(",").filter { it.isNotEmpty() }.map { it.toDouble() }
        val perRow = 8
        val sheet = BufferedImage(w * perRow, h * maxOf(1, (shots.size + perRow - 1) / perRow), BufferedImage.TYPE_INT_RGB)
        val travel = File(dir, "travel.csv").takeIf { it.exists() }?.readLines().orEmpty()
            .map { line -> line.split(",").map { it.toFloat() } }
        fun dragged(t: Double): FloatArray {
            val b = travel.firstOrNull { it[0] >= t } ?: travel.lastOrNull() ?: return floatArrayOf(0f, 0f)
            val a = travel.lastOrNull { it[0] <= t } ?: b
            val f = if (b[0] > a[0]) (t.toFloat() - a[0]) / (b[0] - a[0]) else 0f
            return floatArrayOf(a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f)
        }
        val ghost = Ghost(w, h)
        var seen = 0
        var work = 0L
        var shot = 0
        val log = File(dir, "replay.csv").printWriter()
        log.println("t,seen,match,x,y,bullets,enemies,items,dx,dy,dragX,dragY")
        for (f in files) {
            val (px, img) = load(f)
            val drag = dragged(time(f))
            val began = System.nanoTime()
            val d = brain.onFrame(px, w, h, time(f), drag[0], drag[1])
            work += System.nanoTime() - began
            if (d.playerSeen) seen++
            ghost.fly(time(f), brain.tracks, d.playerX, d.playerY)
            log.println("${time(f)},${d.playerSeen},${eyes.match},${d.playerX},${d.playerY},${d.bullets},${d.enemies},${d.items},${d.dx},${d.dy},${drag[0]},${drag[1]}")
            if (shot < shots.size && time(f) >= shots[shot]) {
                val g = img.createGraphics()
                for (t in brain.tracks) {
                    g.color = if (t.ours) Color.GRAY else when (t.kind) {
                        Kind.BULLET -> Color.RED
                        Kind.ENEMY -> Color.YELLOW
                        else -> Color.GREEN
                    }
                    g.drawRect((t.x - t.halfW).toInt() - 2, (t.y - t.halfH).toInt() - 2, (t.halfW * 2).toInt() + 3, (t.halfH * 2).toInt() + 3)
                    g.drawLine(t.x.toInt(), t.y.toInt(), (t.x + t.vx * 0.3f).toInt(), (t.y + t.vy * 0.3f).toInt())
                }
                g.color = if (d.playerSeen) Color.CYAN else Color.MAGENTA
                g.drawOval(d.playerX.toInt() - 13, d.playerY.toInt() - 13, 26, 26)
                g.drawLine(d.playerX.toInt(), d.playerY.toInt(), (d.playerX + d.dx).toInt(), (d.playerY + d.dy).toInt())
                g.drawString("%.1f".format(time(f)), 4, 34)
                sheet.graphics.drawImage(img, shot % perRow * w, shot / perRow * h, null)
                shot++
            }
        }
        log.close()
        ImageIO.write(sheet, "png", File(dir, "replay.png"))
        println(ghost)
        println("fighter seen in $seen of ${files.size} frames, %.1f ms each".format(work / 1e6 / files.size))
    }

    /** A second fighter that flies through what was recorded, to see how calmly and safely it would have moved. */
    private class Ghost(private val w: Int, private val h: Int) {
        private val planner = Planner(Options())
        private var x = w / 2f
        private var y = h * 0.8f
        private var last = 0.0
        private var time = 0.0
        private var still = 0.0
        private var some = 0.0
        private var lined = 0.0
        private var path = 0f
        private var turns = 0
        private var side = 0f
        private var hits = 0
        private var safeUntil = 0.0
        private val hitAt = ArrayList<String>()

        fun fly(now: Double, tracks: List<Track>, realX: Float, realY: Float) {
            val dt = (now - last).coerceIn(0.0, 0.2).toFloat()
            last = now
            val shown = tracks.filter { !it.ours }
            val shots = shown.filter { it.kind == Kind.BULLET && it.still < 2f && !(it.age >= 1 && it.vy < -250f) }
            val enemies = shown.filter { it.kind == Kind.ENEMY }
            val items = shown.filter { it.kind == Kind.ITEM && it.still < 2f && it.age >= 2 && kotlin.math.hypot(it.x - realX, it.y - realY) > 30f }
                .filter { kotlin.math.hypot(it.x - x, it.y - y) > 22f }
            val to = planner.plan(x, y, w, h, shots + enemies, enemies, items)
            val dx = to[0] - x
            val dy = to[1] - y
            val far = kotlin.math.hypot(dx, dy)
            val k = if (far < 0.5f) 0f else minOf(1f, 420f * dt / far)
            x += dx * k
            y += dy * k
            time += dt
            val prey = enemies.filter { it.age >= 6 && it.y < y && it.vy < 150f }
            if (prey.isNotEmpty()) { some += dt; if (prey.any { kotlin.math.abs(it.x - x) < it.halfW + 3f }) lined += dt }
            path += far * k
            if (far * k < 1f) still += dt
            if (kotlin.math.abs(dx * k) > 1.5f) {
                if (side * dx < 0) turns++
                side = dx
            }
            val hit = shots.any { it.age >= 4 && kotlin.math.abs(it.x - x) < it.halfW + 6f && kotlin.math.abs(it.y - y) < it.halfH + 6f }
            if (hit && now > safeUntil) {
                hits++
                hitAt += "%.1f".format(now)
                safeUntil = now + 1
            }
        }

        override fun toString() = "ghost speed=%.0f turns=%.2f/s still=%.0f%% lined up=%.0f%% hits=%d at %s"
            .format(path / time, turns / time, still / time * 100, lined / some * 100, hits, hitAt)
    }
}