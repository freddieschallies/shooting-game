package com.yardshooter.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Auto-update: when the app opens it asks GitHub for the newest release of its own
 * repo. If that build is newer than this one, it offers to download and install it.
 * Release tags look like v0.1.57, where the last number is the build number.
 */
object Updater {

    fun check(activity: Activity) {
        val repo = BuildConfig.UPDATE_REPO
        if (repo.isEmpty()) return

        thread {
            try {
                val conn = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                if (conn.responseCode != 200) return@thread

                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val tag = json.optString("tag_name")
                val remote = tag.substringAfterLast('.').toIntOrNull() ?: return@thread
                if (remote <= BuildConfig.VERSION_CODE) return@thread

                val assets = json.optJSONArray("assets") ?: return@thread
                var found: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    if (asset.optString("name").endsWith(".apk")) {
                        found = asset.optString("browser_download_url")
                        break
                    }
                }
                val apkUrl = found ?: return@thread

                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    AlertDialog.Builder(activity)
                        .setTitle("Update available")
                        .setMessage("Version ${tag.removePrefix("v")} is ready. Install it now?")
                        .setPositiveButton("Update now") { _, _ -> download(activity, apkUrl) }
                        .setNegativeButton("Later", null)
                        .show()
                }
            } catch (e: Exception) {
                // No signal or GitHub unreachable: just carry on with the version installed.
            }
        }
    }

    private fun download(activity: Activity, apkUrl: String) {
        Toast.makeText(activity, "Downloading update…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val file = File(activity.cacheDir, "update.apk")
                val conn = URL(apkUrl).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.inputStream.use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }

                val uri = FileProvider.getUriForFile(activity, BuildConfig.APPLICATION_ID + ".files", file)
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                activity.runOnUiThread { activity.startActivity(intent) }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "Update failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
