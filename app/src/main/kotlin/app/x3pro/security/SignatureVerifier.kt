package app.x3pro.security

import android.content.Context
import android.content.pm.PackageManager
import app.x3pro.BuildConfig
import java.security.MessageDigest

/**
 * Runtime APK signing-certificate integrity check.
 *
 * Release builds must match the official [RELEASE_SHA256] certificate.
 * Debug builds additionally allow [DEBUG_SHA256] so CI debug artifacts and
 * local beta testing remain functional while blocking third-party repackaged APKs.
 */
object SignatureVerifier {

    private const val RELEASE_SHA256 =
        "6742C2A99A3D1CAF245348AF5BD1DBD969FA8D3F82611D279E9D5265CCC76C2B"

    private const val DEBUG_SHA256 =
        "756EE5A7EA3CBB7E22B635834E1DC4463CE8D8997BA5275C936B826BE992D2DA"

    fun verify(context: Context): Boolean {
        val current = currentCertSha256(context) ?: return false
        if (current.equals(RELEASE_SHA256, ignoreCase = true)) return true
        if (BuildConfig.DEBUG && current.equals(DEBUG_SHA256, ignoreCase = true)) return true
        return false
    }

    fun currentCertSha256(context: Context): String? = runCatching {
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_SIGNING_CERTIFICATES,
        )
        val signers = pkgInfo.signingInfo?.apkContentsSigners ?: return null
        if (signers.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray())
        digest.joinToString("") { "%02X".format(it) }
    }.getOrNull()
}
