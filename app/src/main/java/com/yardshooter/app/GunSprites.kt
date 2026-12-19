package com.yardshooter.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint

/**
 * Draws the gun in your hands, in the lower right of the screen.
 *
 * The three guns are pictures rendered ahead of time from 3D models (see tools/gun-art),
 * as seen by a player holding the gun, on a reference screen of REF_W x REF_H. Here the
 * picture is scaled to the real screen and nudged about for recoil, sway, reloading and
 * swapping guns. Each picture carries extra gun below and to the right of the reference
 * screen, so nothing runs out when the gun kicks up.
 */
class GunSprites(context: Context, private val density: Float) {

    private val bitmaps: Array<Bitmap?>
    private val matrix = Matrix()
    private val point = FloatArray(2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** Where the muzzle ended up on screen after the last draw, for the muzzle flash. */
    var muzzleX = 0f
        private set
    var muzzleY = 0f
        private set

    /** Screen pixels per metre at the muzzle, to size the flash. */
    var muzzleScale = 0f
        private set

    init {
        val options = BitmapFactory.Options().apply { inScaled = false }
        // Hip views in Weapon order, then the down-the-sights views of the pistol and rifle.
        val ids = intArrayOf(
            R.drawable.gun_pistol, R.drawable.gun_rifle, R.drawable.gun_sniper,
            R.drawable.gun_pistol_ads, R.drawable.gun_rifle_ads
        )
        bitmaps = Array(ids.size) { i ->
            try {
                BitmapFactory.decodeResource(context.resources, ids[i], options)
            } catch (e: Throwable) {
                null
            }
        }
    }

    /**
     * @param weapon index in Weapon order
     * @param kick 0..1 recoil: the gun jumps back toward you and the muzzle climbs
     * @param drop 0..1 lowers the gun off the bottom of the screen
     * @param swayX, swayY a slow drift in pixels
     * @param sights true to show the gun held up to the eye, looking down the sights (pistol and rifle)
     */
    fun draw(c: Canvas, w: Float, h: Float, weapon: Int, kick: Float, drop: Float, swayX: Float, swayY: Float, sights: Boolean) {
        val index = if (sights && weapon < SIGHT_VIEWS) FIRST_SIGHT_VIEW + weapon else weapon
        val bitmap = bitmaps[index] ?: return
        val place = PLACES[index]
        val raised = index >= FIRST_SIGHT_VIEW
        val s = h / REF_H
        // The middle of the reference screen sits on the middle of the real one.
        val left = w / 2f - REF_W / 2f * s + place[0] * s
        val top = place[1] * s

        matrix.reset()
        matrix.postScale(s, s)
        matrix.postTranslate(left, top)
        val grow: Float
        if (raised) {
            // Up at the eye the gun is dead centre: recoil pushes it straight back and bumps it up.
            grow = 1f + 0.04f * kick
            matrix.postScale(grow, grow, w / 2f, h / 2f)
            matrix.postTranslate(swayX * 0.3f, swayY * 0.3f - 9f * density * kick + drop * h * 0.95f)
        } else {
            // Recoil: closer to the eye means bigger, and the muzzle swings up about the grip.
            grow = 1f + 0.05f * kick
            matrix.postScale(grow, grow, w / 2f, h / 2f)
            matrix.postRotate(2.5f * kick - 5f * drop, w * 0.86f, h * 1.05f)
            matrix.postTranslate(swayX + 5f * density * kick, swayY + drop * h * 0.80f)
        }

        c.drawBitmap(bitmap, matrix, paint)

        point[0] = place[2] - place[0]
        point[1] = place[3] - place[1]
        matrix.mapPoints(point)
        muzzleX = point[0]
        muzzleY = point[1]
        muzzleScale = place[4] * s * grow
    }

    companion object {
        // The reference screen the pictures were rendered for.
        private const val REF_W = 2340.0f
        private const val REF_H = 1080.0f

        // Rows of PLACES from here on are the down-the-sights views, for the first SIGHT_VIEWS weapons.
        private const val FIRST_SIGHT_VIEW = 3
        private const val SIGHT_VIEWS = 2

        // Per picture (pistol, rifle, sniper, pistol sights, rifle sights), in reference-screen pixels: left and top of the picture, muzzle x and y,
        // and pixels per metre at the muzzle. Written out by tools/gun-art/build.py.
        private val PLACES = arrayOf(
            floatArrayOf(1388f, 657f, 1412.9f, 700.8f, 2470.1f),
            floatArrayOf(1271f, 634f, 1283.1f, 648.7f, 1068.6f),
            floatArrayOf(1227f, 617f, 1238.6f, 627.4f, 857.8f),
            floatArrayOf(1031f, 524f, 1170.0f, 591.1f, 2791.8f),
            floatArrayOf(701f, 246f, 1170.0f, 641.1f, 1465.7f),
        )
    }
}
