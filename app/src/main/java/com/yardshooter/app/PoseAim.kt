package com.yardshooter.app

import android.graphics.Bitmap
import android.graphics.PointF
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import kotlin.math.hypot
import kotlin.math.max

/**
 * Watches the camera and works out whether a human body is under the crosshair
 * (the centre of the picture).
 *
 * The detector shrinks every picture before it looks at it, so someone on the far
 * side of the yard is too small to find in the full frame. To get range, frames
 * take turns at three zoom levels: the whole picture, the middle half, and the
 * middle quarter. Close players are found in the whole picture, far players in
 * the zoomed ones. The crosshair is the centre of all three.
 */
class PoseAim : ImageAnalysis.Analyzer {

    enum class Zone { NONE, BODY, HEAD }

    private val crops = floatArrayOf(1f, 0.5f, 0.25f)

    // One detector per zoom level, so each one tracks its own steady stream of frames.
    private val detectors: List<PoseDetector> = crops.map {
        PoseDetection.getClient(
            PoseDetectorOptions.Builder()
                .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
                .build()
        )
    }

    private val lock = Any()
    private val zoneAt = Array(crops.size) { Zone.NONE }
    private val timeAt = LongArray(crops.size)
    private val lookAt = arrayOfNulls<FloatArray>(crops.size)
    private var frame = 0

    /** What is under the crosshair right now, using results no older than [maxAgeMs]. */
    fun current(maxAgeMs: Long): Zone {
        val now = SystemClock.elapsedRealtime()
        var best = Zone.NONE
        synchronized(lock) {
            for (i in crops.indices) {
                if (now - timeAt[i] <= maxAgeMs && zoneAt[i].ordinal > best.ordinal) {
                    best = zoneAt[i]
                }
            }
        }
        return best
    }

    /**
     * The look (clothing colours) of the body under the crosshair, from the newest result no
     * older than [maxAgeMs]. Null if no body is there, or not enough of it is in view to tell.
     */
    fun currentLook(maxAgeMs: Long): FloatArray? {
        val now = SystemClock.elapsedRealtime()
        var best: FloatArray? = null
        var bestTime = 0L
        synchronized(lock) {
            for (i in crops.indices) {
                val look = lookAt[i] ?: continue
                if (zoneAt[i] != Zone.NONE && now - timeAt[i] <= maxAgeMs && timeAt[i] > bestTime) {
                    best = look
                    bestTime = timeAt[i]
                }
            }
        }
        return best
    }

    override fun analyze(image: ImageProxy) {
        val level = frame % crops.size
        frame++
        val rotation = image.imageInfo.rotationDegrees

        val full: Bitmap = try {
            image.toBitmap()
        } catch (e: Exception) {
            image.close()
            return
        }
        image.close()

        val f = crops[level]
        val input: Bitmap = if (f >= 1f) {
            full
        } else {
            val w = max(2, (full.width * f).toInt())
            val h = max(2, (full.height * f).toInt())
            Bitmap.createBitmap(full, (full.width - w) / 2, (full.height - h) / 2, w, h)
        }

        // The detector answers in the upright picture, so swap the sides if the sensor is turned.
        val uprightW = if (rotation % 180 == 0) input.width else input.height
        val uprightH = if (rotation % 180 == 0) input.height else input.width

        var zone = Zone.NONE
        var look: FloatArray? = null
        try {
            // Blocking here is fine: this runs on the camera analysis thread, not the main thread.
            val pose = Tasks.await(detectors[level].process(InputImage.fromBitmap(input, rotation)))
            zone = hitZone(pose, uprightW / 2f, uprightH / 2f)
            // Only when someone is in the crosshair: note what they're wearing, to tell players apart.
            if (zone != Zone.NONE) look = Signature.compute(input, rotation, pose)
        } catch (e: Exception) {
            zone = Zone.NONE
        }

        synchronized(lock) {
            zoneAt[level] = zone
            lookAt[level] = look
            timeAt[level] = SystemClock.elapsedRealtime()
        }

        if (input !== full) input.recycle()
        full.recycle()
    }

    fun close() {
        detectors.forEach { it.close() }
    }

    /** Is the point (cx, cy) on the detected body, and is it the head? */
    private fun hitZone(pose: Pose, cx: Float, cy: Float): Zone {
        fun lm(type: Int): PointF? {
            val l = pose.getPoseLandmark(type) ?: return null
            return if (l.inFrameLikelihood >= MIN_LIKELIHOOD) l.position else null
        }

        val ls = lm(PoseLandmark.LEFT_SHOULDER)
        val rs = lm(PoseLandmark.RIGHT_SHOULDER)
        val lh = lm(PoseLandmark.LEFT_HIP)
        val rh = lm(PoseLandmark.RIGHT_HIP)

        val midS = mid(ls, rs)
        val midH = mid(lh, rh)
        val shoulderW = if (ls != null && rs != null) dist(ls, rs) else 0f
        val torsoLen = if (midS != null && midH != null) dist(midS, midH) else 0f

        // A body-sized ruler in pixels. Shoulder width collapses when someone is
        // side-on, so the torso length backs it up.
        val scale = max(shoulderW, torsoLen * 0.6f)
        if (scale < 4f) return Zone.NONE

        // Head: a circle around the nose (or between the ears if the nose is hidden).
        val head = lm(PoseLandmark.NOSE) ?: mid(lm(PoseLandmark.LEFT_EAR), lm(PoseLandmark.RIGHT_EAR))
        if (head != null && hypot(cx - head.x, cy - head.y) <= scale * 0.38f) return Zone.HEAD

        // Torso
        if (near(cx, cy, midS, midH, scale * 0.55f)) return Zone.BODY
        if (near(cx, cy, ls, rs, scale * 0.30f)) return Zone.BODY
        if (near(cx, cy, lh, rh, scale * 0.30f)) return Zone.BODY
        if (near(cx, cy, ls, lh, scale * 0.25f)) return Zone.BODY
        if (near(cx, cy, rs, rh, scale * 0.25f)) return Zone.BODY

        // Arms
        val le = lm(PoseLandmark.LEFT_ELBOW)
        val re = lm(PoseLandmark.RIGHT_ELBOW)
        val lw = lm(PoseLandmark.LEFT_WRIST)
        val rw = lm(PoseLandmark.RIGHT_WRIST)
        if (near(cx, cy, ls, le, scale * 0.18f)) return Zone.BODY
        if (near(cx, cy, le, lw, scale * 0.18f)) return Zone.BODY
        if (near(cx, cy, rs, re, scale * 0.18f)) return Zone.BODY
        if (near(cx, cy, re, rw, scale * 0.18f)) return Zone.BODY

        // Legs
        val lk = lm(PoseLandmark.LEFT_KNEE)
        val rk = lm(PoseLandmark.RIGHT_KNEE)
        val la = lm(PoseLandmark.LEFT_ANKLE)
        val ra = lm(PoseLandmark.RIGHT_ANKLE)
        if (near(cx, cy, lh, lk, scale * 0.25f)) return Zone.BODY
        if (near(cx, cy, lk, la, scale * 0.22f)) return Zone.BODY
        if (near(cx, cy, rh, rk, scale * 0.25f)) return Zone.BODY
        if (near(cx, cy, rk, ra, scale * 0.22f)) return Zone.BODY

        return Zone.NONE
    }

    private fun mid(a: PointF?, b: PointF?): PointF? {
        if (a == null || b == null) return null
        return PointF((a.x + b.x) / 2f, (a.y + b.y) / 2f)
    }

    private fun dist(a: PointF, b: PointF): Float = hypot(a.x - b.x, a.y - b.y)

    /** True if (px, py) is within [radius] of the line from a to b. */
    private fun near(px: Float, py: Float, a: PointF?, b: PointF?, radius: Float): Boolean {
        if (a == null || b == null) return false
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len2 = dx * dx + dy * dy
        val t = if (len2 <= 0f) 0f else (((px - a.x) * dx + (py - a.y) * dy) / len2).coerceIn(0f, 1f)
        val nx = a.x + t * dx
        val ny = a.y + t * dy
        return hypot(px - nx, py - ny) <= radius
    }

    companion object {
        private const val MIN_LIKELIHOOD = 0.5f
    }
}
