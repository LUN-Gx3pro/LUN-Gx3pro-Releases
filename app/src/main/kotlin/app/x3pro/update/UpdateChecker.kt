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
import android.widget.Toast
import androidx.core.app.NotificationCompat
import app.x3pro.BuildConfig
import app.x3pro.R
import app.x3pro.diagnostics.DiagnosticLogger
import app.x3pro.settings.AppSettings
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object UpdateChecker {

    private const val OWNER = "LUN-Gx3pro"
    private const val REPO = "LUN-Gx3pro-Releases"
    private const val DEV_RELEASE_TAG = "dev"
    private const val CHANNEL_ID = "app_updates"
    private const val NOTIFICATION_ID = 4

    private data class UpdateInfo(val title: String, val htmlUrl: String)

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
        return UpdateInfo(context.getString(R.string.ui_update_available, tag), json.getString("html_url"))
    }

    private fun checkDev(context: Context): UpdateInfo? {
        val releaseBody = get("https://api.github.com/repos/$OWNER/$REPO/releases/tags/$DEV_RELEASE_TAG") ?: return null
        val release = JSONObject(releaseBody)
        val refBody = get("https://api.github.com/repos/$OWNER/$REPO/git/ref/tags/$DEV_RELEASE_TAG") ?: return null
        val sha = JSONObject(refBody).getJSONObject("object").getString("sha").take(BuildConfig.GIT_SHA.length)
        if (sha == BuildConfig.GIT_SHA || BuildConfig.GIT_SHA == "unknown") return null
        return UpdateInfo(context.getString(R.string.ui_update_dev_updated, sha), release.getString("html_url"))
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
            .setMessage(activity.getString(R.string.ui_update_download_prompt))
            .setPositiveButton(R.string.ui_update_download) { _, _ ->
                openPage(activity, info.htmlUrl)
            }
            .setNegativeButton(R.string.ui_update_later, null)
            .show()
    }

    private fun openPage(context: Context, url: String) =
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun notify(context: Context, info: UpdateInfo) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.ui_update_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(info.htmlUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
