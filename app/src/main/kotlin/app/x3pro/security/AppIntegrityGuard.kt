package app.x3pro.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import app.x3pro.BuildConfig
import java.security.MessageDigest
import java.util.Locale

/**
 * Single runtime integrity and anti-tamper guard for release builds.
 * Debug builds bypass signature checks so local/CI debug testing works normally.
 */
object AppIntegrityGuard {

    private const val EXPECTED_PACKAGE = "com.lun.gx3pro"
    private const val DEBUG_KEYSTORE_SHA256 =
        "756ee5a7ea3cbb7e22b635834e1dc4463ce8d8997ba5275c936b826be992d2da"

    fun verifyOrExit(context: Context) {
        if (BuildConfig.DEBUG) return

        if (!isIntact(context)) {
            Process.killProcess(Process.myPid())
        }
    }

    fun isIntact(context: Context): Boolean {
        if (BuildConfig.DEBUG) return true

        if (context.packageName != EXPECTED_PACKAGE) return false

        val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable) return false

        val certs = currentSigningSha256(context)
        if (certs.isEmpty()) return false
        if (certs.any { it == DEBUG_KEYSTORE_SHA256 }) return false

        val expected = BuildConfig.RELEASE_SIG_SHA256
            .replace(":", "")
            .trim()
            .lowercase(Locale.ROOT)
        if (expected.isEmpty() || certs.none { it == expected }) {
            return false
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun currentSigningSha256(context: Context): List<String> {
        return try {
            val info = context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES
            )
            val signingInfo = info.signingInfo ?: return emptyList()
            val signatures = if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            } ?: return emptyList()

            val digest = MessageDigest.getInstance("SHA-256")
            signatures.map { sig ->
                digest.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
