package com.thunderfighter.assist.core

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Replays a private recording, to see what the game eyes make of it. Skipped unless THUNDER_FRAMES names a
 * folder of f_<seconds>.png frames, 240 pixels wide.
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
        var seen = 0
        var work = 0L
        var shot = 0
        val log = File(dir, "replay.csv").printWriter()
        log.println("t,seen,match,x,y,bullets,enemies,items,dx,dy")
        for (f in files) {
            val (px, img) = load(f)
            val began = System.nanoTime()
            val d = brain.onFrame(px, w, h, time(f), 0f, 0f)
            work += System.nanoTime() - began
            if (d.playerSeen) seen++
            log.println("${time(f)},${d.playerSeen},${eyes.match},${d.playerX},${d.playerY},${d.bullets},${d.enemies},${d.items},${d.dx},${d.dy}")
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
        println("fighter seen in $seen of ${files.size} frames, %.1f ms each".format(work / 1e6 / files.size))
    }
}