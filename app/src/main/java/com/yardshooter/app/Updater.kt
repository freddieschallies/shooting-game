package com.yardshooter.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.SystemClock
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Auto-update. The game asks GitHub for the newest release of its own repo (the repo
 * has to be public). If that build is newer than this one, it offers to download it
 * and hands it to Android to install over the top. Android always asks the player to
 * confirm an install, so it can't be fully silent.
 *
 * It checks by itself when the game opens or comes back to the front, and the start
 * screen has a "Check for updates" button that says what it found.
 *
 * Release tags look like v0.1.57, where the last number is the build number.
 */
object Updater {

    private var lastCheck = 0L
    private var busy = false

    /**
     * @param manual the player tapped the button: skip the ten-minute wait and report every outcome
     * @param report where to show what happened (the status line on the start screen)
     */
    fun check(activity: Activity, manual: Boolean = false, report: ((String) -> Unit)? = null) {
        val repo = BuildConfig.UPDATE_REPO
        if (repo.isEmpty()) {
            if (manual) report?.invoke("This build has no update address.")
            return
        }
        if (busy) return
        // By itself: at most once every ten minutes, so GitHub isn't asked every time the screen comes back.
        val now = SystemClock.elapsedRealtime()
        if (!manual && lastCheck != 0L && now - lastCheck < 10 * 60 * 1000L) return
        lastCheck = now
        if (manual) report?.invoke("Checking for updates…")

        fun say(text: String) {
            if (manual) activity.runOnUiThread { report?.invoke(text) }
        }

        thread {
            try {
                val conn = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val code = conn.responseCode
                if (code != 200) {
                    say(
                        when (code) {
                            403, 429 -> "GitHub is busy on this connection. Try again in a few minutes, or on Wi-Fi."
                            404 -> "No published version found."
                            else -> "Couldn't check for updates (GitHub said $code)."
                        }
                    )
                    return@thread
                }

                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val tag = json.optString("tag_name")
                val remote = tag.substringAfterLast('.').toIntOrNull()
                if (remote == null) {
                    say("Couldn't read the newest version number.")
                    return@thread
                }
                if (remote <= BuildConfig.VERSION_CODE) {
                    say("You're on the newest version (" + BuildConfig.VERSION_NAME + ").")
                    return@thread
                }

                val assets = json.optJSONArray("assets")
                var found: String? = null
                var size = 0L
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        if (asset.optString("name").endsWith(".apk")) {
                            found = asset.optString("browser_download_url")
                            size = asset.optLong("size", 0L)
                            break
                        }
                    }
                }
                val apkUrl = found
                if (apkUrl == null) {
                    say("Version ${tag.removePrefix("v")} is out, but its download isn't up yet. Try again in a minute.")
                    return@thread
                }

                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    report?.takeIf { manual }?.invoke("Version ${tag.removePrefix("v")} is available.")
                    busy = true
                    val megabytes = if (size > 0L) " (" + (size / 1_000_000L) + " MB)" else ""
                    AlertDialog.Builder(activity)
                        .setTitle("Update available")
                        .setMessage("Version ${tag.removePrefix("v")} is ready$megabytes. You have ${BuildConfig.VERSION_NAME}. Install it now?")
                        .setPositiveButton("Update now") { _, _ -> download(activity, apkUrl, size, report) }
                        .setNegativeButton("Later") { _, _ -> busy = false }
                        .setOnCancelListener { busy = false }
                        .show()
                }
            } catch (e: Exception) {
                // No signal or GitHub unreachable. Quiet unless the player asked.
                say("Couldn't check for updates: no connection.")
            }
        }
    }

    /** Downloads the new APK with a progress bar, then hands it to Android to install. */
    private fun download(activity: Activity, apkUrl: String, expectedSize: Long, report: ((String) -> Unit)?) {
        val density = activity.resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val label = TextView(activity).apply {
            text = "Starting…"
            gravity = Gravity.CENTER
        }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = expectedSize <= 0L
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
            addView(label)
            addView(bar)
        }
        val cancelled = AtomicBoolean(false)
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Downloading update")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> cancelled.set(true) }
            .show()

        thread {
            try {
                val file = File(activity.cacheDir, "update.apk")
                val conn = URL(apkUrl).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                val total = if (conn.contentLengthLong > 0L) conn.contentLengthLong else expectedSize
                var done = 0L
                var shown = -1
                conn.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (!cancelled.get()) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            val percent = if (total > 0L) (done * 100L / total).toInt() else -1
                            if (percent != shown) {
                                shown = percent
                                val mb = done / 1_000_000L
                                activity.runOnUiThread {
                                    if (percent >= 0) bar.progress = percent
                                    label.text = if (percent >= 0) "$percent%   ($mb MB)" else "$mb MB"
                                }
                            }
                        }
                    }
                }
                if (cancelled.get()) {
                    file.delete()
                    activity.runOnUiThread {
                        busy = false
                        report?.invoke("Update cancelled.")
                    }
                    return@thread
                }

                val uri = FileProvider.getUriForFile(activity, BuildConfig.APPLICATION_ID + ".files", file)
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                activity.runOnUiThread {
                    busy = false
                    dialog.dismiss()
                    report?.invoke("Downloaded. Tap Install when Android asks.")
                    try {
                        activity.startActivity(intent)
                    } catch (e: Exception) {
                        report?.invoke("Downloaded, but the installer wouldn't open: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    busy = false
                    dialog.dismiss()
                    report?.invoke("The download failed: ${e.message}")
                }
            }
        }
    }
}
