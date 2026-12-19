package com.yardshooter.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseLandmark
import kotlin.math.min

/**
 * Tells players apart by what they're wearing.
 *
 * With three or more players, a body under the crosshair could be anyone. So before
 * the match each player is scanned once, and the game keeps a "look" for them: how
 * much of each colour is on their top and on their legs. When a shot lands, the look
 * of the body in the crosshair is compared with every player's and the closest wins.
 *
 * It works from the front, back or side. It can't split two players dressed alike.
 *
 * A look is two colour tallies of [PART] numbers each (top, then legs). Each tally
 * adds up to 1: twelve hues at three strengths, then black, grey and white.
 */
object Signature {

    const val PART = 39
    const val SIZE = PART * 2
    private const val MIN_LIKELIHOOD = 0.5f

    /** The look of the body in [pose], read from [bitmap]. Null if the shoulders and hips aren't all in view. */
    fun compute(bitmap: Bitmap, rotation: Int, pose: Pose): FloatArray? {
        fun lm(type: Int): PointF? {
            val l = pose.getPoseLandmark(type) ?: return null
            return if (l.inFrameLikelihood >= MIN_LIKELIHOOD) l.position else null
        }

        val ls = lm(PoseLandmark.LEFT_SHOULDER) ?: return null
        val rs = lm(PoseLandmark.RIGHT_SHOULDER) ?: return null
        val lh = lm(PoseLandmark.LEFT_HIP) ?: return null
        val rh = lm(PoseLandmark.RIGHT_HIP) ?: return null

        val out = FloatArray(SIZE)
        val hsv = FloatArray(3)

        // Top: a grid of points across the chest and stomach, kept in from the edges.
        var top = 0
        for (iu in 0 until 7) {
            val u = 0.2f + 0.6f * iu / 6f
            val sx = ls.x + (rs.x - ls.x) * u
            val sy = ls.y + (rs.y - ls.y) * u
            val hx = lh.x + (rh.x - lh.x) * u
            val hy = lh.y + (rh.y - lh.y) * u
            for (iv in 0 until 9) {
                val v = 0.10f + 0.75f * iv / 8f
                if (tally(bitmap, rotation, sx + (hx - sx) * v, sy + (hy - sy) * v, out, 0, hsv)) top++
            }
        }
        if (top < 12) return null

        // Legs: points down each thigh, if the knees are in view.
        var legs = 0
        val lk = lm(PoseLandmark.LEFT_KNEE)
        val rk = lm(PoseLandmark.RIGHT_KNEE)
        for (side in 0 until 2) {
            val hip = if (side == 0) lh else rh
            val knee = (if (side == 0) lk else rk) ?: continue
            for (i in 0 until 8) {
                val t = 0.25f + 0.65f * i / 7f
                if (tally(bitmap, rotation, hip.x + (knee.x - hip.x) * t, hip.y + (knee.y - hip.y) * t, out, PART, hsv)) legs++
            }
        }

        scaleToOne(out, 0)
        if (legs >= 6) scaleToOne(out, PART) else java.util.Arrays.fill(out, PART, SIZE, 0f)
        return out
    }

    /** Adds the colour at one point of the upright picture to a tally. */
    private fun tally(bitmap: Bitmap, rotation: Int, ux: Float, uy: Float, out: FloatArray, offset: Int, hsv: FloatArray): Boolean {
        // The detector's points are in the upright picture; turn them back to the bitmap as stored.
        val x: Int
        val y: Int
        when (rotation) {
            90 -> { x = uy.toInt(); y = bitmap.height - 1 - ux.toInt() }
            180 -> { x = bitmap.width - 1 - ux.toInt(); y = bitmap.height - 1 - uy.toInt() }
            270 -> { x = bitmap.width - 1 - uy.toInt(); y = ux.toInt() }
            else -> { x = ux.toInt(); y = uy.toInt() }
        }
        if (x < 0 || y < 0 || x >= bitmap.width || y >= bitmap.height) return false

        Color.colorToHSV(bitmap.getPixel(x, y), hsv)
        val h = hsv[0]
        val s = hsv[1]
        val v = hsv[2]
        if (s < 0.22f || v < 0.18f) {
            // No real colour: black, grey or white
            val bin = if (v < 0.25f) 36 else if (v < 0.65f) 37 else 38
            out[offset + bin] += 1f
        } else {
            val hue = (h / 30f).toInt().coerceIn(0, 11)
            val strength = if (s < 0.5f) 0 else if (s < 0.75f) 1 else 2
            // Spread a little into the neighbouring hues, so a small shift in the light doesn't flip the answer.
            out[offset + hue * 3 + strength] += 0.6f
            out[offset + ((hue + 1) % 12) * 3 + strength] += 0.2f
            out[offset + ((hue + 11) % 12) * 3 + strength] += 0.2f
        }
        return true
    }

    private fun scaleToOne(a: FloatArray, offset: Int) {
        var sum = 0f
        for (i in offset until offset + PART) sum += a[i]
        if (sum <= 0f) return
        for (i in offset until offset + PART) a[i] /= sum
    }

    private fun hasLegs(a: FloatArray): Boolean {
        for (i in PART until SIZE) if (a[i] > 0f) return true
        return false
    }

    /** How alike two looks are, 0 (nothing in common) to 1 (the same). */
    fun similarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != SIZE || b.size != SIZE) return 0f
        var top = 0f
        for (i in 0 until PART) top += min(a[i], b[i])
        if (!hasLegs(a) || !hasLegs(b)) return top
        var legs = 0f
        for (i in PART until SIZE) legs += min(a[i], b[i])
        return 0.7f * top + 0.3f * legs
    }

    /** Several scans of the same player rolled into one. */
    fun average(samples: List<FloatArray>): FloatArray {
        val out = FloatArray(SIZE)
        var withLegs = 0
        for (s in samples) {
            for (i in 0 until PART) out[i] += s[i]
            if (hasLegs(s)) {
                withLegs++
                for (i in PART until SIZE) out[i] += s[i]
            }
        }
        scaleToOne(out, 0)
        if (withLegs > 0) scaleToOne(out, PART)
        return out
    }

    /** For sending to the other phones: whole numbers 0..999, comma separated. */
    fun encode(a: FloatArray): String {
        val sb = StringBuilder()
        for (i in a.indices) {
            if (i > 0) sb.append(',')
            sb.append((a[i] * 999f + 0.5f).toInt().coerceIn(0, 999))
        }
        return sb.toString()
    }

    fun decode(text: String): FloatArray? {
        val parts = text.split(',')
        if (parts.size != SIZE) return null
        val out = FloatArray(SIZE)
        for (i in parts.indices) out[i] = (parts[i].toIntOrNull() ?: return null) / 999f
        return out
    }
}
