package com.yardshooter.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Draws the gun you're holding, first-person style, in the lower right of the screen.
 *
 * Each gun is a handful of 3D boxes. Every frame the boxes are turned, moved in
 * front of a pretend camera, flattened to the screen with perspective, shaded by
 * which way each face points, and painted far-to-near. No image files, no 3D engine.
 */
class GunRenderer(private val density: Float) {

    private class Face {
        var depth = 0f
        val x = FloatArray(4)
        val y = FloatArray(4)
        var color = 0
    }

    private val pool = Array(160) { Face() }
    private var count = 0
    private val byDepth = Comparator<Face> { a, b -> b.depth.compareTo(a.depth) }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    // The eight corners of the box being worked on, in camera space.
    private val vx = FloatArray(8)
    private val vy = FloatArray(8)
    private val vz = FloatArray(8)

    /** Where the muzzle ended up on screen after the last draw, for the muzzle flash. */
    var muzzleX = 0f
        private set
    var muzzleY = 0f
        private set

    /** Pixels per metre at the muzzle. */
    var muzzleScale = 0f
        private set

    /**
     * @param weapon index into the models (same order as the Weapon enum)
     * @param kick 0..1 recoil: pushes the gun back and tips the barrel up
     * @param drop 0..1 lowers the gun off the bottom of the screen
     */
    fun draw(c: Canvas, w: Float, h: Float, weapon: Int, kick: Float, drop: Float, swayX: Float, swayY: Float) {
        val model = MODELS[weapon]
        val pose = POSES[weapon]

        val px = pose[0] + swayX
        val py = pose[1] + swayY + 0.008f * kick - 0.30f * drop
        val pz = pose[2] - 0.035f * kick
        val yaw = Math.toRadians(pose[3].toDouble())
        val pitch = Math.toRadians((pose[4] + 5f * kick).toDouble())
        val cyw = cos(yaw).toFloat()
        val syw = sin(yaw).toFloat()
        val cp = cos(pitch).toFloat()
        val sp = sin(pitch).toFloat()

        val f = 0.95f * h
        val cx = w / 2f
        val cy = h / 2f

        count = 0
        var i = 0
        while (i < model.size) {
            val x0 = model[i]
            val x1 = model[i + 1]
            val y0 = model[i + 2]
            val y1 = model[i + 3]
            val z0 = model[i + 4]
            val z1 = model[i + 5]
            val r = model[i + 6]
            val g = model[i + 7]
            val b = model[i + 8]
            val tilt = Math.toRadians(model[i + 9].toDouble())
            i += 10

            val ct = cos(tilt).toFloat()
            val st = sin(tilt).toFloat()
            val pivotY = y1
            val pivotZ = (z0 + z1) / 2f

            // Corner index = xi*4 + yi*2 + zi
            for (k in 0 until 8) {
                val x = if ((k and 4) == 0) x0 else x1
                val y = if ((k and 2) == 0) y0 else y1
                val z = if ((k and 1) == 0) z0 else z1
                // Tilt the box about its top edge (slanted grips and magazines)
                val dy = y - pivotY
                val dz = z - pivotZ
                val ty = pivotY + dy * ct - dz * st
                val tz = pivotZ + dy * st + dz * ct
                // Pitch, then yaw, then move in front of the camera
                val y2 = ty * cp + tz * sp
                val z2 = -ty * sp + tz * cp
                vx[k] = x * cyw + z2 * syw + px
                vy[k] = y2 + py
                vz[k] = -x * syw + z2 * cyw + pz
            }

            for (q in 0 until 6) {
                val idx = FACE_CORNERS[q]
                val n = FACE_NORMALS[q]
                // Turn the face normal the same way as the corners
                val nty = n[1] * ct - n[2] * st
                val ntz = n[1] * st + n[2] * ct
                val ny2 = nty * cp + ntz * sp
                val nz2 = -nty * sp + ntz * cp
                val nx = n[0] * cyw + nz2 * syw
                val ny = ny2
                val nz = -n[0] * syw + nz2 * cyw

                val mx = (vx[idx[0]] + vx[idx[1]] + vx[idx[2]] + vx[idx[3]]) / 4f
                val my = (vy[idx[0]] + vy[idx[1]] + vy[idx[2]] + vy[idx[3]]) / 4f
                val mz = (vz[idx[0]] + vz[idx[1]] + vz[idx[2]] + vz[idx[3]]) / 4f

                // Facing away from the camera: skip it
                if (nx * mx + ny * my + nz * mz >= 0f) continue
                if (count >= pool.size) continue

                val shade = 0.50f + 0.50f * max(0f, nx * LIGHT_X + ny * LIGHT_Y + nz * LIGHT_Z)
                val face = pool[count++]
                face.depth = mx * mx + my * my + mz * mz
                face.color = Color.rgb((r * shade).toInt(), (g * shade).toInt(), (b * shade).toInt())
                for (k in 0 until 4) {
                    val z = max(vz[idx[k]], 0.04f)
                    face.x[k] = cx + f * vx[idx[k]] / z
                    face.y[k] = cy - f * vy[idx[k]] / z
                }
            }
        }

        // Far faces first, so near ones paint over them
        java.util.Arrays.sort(pool, 0, count, byDepth)
        for (k in 0 until count) {
            val face = pool[k]
            path.rewind()
            path.moveTo(face.x[0], face.y[0])
            path.lineTo(face.x[1], face.y[1])
            path.lineTo(face.x[2], face.y[2])
            path.lineTo(face.x[3], face.y[3])
            path.close()
            fill.color = face.color
            c.drawPath(path, fill)
            edge.color = Color.rgb(
                (Color.red(face.color) * 0.6f).toInt(),
                (Color.green(face.color) * 0.6f).toInt(),
                (Color.blue(face.color) * 0.6f).toInt()
            )
            c.drawPath(path, edge)
        }

        // Muzzle tip, for the flash
        val m = MUZZLES[weapon]
        val my2 = m[1] * cp + m[2] * sp
        val mz2 = -m[1] * sp + m[2] * cp
        val mxc = m[0] * cyw + mz2 * syw + px
        val myc = my2 + py
        val mzc = max(-m[0] * syw + mz2 * cyw + pz, 0.04f)
        muzzleX = cx + f * mxc / mzc
        muzzleY = cy - f * myc / mzc
        muzzleScale = f / mzc
    }

    companion object {
        private val FACE_CORNERS = arrayOf(
            intArrayOf(0, 1, 3, 2),
            intArrayOf(4, 6, 7, 5),
            intArrayOf(0, 4, 5, 1),
            intArrayOf(2, 3, 7, 6),
            intArrayOf(0, 2, 6, 4),
            intArrayOf(1, 5, 7, 3)
        )
        private val FACE_NORMALS = arrayOf(
            floatArrayOf(-1f, 0f, 0f),
            floatArrayOf(1f, 0f, 0f),
            floatArrayOf(0f, -1f, 0f),
            floatArrayOf(0f, 1f, 0f),
            floatArrayOf(0f, 0f, -1f),
            floatArrayOf(0f, 0f, 1f)
        )

        // Light from above, left and behind the player
        private val LIGHT_LEN = sqrt(0.45f * 0.45f + 0.80f * 0.80f + 0.40f * 0.40f)
        private val LIGHT_X = -0.45f / LIGHT_LEN
        private val LIGHT_Y = 0.80f / LIGHT_LEN
        private val LIGHT_Z = -0.40f / LIGHT_LEN

        // Each row is one box, in metres: x0, x1, y0, y1, z0, z1, red, green, blue, tilt in degrees.
        // x is right, y is up, z is forward along the barrel.
        private val PISTOL = floatArrayOf(
        -0.015f, 0.015f, 0.0f, 0.034f, 0.0f, 0.19f, 52f, 56f, 62f, 0f,
        -0.013f, 0.013f, -0.022f, 0.0f, 0.02f, 0.175f, 30f, 32f, 36f, 0f,
        -0.006f, 0.006f, 0.006f, 0.022f, 0.19f, 0.198f, 18f, 19f, 22f, 0f,
        -0.014f, 0.014f, -0.125f, -0.01f, 0.0f, 0.048f, 40f, 36f, 34f, 14f,
        -0.004f, 0.004f, -0.05f, -0.022f, 0.06f, 0.066f, 30f, 32f, 36f, 0f,
        -0.004f, 0.004f, -0.054f, -0.048f, 0.03f, 0.066f, 30f, 32f, 36f, 0f,
        -0.007f, -0.003f, 0.034f, 0.042f, 0.006f, 0.016f, 18f, 19f, 22f, 0f,
        0.003f, 0.007f, 0.034f, 0.042f, 0.006f, 0.016f, 18f, 19f, 22f, 0f,
        -0.002f, 0.002f, 0.034f, 0.041f, 0.176f, 0.186f, 18f, 19f, 22f, 0f,
        )
        private val RIFLE = floatArrayOf(
        -0.016f, 0.016f, -0.04f, 0.03f, -0.08f, 0.0f, 30f, 32f, 36f, 0f,
        -0.02f, 0.02f, -0.032f, 0.04f, 0.0f, 0.28f, 52f, 56f, 62f, 0f,
        -0.023f, 0.023f, -0.022f, 0.036f, 0.28f, 0.52f, 150f, 120f, 82f, 0f,
        -0.008f, 0.008f, 0.0f, 0.016f, 0.52f, 0.7f, 18f, 19f, 22f, 0f,
        -0.012f, 0.012f, -0.004f, 0.02f, 0.7f, 0.76f, 30f, 32f, 36f, 0f,
        -0.014f, 0.014f, -0.18f, -0.03f, 0.15f, 0.205f, 30f, 32f, 36f, -12f,
        -0.014f, 0.014f, -0.13f, -0.03f, 0.02f, 0.062f, 40f, 36f, 34f, 16f,
        -0.009f, 0.009f, 0.04f, 0.05f, 0.01f, 0.5f, 18f, 19f, 22f, 0f,
        -0.007f, 0.007f, 0.05f, 0.064f, 0.04f, 0.06f, 18f, 19f, 22f, 0f,
        -0.003f, 0.003f, 0.05f, 0.074f, 0.47f, 0.482f, 18f, 19f, 22f, 0f,
        -0.006f, 0.006f, -0.06f, -0.022f, 0.33f, 0.345f, 30f, 32f, 36f, 0f,
        )
        private val SNIPER = floatArrayOf(
        -0.018f, 0.018f, -0.05f, 0.034f, -0.08f, 0.0f, 60f, 68f, 50f, 0f,
        -0.021f, 0.021f, -0.034f, 0.036f, 0.0f, 0.32f, 82f, 92f, 66f, 0f,
        -0.019f, 0.019f, -0.026f, 0.026f, 0.32f, 0.56f, 60f, 68f, 50f, 0f,
        -0.009f, 0.009f, 0.0f, 0.018f, 0.56f, 0.98f, 18f, 19f, 22f, 0f,
        -0.015f, 0.015f, -0.006f, 0.024f, 0.98f, 1.05f, 30f, 32f, 36f, 0f,
        -0.013f, 0.013f, -0.085f, -0.034f, 0.15f, 0.215f, 30f, 32f, 36f, -6f,
        -0.014f, 0.014f, -0.13f, -0.034f, 0.02f, 0.062f, 40f, 36f, 34f, 16f,
        -0.007f, 0.007f, 0.036f, 0.058f, 0.06f, 0.08f, 18f, 19f, 22f, 0f,
        -0.007f, 0.007f, 0.036f, 0.058f, 0.25f, 0.27f, 18f, 19f, 22f, 0f,
        -0.013f, 0.013f, 0.058f, 0.084f, 0.03f, 0.33f, 30f, 32f, 36f, 0f,
        -0.017f, 0.017f, 0.054f, 0.088f, 0.0f, 0.05f, 18f, 19f, 22f, 0f,
        -0.02f, 0.02f, 0.051f, 0.091f, 0.33f, 0.42f, 18f, 19f, 22f, 0f,
        -0.005f, 0.005f, 0.084f, 0.096f, 0.16f, 0.185f, 18f, 19f, 22f, 0f,
        )
        private val MODELS = arrayOf(PISTOL, RIFLE, SNIPER)

        // Where each gun sits in front of the camera: x, y, z in metres, then yaw and pitch in degrees.
        private val POSES = arrayOf(
            floatArrayOf(0.14f, -0.125f, 0.29f, -4f, 4f),
            floatArrayOf(0.17f, -0.16f, 0.27f, -6f, 4f),
            floatArrayOf(0.18f, -0.18f, 0.28f, -6f, 4f)
        )

        // The tip of each barrel, in the gun's own coordinates.
        private val MUZZLES = arrayOf(
            floatArrayOf(0f, 0.014f, 0.198f),
            floatArrayOf(0f, 0.008f, 0.76f),
            floatArrayOf(0f, 0.009f, 1.05f)
        )
    }
}
