package com.yardshooter.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Everything drawn over the camera picture, laid out for a phone held sideways:
 * the gun, crosshair or sniper scope, health, score and ammo.
 *
 * The buttons (fire, reload, scope, zoom, weapon picker) are real views that sit
 * on top of this one; MainActivity owns those.
 */
class HudView(context: Context) : View(context) {

    var inGame = false
    var alive = true
    var reloading = false
    var scoped = false
    var weapon = Weapon.PISTOL
    var health = 100
    var maxHealth = 100
    var ammo = 0
    var kills = 0
    var deaths = 0
    var zoom = 1f
    var respawnAt = 0L

    /** After taking a hit you can't shoot until this time. */
    var stunnedUntil = 0L
    var footer = ""

    /** The other player's health, as far as this phone knows. */
    var enemyHealth = 100
    var enemyName = ""

    /** Shown while you're knocked out: who got you, and with what. */
    var killedBy = ""
    var killedWith = ""
    private var killName = ""

    /** The match ends at this time (0 = no clock). */
    var matchEndsAt = 0L

    /** Before the match: set to a player's name while scanning what they're wearing. */
    var scanName = ""
    var scanProgress = 0f

    // Who knocked out who, newest last
    private val feedText = ArrayList<String>()
    private val feedTime = ArrayList<Long>()

    private var noteText = ""
    private var noteAt = -10000L

    /** Asked every frame: what is under the crosshair? */
    var aimZone: () -> PoseAim.Zone = { PoseAim.Zone.NONE }

    private var hitAt = -10000L
    private var hitHead = false
    private var damageAt = -10000L
    private var kickAt = -10000L
    private var kickAmount = 0f
    private var flashSpin = 0f
    private var switchAt = -10000L
    private var dip = 0f
    private var enemyShownAt = -10000L
    private var enemyFrom = 100
    private var killAt = -10000L

    private val d = resources.displayMetrics.density
    private val gun = GunSprites(context, d)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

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

    /** A shot landed on [name]: pop their health bar up for a moment, draining from [from] to [to]. */
    fun showEnemyHealth(name: String, from: Int, to: Int) {
        enemyName = name
        enemyFrom = max(from, to)
        enemyHealth = to
        enemyShownAt = SystemClock.elapsedRealtime()
    }

    /** A line for the knock-out list, e.g. "Fred > Johan". */
    fun addFeed(line: String) {
        feedText.add(line)
        feedTime.add(SystemClock.elapsedRealtime())
        while (feedText.size > 4) {
            feedText.removeAt(0)
            feedTime.removeAt(0)
        }
    }

    fun clearFeed() {
        feedText.clear()
        feedTime.clear()
    }

    /** A short grey message under the crosshair, e.g. "FRIENDLY". */
    fun showNote(text: String) {
        noteText = text
        noteAt = SystemClock.elapsedRealtime()
    }

    /** You knocked [name] out. */
    fun showKill(name: String) {
        killName = name
        killAt = SystemClock.elapsedRealtime()
    }

    /** A shot was fired: kick the gun and flash the muzzle. */
    fun kick(amount: Float) {
        kickAt = SystemClock.elapsedRealtime()
        kickAmount = amount
        flashSpin = Random.nextFloat() * 6.28f
    }

    /** The weapon changed: bring the new gun up from below. */
    fun weaponSwitched() {
        switchAt = SystemClock.elapsedRealtime()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (inGame) drawGame(canvas) else if (scanName.isNotEmpty()) drawScan(canvas)
        // Redraw every frame so the crosshair follows what the camera sees.
        postInvalidateOnAnimation()
    }

    private fun drawGame(c: Canvas) {
        val now = SystemClock.elapsedRealtime()
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val stunned = alive && now < stunnedUntil
        val zone = if (alive) aimZone() else PoseAim.Zone.NONE

        if (scoped && weapon == Weapon.SNIPER) {
            drawScope(c, w, h, zone)
        } else {
            // For the pistol and rifle, "scoped" means the gun is up at the eye, looking down the sights.
            if (alive) drawGun(c, w, h, now, stunned, scoped)
            if (scoped) drawSightDot(c, cx, cy, zone, stunned) else drawCrosshair(c, cx, cy, zone, stunned)
        }

        // Red flash when you take a hit
        val damageAge = now - damageAt
        if (damageAge in 0L..399L) {
            fill.color = Color.argb((150 * (1f - damageAge / 400f)).toInt(), 255, 0, 0)
            c.drawRect(0f, 0f, w, h, fill)
        }

        // Hit marker
        val hitAge = now - hitAt
        if (hitAge in 0L..249L) {
            val s = 10f * d
            val o = 9f * d
            line.color = if (hitHead) GOLD else Color.WHITE
            line.strokeWidth = 3f * d
            c.drawLine(cx - o - s, cy - o - s, cx - o, cy - o, line)
            c.drawLine(cx + o + s, cy - o - s, cx + o, cy - o, line)
            c.drawLine(cx - o - s, cy + o + s, cx - o, cy + o, line)
            c.drawLine(cx + o + s, cy + o + s, cx + o, cy + o, line)
        }
        if (hitHead && hitAge in 0L..699L) {
            text.textAlign = Paint.Align.CENTER
            text.textSize = 20f * d
            text.color = GOLD
            c.drawText("HEADSHOT", cx, cy - 48f * d, text)
        }

        drawEnemyBar(c, cx, cy, now)

        if (now - noteAt in 0L..899L) {
            text.textAlign = Paint.Align.CENTER
            text.textSize = 16f * d
            text.color = Color.rgb(200, 200, 200)
            c.drawText(noteText, cx, cy + 40f * d, text)
            text.color = Color.WHITE
        }

        // Locked out after taking a hit
        if (stunned) {
            val secs = ceil((stunnedUntil - now) / 1000.0).toInt()
            text.textAlign = Paint.Align.CENTER
            text.textSize = 20f * d
            text.color = RED
            c.drawText("HIT!  CAN'T SHOOT  $secs", cx, cy + 64f * d, text)
        }

        drawPanels(c, w, h, cx)

        // Knocked out
        if (!alive) {
            fill.color = Color.argb(170, 0, 0, 0)
            c.drawRect(0f, 0f, w, h, fill)
            val secs = ceil((respawnAt - now).coerceAtLeast(0L) / 1000.0).toInt()
            text.color = Color.WHITE
            text.textAlign = Paint.Align.CENTER
            text.textSize = 36f * d
            c.drawText("YOU'RE OUT", cx, cy - 34f * d, text)
            if (killedBy.isNotEmpty()) {
                text.textSize = 24f * d
                text.color = RED
                c.drawText("Killed by $killedBy", cx, cy + 4f * d, text)
            }
            if (killedWith.isNotEmpty()) {
                text.textSize = 15f * d
                text.color = Color.argb(220, 255, 255, 255)
                c.drawText(killedWith, cx, cy + 30f * d, text)
            }
            text.color = Color.WHITE
            text.textSize = 18f * d
            c.drawText("Back in $secs", cx, cy + 62f * d, text)
        }
    }

    private fun drawGun(c: Canvas, w: Float, h: Float, now: Long, stunned: Boolean, sights: Boolean) {
        val kickAge = (now - kickAt).toFloat()
        val kick = if (kickAge >= 0f && kickAge < 600f) kickAmount * exp(-kickAge / 80f) else 0f

        // The gun dips while reloading and drops further while you're locked out.
        val dipTarget = if (stunned) 0.55f else if (reloading) 0.40f else 0f
        dip += (dipTarget - dip) * 0.18f

        // A fresh weapon comes up from below the screen.
        val s = (now - switchAt) / 240f
        val switchDrop = if (s >= 0f && s < 1f) (1f - s) * (1f - s) else 0f

        // A slow sway so the gun doesn't look glued to the glass.
        val t = (now % 100000L) / 1000f
        val swayX = 4f * d * sin(t * 1.3f)
        val swayY = 3f * d * sin(t * 2.1f)

        gun.draw(c, w, h, weapon.ordinal, kick, min(1f, dip + switchDrop), swayX, swayY, sights)

        // Muzzle flash
        if (kickAge >= 0f && kickAge < 60f) {
            // Flash size in metres at the muzzle: the pistol's is small, the sniper's is big.
            val metres = when (weapon) {
                Weapon.PISTOL -> 0.034f
                Weapon.RIFLE -> 0.065f
                Weapon.SNIPER -> 0.090f
            }
            val r = max(metres * gun.muzzleScale, 12f * d) * (if (sights) 0.5f else 1f)
            val mx = gun.muzzleX
            val my = gun.muzzleY
            glow.shader = RadialGradient(
                mx, my, r * 2.4f,
                Color.argb(150, 255, 200, 90), Color.argb(0, 255, 200, 90),
                Shader.TileMode.CLAMP
            )
            c.drawCircle(mx, my, r * 2.4f, glow)
            // Up at the eye the muzzle is hidden behind the gun, so only the glow shows.
            if (!sights) {
                path.rewind()
                for (i in 0 until 16) {
                    val angle = flashSpin + i * (PI.toFloat() / 8f)
                    val rr = if (i % 2 == 0) r else r * 0.42f
                    val x = mx + cos(angle) * rr
                    val y = my + sin(angle) * rr
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                fill.color = Color.argb(230, 255, 170, 40)
                c.drawPath(path, fill)
                fill.color = Color.argb(240, 255, 245, 200)
                c.drawCircle(mx, my, r * 0.38f, fill)
            }
        }
    }

    /** The other player's health, shown above the crosshair for a moment after you hit them. */
    private fun drawEnemyBar(c: Canvas, cx: Float, cy: Float, now: Long) {
        val age = now - enemyShownAt
        if (age in 0L until ENEMY_BAR_MS) {
            // Fade out over the last quarter second
            val fade = if (age > ENEMY_BAR_MS - 250L) (ENEMY_BAR_MS - age) / 250f else 1f
            // Drain from the old value to the new one over the first 200 ms
            val k = min(1f, age / 200f)
            val shown = enemyFrom + (enemyHealth - enemyFrom) * k
            val ratio = if (maxHealth > 0) (shown / maxHealth).coerceIn(0f, 1f) else 0f

            val bw = 140f * d
            val bh = 10f * d
            val left = cx - bw / 2f
            val top = cy - 92f * d
            fill.color = Color.argb((170 * fade).toInt(), 0, 0, 0)
            c.drawRoundRect(left - 3f * d, top - 3f * d, left + bw + 3f * d, top + bh + 3f * d, 7f * d, 7f * d, fill)
            fill.color = Color.argb((110 * fade).toInt(), 255, 255, 255)
            c.drawRoundRect(left, top, left + bw, top + bh, 5f * d, 5f * d, fill)
            if (ratio > 0f) {
                val base = when {
                    ratio > 0.5f -> GREEN
                    ratio > 0.25f -> AMBER
                    else -> RED
                }
                fill.color = Color.argb((255 * fade).toInt(), Color.red(base), Color.green(base), Color.blue(base))
                c.drawRoundRect(left, top, left + bw * ratio, top + bh, 5f * d, 5f * d, fill)
            }
            text.textAlign = Paint.Align.LEFT
            text.textSize = 13f * d
            text.color = Color.argb((255 * fade).toInt(), 255, 255, 255)
            c.drawText(enemyHealth.toString(), left + bw + 9f * d, top + bh, text)
            if (enemyName.isNotEmpty()) {
                text.textAlign = Paint.Align.CENTER
                text.textSize = 12f * d
                c.drawText(enemyName, cx, top - 8f * d, text)
            }
        }

        val killAge = now - killAt
        if (killAge in 0L..1199L) {
            text.textAlign = Paint.Align.CENTER
            text.textSize = 24f * d
            text.color = GOLD
            val label = if (killName.isNotEmpty()) "ELIMINATED  $killName" else "ELIMINATED"
            c.drawText(label, cx, cy - 124f * d, text)
        }
        text.color = Color.WHITE
    }

    /** Looking down the sights: the aiming mark sits on the gun's own sight, dead centre. */
    private fun drawSightDot(c: Canvas, cx: Float, cy: Float, zone: PoseAim.Zone, stunned: Boolean) {
        val onTarget = when {
            stunned -> Color.rgb(150, 150, 150)
            zone == PoseAim.Zone.HEAD -> GOLD
            zone == PoseAim.Zone.BODY -> RED
            else -> 0
        }
        if (weapon == Weapon.RIFLE) {
            // The red dot in the tube, with a ring round it when it's on someone
            glow.shader = RadialGradient(cx, cy, 9f * d, Color.argb(120, 255, 40, 30), Color.argb(0, 255, 40, 30), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, 9f * d, glow)
            fill.color = if (stunned) Color.rgb(150, 150, 150) else Color.rgb(255, 45, 35)
            c.drawCircle(cx, cy, 3f * d, fill)
            if (onTarget != 0) {
                line.color = onTarget
                line.strokeWidth = 2f * d
                c.drawCircle(cx, cy, 11f * d, line)
            }
        } else {
            // The pistol's front sight: a small dot that lights up on a body or a head
            fill.color = Color.argb(170, 0, 0, 0)
            c.drawCircle(cx, cy, 3.4f * d, fill)
            fill.color = if (onTarget != 0) onTarget else Color.WHITE
            c.drawCircle(cx, cy, 2.2f * d, fill)
        }
    }

    private fun drawCrosshair(c: Canvas, cx: Float, cy: Float, zone: PoseAim.Zone, stunned: Boolean) {
        // White normally, red on a body, gold on a head, grey when you can't shoot
        val color = when {
            stunned -> Color.rgb(150, 150, 150)
            zone == PoseAim.Zone.HEAD -> GOLD
            zone == PoseAim.Zone.BODY -> RED
            else -> Color.WHITE
        }
        // The rifle's crosshair is a bit wider, the sniper's is loose until you scope in.
        val gap = when (weapon) {
            Weapon.PISTOL -> 6f * d
            Weapon.RIFLE -> 9f * d
            Weapon.SNIPER -> 14f * d
        }
        val arm = if (weapon == Weapon.SNIPER) 8f * d else 16f * d

        line.color = Color.argb(160, 0, 0, 0)
        line.strokeWidth = 5f * d
        drawCross(c, cx, cy, gap, arm)
        line.color = color
        line.strokeWidth = 2.5f * d
        drawCross(c, cx, cy, gap, arm)
        fill.color = color
        c.drawCircle(cx, cy, 1.8f * d, fill)
    }

    /** Before the match: a crosshair and a progress bar while a player's clothes are scanned. */
    private fun drawScan(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val zone = aimZone()
        val color = if (zone == PoseAim.Zone.NONE) Color.WHITE else GREEN

        // A frame to stand the player in
        line.color = Color.argb(160, 0, 0, 0)
        line.strokeWidth = 5f * d
        c.drawRoundRect(cx - 70f * d, cy - 130f * d, cx + 70f * d, cy + 130f * d, 16f * d, 16f * d, line)
        line.color = color
        line.strokeWidth = 2.5f * d
        c.drawRoundRect(cx - 70f * d, cy - 130f * d, cx + 70f * d, cy + 130f * d, 16f * d, 16f * d, line)
        fill.color = color
        c.drawCircle(cx, cy, 3f * d, fill)

        text.textAlign = Paint.Align.CENTER
        text.color = Color.WHITE
        text.textSize = 22f * d
        c.drawText("Scanning $scanName", cx, 44f * d, text)
        text.textSize = 14f * d
        c.drawText("Stand back until their whole body is in the frame, dot on their chest.", cx, 68f * d, text)

        val bw = 220f * d
        val top = h - 54f * d
        fill.color = Color.argb(150, 0, 0, 0)
        c.drawRoundRect(cx - bw / 2f, top, cx + bw / 2f, top + 12f * d, 6f * d, 6f * d, fill)
        if (scanProgress > 0f) {
            fill.color = GREEN
            c.drawRoundRect(cx - bw / 2f, top, cx - bw / 2f + bw * scanProgress.coerceIn(0f, 1f), top + 12f * d, 6f * d, 6f * d, fill)
        }
        text.textSize = 12f * d
        c.drawText("Back button to cancel", cx, h - 22f * d, text)
    }

    private fun drawCross(c: Canvas, cx: Float, cy: Float, gap: Float, arm: Float) {
        c.drawLine(cx - gap - arm, cy, cx - gap, cy, line)
        c.drawLine(cx + gap, cy, cx + gap + arm, cy, line)
        c.drawLine(cx, cy - gap - arm, cx, cy - gap, line)
        c.drawLine(cx, cy + gap, cx, cy + gap + arm, line)
    }

    private fun drawScope(c: Canvas, w: Float, h: Float, zone: PoseAim.Zone) {
        val cx = w / 2f
        val cy = h / 2f
        val r = h * 0.44f

        // Black everywhere except a round window
        path.rewind()
        path.fillType = Path.FillType.EVEN_ODD
        path.addRect(0f, 0f, w, h, Path.Direction.CW)
        path.addCircle(cx, cy, r, Path.Direction.CW)
        fill.color = Color.BLACK
        c.drawPath(path, fill)
        path.rewind()
        path.fillType = Path.FillType.WINDING

        line.color = Color.rgb(40, 40, 40)
        line.strokeWidth = 3f * d
        c.drawCircle(cx, cy, r, line)

        // Fine cross-hairs with a gap in the middle
        val gap = 10f * d
        line.color = Color.BLACK
        line.strokeWidth = 1.2f * d
        c.drawLine(cx - r, cy, cx - gap, cy, line)
        c.drawLine(cx + gap, cy, cx + r, cy, line)
        c.drawLine(cx, cy - r, cx, cy - gap, line)
        c.drawLine(cx, cy + gap, cx, cy + r, line)

        // Thick posts at the left, right and bottom
        line.strokeWidth = 4f * d
        line.strokeCap = Paint.Cap.BUTT
        c.drawLine(cx - r, cy, cx - r * 0.42f, cy, line)
        c.drawLine(cx + r * 0.42f, cy, cx + r, cy, line)
        c.drawLine(cx, cy + r * 0.42f, cx, cy + r, line)
        line.strokeCap = Paint.Cap.ROUND

        // Centre dot: red on a body, gold on a head
        fill.color = when (zone) {
            PoseAim.Zone.HEAD -> GOLD
            PoseAim.Zone.BODY -> RED
            else -> Color.BLACK
        }
        c.drawCircle(cx, cy, if (zone == PoseAim.Zone.NONE) 1.6f * d else 3.2f * d, fill)

        // Zoom level, above the zoom buttons
        val zoomText = if (zoom % 1f == 0f) zoom.toInt().toString() else String.format(Locale.US, "%.1f", zoom)
        text.color = Color.WHITE
        text.textAlign = Paint.Align.LEFT
        text.textSize = 15f * d
        c.drawText("ZOOM ${zoomText}x", SIDE * d + 84f * d, h - 176f * d, text)
    }

    private fun drawPanels(c: Canvas, w: Float, h: Float, cx: Float) {
        val m = SIDE * d
        val top = 16f * d
        val panel = Color.argb(130, 0, 0, 0)

        // Health, top left
        fill.color = panel
        c.drawRoundRect(m, top, m + 196f * d, top + 40f * d, 12f * d, 12f * d, fill)
        val ratio = if (maxHealth > 0) health.coerceIn(0, maxHealth) / maxHealth.toFloat() else 0f
        val healthColor = when {
            ratio > 0.5f -> GREEN
            ratio > 0.25f -> AMBER
            else -> RED
        }
        line.color = healthColor
        line.strokeWidth = 3f * d
        c.drawLine(m + 14f * d, top + 20f * d, m + 26f * d, top + 20f * d, line)
        c.drawLine(m + 20f * d, top + 14f * d, m + 20f * d, top + 26f * d, line)
        val barL = m + 38f * d
        val barW = 110f * d
        fill.color = Color.argb(90, 255, 255, 255)
        c.drawRoundRect(barL, top + 15f * d, barL + barW, top + 25f * d, 5f * d, 5f * d, fill)
        if (ratio > 0f) {
            fill.color = healthColor
            c.drawRoundRect(barL, top + 15f * d, barL + barW * ratio, top + 25f * d, 5f * d, 5f * d, fill)
        }
        text.color = Color.WHITE
        text.textAlign = Paint.Align.RIGHT
        text.textSize = 16f * d
        c.drawText(health.toString(), m + 186f * d, top + 26f * d, text)

        // Score, top right
        fill.color = panel
        c.drawRoundRect(w - m - 176f * d, top, w - m, top + 40f * d, 12f * d, 12f * d, fill)
        text.textSize = 13f * d
        text.textAlign = Paint.Align.LEFT
        c.drawText("KILLS $kills", w - m - 162f * d, top + 25f * d, text)
        text.textAlign = Paint.Align.RIGHT
        c.drawText("DEATHS $deaths", w - m - 14f * d, top + 25f * d, text)

        // Match clock and score line, under the weapon picker
        if (!scoped) {
            var lineY = 74f * d
            if (matchEndsAt > 0L) {
                val left = max(0L, matchEndsAt - SystemClock.elapsedRealtime())
                val secs = ceil(left / 1000.0).toInt()
                text.textAlign = Paint.Align.CENTER
                text.textSize = 17f * d
                text.color = if (secs <= 30) RED else Color.WHITE
                c.drawText(String.format(Locale.US, "%d:%02d", secs / 60, secs % 60), cx, lineY, text)
                lineY += 17f * d
            }
            if (footer.isNotEmpty()) {
                text.textAlign = Paint.Align.CENTER
                text.textSize = 12f * d
                text.color = Color.argb(210, 255, 255, 255)
                c.drawText(footer, cx, lineY, text)
            }
        }

        // Knock-out list, under the score
        val nowMs = SystemClock.elapsedRealtime()
        var feedY = top + 60f * d
        text.textAlign = Paint.Align.RIGHT
        text.textSize = 12f * d
        for (i in feedText.indices) {
            val age = nowMs - feedTime[i]
            if (age > FEED_MS) continue
            val fade = if (age > FEED_MS - 500L) (FEED_MS - age) / 500f else 1f
            text.color = Color.argb((235 * fade).toInt(), 255, 255, 255)
            c.drawText(feedText[i], w - m - 4f * d, feedY, text)
            feedY += 17f * d
        }
        text.color = Color.WHITE

        // Ammo, bottom left, beside the reload button
        val ax = m + 86f * d
        val base = h - 26f * d
        text.textAlign = Paint.Align.LEFT
        text.color = Color.argb(210, 255, 255, 255)
        text.textSize = 12f * d
        c.drawText(weapon.label, ax, base - 36f * d, text)
        if (reloading) {
            text.color = AMBER
            text.textSize = 22f * d
            c.drawText("RELOADING", ax, base, text)
        } else {
            text.color = if (ammo <= weapon.magSize / 4) RED else Color.WHITE
            text.textSize = 34f * d
            val ammoText = ammo.toString()
            c.drawText(ammoText, ax, base, text)
            val used = text.measureText(ammoText)
            text.color = Color.argb(210, 255, 255, 255)
            text.textSize = 16f * d
            c.drawText("/ ${weapon.magSize}", ax + used + 6f * d, base, text)
        }
        text.color = Color.WHITE
    }

    companion object {
        /** Side margin in dp: keeps the corners clear of the camera cut-out and rounded edges. */
        const val SIDE = 36f

        /** How long the other player's health bar stays up after a hit. */
        const val ENEMY_BAR_MS = 900L

        /** How long a line stays in the knock-out list. */
        const val FEED_MS = 5000L

        private val RED = Color.rgb(255, 59, 48)
        private val GOLD = Color.rgb(255, 200, 0)
        private val GREEN = Color.rgb(52, 199, 89)
        private val AMBER = Color.rgb(255, 159, 10)
    }
}
