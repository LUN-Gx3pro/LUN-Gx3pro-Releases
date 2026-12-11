package app.x3pro.update

import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import app.x3pro.BuildConfig
import app.x3pro.R
import app.x3pro.diagnostics.DiagnosticLogger
import app.x3pro.settings.AppSettings
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object UpdateChecker {

    private const val OWNER = "LUN-Gx3pro"
    private const val REPO = "LUN-Gx3pro-Releases"
    private const val DEV_RELEASE_TAG = "dev"
    private const val CHANNEL_ID = "app_updates"
    private const val NOTIFICATION_ID = 4

    private data class UpdateInfo(val title: String, val htmlUrl: String, val apkUrl: String?)

    private fun logger(context: Context) = DiagnosticLogger(context, "update-checker")

    fun checkIfDue(context: Context) {
        if (!AppSettings.updateAutoCheck(context)) return
        checkNow(context, manual = false)
    }

    fun checkNow(context: Context, manual: Boolean) {
        Thread({
            val result = runCatching {
                when (AppSettings.updateChannel(context)) {
                    AppSettings.UpdateChannel.STABLE -> checkStable(context)
                    AppSettings.UpdateChannel.DEV -> checkDev(context)
                }
            }
            val outcome = result.getOrNull()
            logger(context).log("update check (${AppSettings.updateChannel(context)}): ${result.exceptionOrNull() ?: outcome ?: "up to date"}")
            Handler(Looper.getMainLooper()).post {
                when {
                    result.isFailure -> if (manual) toast(context, context.getString(R.string.ui_update_check_failed, result.exceptionOrNull()?.message.orEmpty()))
                    outcome != null -> promptUpdate(context, outcome)
                    manual -> toast(context, context.getString(
                        if (AppSettings.updateChannel(context) == AppSettings.UpdateChannel.DEV) R.string.ui_update_latest_dev else R.string.ui_update_latest_release,
                    ))
                }
            }
        }, "UpdateChecker").start()
    }

    private fun checkStable(context: Context): UpdateInfo? {
        val body = get("https://api.github.com/repos/$OWNER/$REPO/releases/latest") ?: return null
        val json = JSONObject(body)
        val tag = json.getString("tag_name").removePrefix("v").removePrefix("V")
        if (tag == BuildConfig.VERSION_NAME) return null
        if (BuildConfig.VERSION_NAME.contains("beta", ignoreCase = true)) return null
        return UpdateInfo(context.getString(R.string.ui_update_available, tag), json.getString("html_url"), apkAssetUrl(json))
    }

    private fun checkDev(context: Context): UpdateInfo? {
        val releaseBody = get("https://api.github.com/repos/$OWNER/$REPO/releases/tags/$DEV_RELEASE_TAG") ?: return null
        val release = JSONObject(releaseBody)
        val refBody = get("https://api.github.com/repos/$OWNER/$REPO/git/ref/tags/$DEV_RELEASE_TAG") ?: return null
        val sha = JSONObject(refBody).getJSONObject("object").getString("sha").take(BuildConfig.GIT_SHA.length)
        if (sha == BuildConfig.GIT_SHA || BuildConfig.GIT_SHA == "unknown") return null
        return UpdateInfo(context.getString(R.string.ui_update_dev_updated, sha), release.getString("html_url"), apkAssetUrl(release))
    }

    private fun apkAssetUrl(release: JSONObject): String? {
        val assets = release.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            if (asset.getString("name").endsWith(".apk")) return asset.getString("browser_download_url")
        }
        return null
    }

    private fun get(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        return try {
            when (conn.responseCode) {
                in 200..299 -> conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                404 -> null
                else -> error("HTTP ${conn.responseCode}")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun toast(context: Context, text: String) =
        Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()

    private fun promptUpdate(context: Context, info: UpdateInfo) {
        notify(context, info)
        val activity = context as? android.app.Activity ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(info.title)
            .setMessage(
                activity.getString(if (info.apkUrl != null) R.string.ui_update_download_prompt else R.string.ui_update_no_apk),
            )
            .setPositiveButton(R.string.ui_update_download) { _, _ ->
                if (info.apkUrl != null) downloadAndInstall(activity, info.apkUrl, info.title, info.htmlUrl)
                else openPage(activity, info.htmlUrl)
            }
            .setNegativeButton(R.string.ui_update_later, null)
            .show()
    }

    private fun openPage(context: Context, url: String) =
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun openWithRedirects(startUrl: String): HttpURLConnection {
        var current = startUrl
        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", "LUN-Gx3pro-Updater")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) error("Empty redirect")
                current = loc
            } else {
                return conn
            }
        }
        error("Too many redirects")
    }

    private fun downloadAndInstall(activity: android.app.Activity, apkUrl: String, title: String, fallbackUrl: String) {
        val appCtx = activity.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !appCtx.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("إذن التثبيت مطلوب")
                .setMessage("لتثبيت التحديث تلقائياً، فعّل خيار السماح بتثبيت التطبيقات من هذا المصدر ثم أعد الضغط على تحديث.")
                .setPositiveButton("فتح الإعدادات") { _, _ ->
                    runCatching {
                        activity.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${appCtx.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
                .setNeutralButton("تحميل بالمتصفح") { _, _ -> openPage(appCtx, apkUrl) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }

        val main = Handler(Looper.getMainLooper())
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 24)
        }
        val statusTv = TextView(activity).apply {
            text = "جاري بدء التحميل..."
            setTextColor(android.graphics.Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, 20)
        }
        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 100
            progress = 0
        }
        container.addView(statusTv)
        container.addView(progressBar)

        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val dialog = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setView(container)
            .setCancelable(false)
            .setNegativeButton(android.R.string.cancel) { _, _ -> cancelled.set(true) }
            .setNeutralButton("المتصفح") { _, _ ->
                cancelled.set(true)
                openPage(appCtx, apkUrl)
            }
            .show()

        Thread({
            val dir = File(appCtx.getExternalFilesDir(null), "updates").apply { mkdirs() }
            val dest = File(dir, "update.apk")
            dest.delete()
            val res = runCatching {
                val conn = openWithRedirects(apkUrl)
                try {
                    if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
                    val total = conn.contentLengthLong
                    val buf = ByteArray(16 * 1024)
                    var readTotal = 0L
                    var lastUi = 0L
                    conn.inputStream.use { input ->
                        FileOutputStream(dest).use { output ->
                            while (!cancelled.get()) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                readTotal += n
                                val now = System.currentTimeMillis()
                                if (now - lastUi >= 200L) {
                                    lastUi = now
                                    val mbRead = readTotal / (1024f * 1024f)
                                    val pct = if (total > 0) ((readTotal * 100) / total).toInt().coerceIn(0, 100) else 0
                                    val msg = if (total > 0) {
                                        val mbTotal = total / (1024f * 1024f)
                                        String.format(java.util.Locale.US, "%.1f / %.1f MB (%d%%)", mbRead, mbTotal, pct)
                                    } else {
                                        String.format(java.util.Locale.US, "%.1f MB", mbRead)
                                    }
                                    main.post {
                                        if (dialog.isShowing) {
                                            progressBar.isIndeterminate = total <= 0
                                            progressBar.progress = pct
                                            statusTv.text = msg
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (cancelled.get()) return@runCatching false
                    if (!dest.exists() || dest.length() == 0L) error("Empty file")
                    true
                } finally {
                    conn.disconnect()
                }
            }
            main.post {
                runCatching { if (dialog.isShowing) dialog.dismiss() }
                if (cancelled.get()) {
                    dest.delete()
                    return@post
                }
                if (res.getOrNull() == true) {
                    runCatching {
                        val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", dest)
                        val install = Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        appCtx.startActivity(install)
                    }.onFailure {
                        logger(appCtx).log("install launch failed: $it")
                        openPage(appCtx, apkUrl)
                    }
                } else {
                    logger(appCtx).log("in-app download failed: ${res.exceptionOrNull()}")
                    toast(appCtx, appCtx.getString(R.string.ui_update_download_failed))
                    openPage(appCtx, fallbackUrl)
                }
            }
        }, "UpdateDownloader").start()
        logger(appCtx).log("downloading update APK directly from $apkUrl")
    }

    private fun notify(context: Context, info: UpdateInfo) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.ui_update_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val targetUrl = info.apkUrl ?: info.htmlUrl
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pendingIntent = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(app.x3pro.R.drawable.ic_tile_settings)
            .setContentTitle(info.title)
            .setContentText(context.getString(R.string.ui_update_tap_to_install))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}
