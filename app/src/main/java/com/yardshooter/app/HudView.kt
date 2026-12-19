package com.yardshooter.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.ceil

/** Everything drawn over the camera picture: crosshair, health, ammo, score. */
class HudView(context: Context) : View(context) {

    var inGame = false
    var alive = true
    var reloading = false
    var health = 100
    var maxHealth = 100
    var ammo = 0
    var magSize = 0
    var kills = 0
    var deaths = 0
    var respawnAt = 0L
    var footer = ""

    /** Asked every frame: what is under the crosshair? */
    var aimZone: () -> PoseAim.Zone = { PoseAim.Zone.NONE }

    private var hitAt = -10000L
    private var hitHead = false
    private var damageAt = -10000L

    private val d = resources.displayMetrics.density

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(6f, 0f, 0f, Color.BLACK)
    }

    fun showHit(head: Boolean) {
        hitAt = SystemClock.elapsedRealtime()
        hitHead = head
    }

    fun flashDamage() {
        damageAt = SystemClock.elapsedRealtime()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (inGame) drawGame(canvas)
        // Redraw every frame so the crosshair follows what the camera sees.
        postInvalidateOnAnimation()
    }

    private fun drawGame(c: Canvas) {
        val now = SystemClock.elapsedRealtime()
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f

        // Red flash when you take a hit
        val damageAge = now - damageAt
        if (damageAge in 0L..399L) {
            fill.color = Color.argb((150 * (1f - damageAge / 400f)).toInt(), 255, 0, 0)
            c.drawRect(0f, 0f, w, h, fill)
        }

        // Crosshair: white normally, red on a body, gold on a head
        val zone = if (alive) aimZone() else PoseAim.Zone.NONE
        val crossColor = when (zone) {
            PoseAim.Zone.HEAD -> Color.rgb(255, 200, 0)
            PoseAim.Zone.BODY -> Color.rgb(255, 59, 48)
            else -> Color.WHITE
        }
        val gap = 6f * d
        val arm = 16f * d
        line.color = Color.argb(160, 0, 0, 0)
        line.strokeWidth = 5f * d
        drawCross(c, cx, cy, gap, arm)
        line.color = crossColor
        line.strokeWidth = 2.5f * d
        drawCross(c, cx, cy, gap, arm)
        fill.color = crossColor
        c.drawCircle(cx, cy, 1.8f * d, fill)

        // Hit marker
        val hitAge = now - hitAt
        if (hitAge in 0L..249L) {
            val s = 10f * d
            val o = 9f * d
            line.color = if (hitHead) Color.rgb(255, 200, 0) else Color.WHITE
            line.strokeWidth = 3f * d
            c.drawLine(cx - o - s, cy - o - s, cx - o, cy - o, line)
            c.drawLine(cx + o + s, cy - o - s, cx + o, cy - o, line)
            c.drawLine(cx - o - s, cy + o + s, cx - o, cy + o, line)
            c.drawLine(cx + o + s, cy + o + s, cx + o, cy + o, line)
        }
        if (hitHead && hitAge in 0L..699L) {
            text.textAlign = Paint.Align.CENTER
            text.textSize = 20f * d
            text.color = Color.rgb(255, 200, 0)
            c.drawText("HEADSHOT", cx, cy - 48f * d, text)
            text.color = Color.WHITE
        }

        // Health bar, top left
        val left = 16f * d
        val top = 52f * d
        val barW = 170f * d
        val barH = 16f * d
        val ratio = if (maxHealth > 0) health.coerceIn(0, maxHealth) / maxHealth.toFloat() else 0f
        fill.color = Color.argb(150, 0, 0, 0)
        c.drawRect(left, top, left + barW, top + barH, fill)
        fill.color = when {
            ratio > 0.5f -> Color.rgb(52, 199, 89)
            ratio > 0.25f -> Color.rgb(255, 159, 10)
            else -> Color.rgb(255, 59, 48)
        }
        c.drawRect(left, top, left + barW * ratio, top + barH, fill)
        text.textAlign = Paint.Align.LEFT
        text.textSize = 15f * d
        c.drawText("HEALTH $health", left, top + barH + 20f * d, text)

        // Score, top right
        text.textAlign = Paint.Align.RIGHT
        text.textSize = 15f * d
        c.drawText("KILLS $kills", w - 16f * d, top + 12f * d, text)
        c.drawText("DEATHS $deaths", w - 16f * d, top + 34f * d, text)

        // Ammo, bottom centre
        text.textAlign = Paint.Align.CENTER
        text.textSize = 24f * d
        val ammoText = if (reloading) "RELOADING" else "$ammo / $magSize"
        c.drawText(ammoText, cx, h - 70f * d, text)

        if (footer.isNotEmpty()) {
            text.textSize = 13f * d
            c.drawText(footer, cx, h - 44f * d, text)
        }

        // Knocked out
        if (!alive) {
            fill.color = Color.argb(170, 0, 0, 0)
            c.drawRect(0f, 0f, w, h, fill)
            val secs = ceil((respawnAt - now).coerceAtLeast(0L) / 1000.0).toInt()
            text.textAlign = Paint.Align.CENTER
            text.textSize = 36f * d
            c.drawText("YOU'RE OUT", cx, cy - 10f * d, text)
            text.textSize = 18f * d
            c.drawText("Back in $secs", cx, cy + 24f * d, text)
        }
    }

    private fun drawCross(c: Canvas, cx: Float, cy: Float, gap: Float, arm: Float) {
        c.drawLine(cx - gap - arm, cy, cx - gap, cy, line)
        c.drawLine(cx + gap, cy, cx + gap + arm, cy, line)
        c.drawLine(cx, cy - gap - arm, cx, cy - gap, line)
        c.drawLine(cx, cy + gap, cx, cy + gap + arm, line)
    }
}
