package com.mikevols.star

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks the GitHub Releases page for a newer Star.apk, downloads it and opens the installer. */
object Updater {
    private const val LATEST = "https://api.github.com/repos/mikevols4200/star/releases/latest"

    /** Returns a message to show/say. Runs on a background thread. */
    fun check(ctx: Context, currentBuild: Int, onProgress: (String) -> Unit): String {
        val c = URL(LATEST).openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 15000; c.readTimeout = 20000
        if (c.responseCode != 200) return "I couldn't reach the update page right now."
        val rel = JSONObject(c.inputStream.bufferedReader().readText())
        val build = rel.optString("tag_name").removePrefix("build-").toIntOrNull() ?: return "I couldn't read the latest version."
        if (build <= currentBuild) return "You're on the newest version, build $currentBuild."
        val assets = rel.getJSONArray("assets")
        val url = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk") }?.optString("browser_download_url")
            ?: return "Build $build is out, but the app file isn't there yet. Try again in a minute."

        onProgress("Downloading build $build…")
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val file = File(dir, "Star-$build.apk")
        var conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        if (conn.responseCode in 300..399) conn = URL(conn.getHeaderField("Location")).openConnection() as HttpURLConnection
        conn.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }

        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "Build $build is downloaded. Turn on 'Allow from this source' for Star, come back, and tap Check for updates again."
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Build $build is ready. Tap Update on the screen that just opened."
    }
}
