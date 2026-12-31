package com.thunderfighter.assist.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Small offline shooter, used by the practice screen and by the tests. */
class ArenaSim(val w: Float, val h: Float, seed: Int = 1, private val difficulty: Float = 1f) {
    class Body(var x: Float, var y: Float, val vx: Float, val vy: Float, var hp: Int = 1, var clock: Float = 0f)

    private val random = Random(seed)
    var playerX = w / 2
    var playerY = h * 0.78f
    val bullets = ArrayList<Body>()
    val shots = ArrayList<Body>()
    val enemies = ArrayList<Body>()
    val items = ArrayList<Body>()
    var hits = 0
    var rams = 0
    var kills = 0
    var collected = 0
    var itemsSpawned = 0
    var time = 0f
    private var nextEnemy = 0.5f
    private var nextShot = 0f
    private var nextItem = 3f
    private var safeUntil = 0f

    fun drag(dx: Float, dy: Float) {
        playerX = (playerX + dx).coerceIn(8f, w - 8f)
        playerY = (playerY + dy).coerceIn(8f, h - 8f)
    }

    fun step(dt: Float) {
        time += dt
        if (time > nextEnemy) {
            nextEnemy = time + 1.3f / difficulty
            enemies += Body(random.nextFloat() * (w - 60) + 30, -10f, random.nextFloat() * 40 - 20, 38f, 6, 0.4f)
        }
        if (time > nextShot) {
            nextShot = time + 0.12f
            shots += Body(playerX, playerY - 12, 0f, -500f)
        }
        if (time > nextItem) {
            nextItem = time + 4f
            itemsSpawned++
            items += Body(random.nextFloat() * (w - 60) + 30, h * 0.25f, 0f, 55f)
        }
        for (list in listOf(bullets, shots, enemies, items)) for (b in list) {
            b.x += b.vx * dt
            b.y += b.vy * dt
        }
        for (e in enemies) {
            e.clock -= dt
            if (e.clock <= 0 && e.y in 0f..h * 0.5f) {
                e.clock = 1.5f / difficulty
                val aim = atan2(playerY - e.y, playerX - e.x)
                for (i in -2..2) {
                    val a = aim + i * PI.toFloat() / 11
                    bullets += Body(e.x, e.y + 10, cos(a) * 130, sin(a) * 130)
                }
            }
        }
        for (e in enemies) {
            shots.removeAll { s ->
                (abs(s.x - e.x) < 13 && abs(s.y - e.y) < 11).also { if (it) e.hp-- }
            }
            if (e.hp <= 0) kills++
        }
        enemies.removeAll { it.hp <= 0 || it.y > h + 20 }
        items.removeAll { i ->
            val got = abs(i.x - playerX) < 14 && abs(i.y - playerY) < 14
            if (got) collected++
            got || i.y > h + 10
        }
        shots.removeAll { it.y < -10 }
        val rammed = enemies.any { abs(it.x - playerX) < 16 && abs(it.y - playerY) < 14 }
        val touched = bullets.removeAll { abs(it.x - playerX) < 6 && abs(it.y - playerY) < 6 } or rammed
        bullets.removeAll { it.x < -10 || it.x > w + 10 || it.y < -10 || it.y > h + 10 }
        if (touched && time > safeUntil) {
            hits++
            if (rammed) rams++
            safeUntil = time + 0.5f
        }
    }

    /** Draws everything as rectangles: x, y, half width, half height, colour. */
    inline fun draw(rect: (Float, Float, Float, Float, Int) -> Unit) {
        for (s in shots) rect(s.x, s.y, 1.5f, 5f, SHOT)
        for (e in enemies) rect(e.x, e.y, 11f, 8f, ENEMY)
        for (i in items) rect(i.x, i.y, 6f, 6f, ITEM)
        rect(playerX, playerY, 7f, 8f, PLAYER)
        for (b in bullets) rect(b.x, b.y, 3f, 3f, BULLET)
    }

    companion object {
        const val BACKGROUND = 0xFF0A1024.toInt()
        const val SHOT = 0xFFF5F0A0.toInt()
        const val ENEMY = 0xFFFF8C1A.toInt()
        const val ITEM = 0xFF2BD94F.toInt()
        const val PLAYER = 0xFF22C8F0.toInt()
        const val BULLET = 0xFFFF2060.toInt()

        val palette = Palette(
            listOf(
                Sample(Kind.PLAYER, PLAYER), Sample(Kind.BULLET, BULLET),
                Sample(Kind.ENEMY, ENEMY), Sample(Kind.ITEM, ITEM),
            ), 60,
        )
    }
}
