package app.x3pro.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import app.x3pro.settings.AppSettings
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Manages downloadable / user-imported theme, icon, and wallpaper packs (.zip)
 * matching the standard structure hosted on https://lun-gx3pro.github.io/themes/.
 *
 * Pack layout inside ZIP:
 * - manifest.json  (id, name, type, version, accentColor, wallpaper, iconsDir, wallpapersDir)
 * - icons/<key>.png (youtube, drama, radio, quran, assistant, settings, readings, prayer)
 * - wallpaper.jpg / wallpaper.png  OR  wallpapers/ folder
 */
object ThemePackManager {

    private const val CATALOG_URL = "https://lun-gx3pro.github.io/themes/catalog.json"
    private const val SITE_BASE_URL = "https://lun-gx3pro.github.io/"
    private const val MAX_ENTRY_BYTES = 12 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 32 * 1024 * 1024

    data class CustomPack(
        val id: String,
        val name: String,
        val type: String,
        val accentColor: String?,
        val iconCount: Int,
    )

    data class RemotePack(
        val id: String,
        val name: String,
        val subtitle: String,
        val type: String,
        val sizeKb: Int,
        val downloadUrl: String,
        val sha256: String = "",
    )

    data class ImportResult(
        val ok: Boolean,
        val packId: String? = null,
        val packName: String? = null,
        val iconCount: Int = 0,
        val wallpaperCount: Int = 0,
        val error: String? = null,
    )

    private val iconCache = object : LruCache<String, Bitmap>(48) {}

    fun packsRoot(context: Context): File =
        File(context.filesDir, "theme_packs").apply { if (!exists()) mkdirs() }

    fun isCustomTheme(themeId: String): Boolean = themeId.startsWith("pack:")

    fun listCustomPacks(context: Context): List<CustomPack> {
        val dirs = packsRoot(context).listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val manifestFile = File(dir, "manifest.json")
            val iconsDir = File(dir, "icons")
            val iconFiles = iconsDir.listFiles()?.count { isImageFile(it.name) } ?: 0
            if (iconFiles == 0) return@mapNotNull null
            val json = runCatching { JSONObject(manifestFile.readText()) }.getOrNull()
            val id = dir.name // never trust the id written inside the pack
            val name = json?.optString("name")?.takeIf { it.isNotBlank() } ?: id
            val type = json?.optString("type")?.takeIf { it.isNotBlank() } ?: "icons"
            val accent = json?.optString("accentColor")?.takeIf { it.isNotBlank() }
            CustomPack(id = id, name = name, type = type, accentColor = accent, iconCount = iconFiles)
        }.sortedBy { it.name.lowercase() }
    }

    fun resolveCustomIcon(context: Context, key: String, themeId: String): Drawable? {
        if (!isCustomTheme(themeId)) return null
        val packId = themeId.removePrefix("pack:")
        val cacheKey = "$packId:$key"
        iconCache.get(cacheKey)?.let { cached ->
            return BitmapDrawable(context.resources, cached)
        }
        val iconsDir = File(packDirFor(packsRoot(context), packId) ?: return null, "icons")
        if (!iconsDir.isDirectory) return null
        val baseKey = key.removePrefix("tile_")
        val keys = listOf(key, "tile_$baseKey", baseKey).distinct()
        val exts = listOf("png", "webp", "jpg", "jpeg")
        val candidate = keys.flatMap { k -> exts.map { ext -> File(iconsDir, "$k.$ext") } }
            .firstOrNull { it.isFile } ?: return null

        val bmp = decodeBoundedBitmap(candidate, 256) ?: return null
        iconCache.put(cacheKey, bmp)
        return BitmapDrawable(context.resources, bmp)
    }

    fun deletePack(context: Context, themeId: String): Boolean {
        val packId = themeId.removePrefix("pack:")
        val dir = packDirFor(packsRoot(context), packId) ?: return false
        val ok = if (dir.exists()) dir.deleteRecursively() else false
        iconCache.evictAll()
        if (AppSettings.iconTheme(context) == "pack:$packId") {
            AppSettings.setIconTheme(context, "classic")
        }
        return ok
    }

    fun importFromStream(context: Context, input: InputStream): ImportResult {
        return runCatching {
            val entries = linkedMapOf<String, ByteArray>()
            var totalBytes = 0
            ZipInputStream(input.buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory) {
                        val cleanName = entry.name.replace('\\', '/').trimStart('/')
                        if (cleanName.contains("..") || cleanName.startsWith("/")) {
                            error("Invalid zip path: $cleanName")
                        }
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var entryBytes = 0
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            entryBytes += n
                            totalBytes += n
                            if (entryBytes > MAX_ENTRY_BYTES || totalBytes > MAX_TOTAL_BYTES) {
                                error("Pack exceeds size limit")
                            }
                            out.write(buf, 0, n)
                        }
                        entries[cleanName] = out.toByteArray()
                    }
                    zis.closeEntry()
                }
            }

            val manifestRaw = entries["manifest.json"]?.toString(Charsets.UTF_8)
            val manifest = manifestRaw?.let { runCatching { JSONObject(it) }.getOrNull() }
            val rawId = manifest?.optString("id")?.takeIf { it.isNotBlank() }
                ?: "custom_${System.currentTimeMillis()}"
            val packId = rawId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val packName = manifest?.optString("name")?.takeIf { it.isNotBlank() } ?: packId
            val accentColor = manifest?.optString("accentColor")?.takeIf { it.isNotBlank() }

            // 1. Extract icons
            val iconEntries = entries.filterKeys { path ->
                val lower = path.lowercase()
                (lower.startsWith("icons/") || !lower.contains('/')) &&
                    isImageFile(lower) &&
                    !lower.startsWith("wallpaper")
            }

            var iconCount = 0
            if (iconEntries.isNotEmpty()) {
                val packDir = File(packsRoot(context), packId)
                if (packDir.exists()) packDir.deleteRecursively()
                val iconsDir = File(packDir, "icons").apply { mkdirs() }
                val packCanon = packDir.canonicalPath
                iconEntries.forEach { (path, bytes) ->
                    val fileName = path.substringAfterLast('/').lowercase()
                    val dest = File(iconsDir, fileName)
                    if (!dest.canonicalPath.startsWith(packCanon)) error("Path escape blocked")
                    dest.writeBytes(bytes)
                    iconCount++
                }
                val manifestOut = (manifest ?: JSONObject().apply {
                    put("id", packId)
                    put("name", packName)
                    put("type", if (entries.keys.any { it.lowercase().contains("wallpaper") }) "bundle" else "icons")
                })
                manifestOut.put("id", packId)
                File(packDir, "manifest.json").writeText(manifestOut.toString(2))
                iconCache.evictAll()
                AppSettings.setIconTheme(context, "pack:$packId")
            }

            // 2. Extract wallpapers into AppSettings wallpaper gallery
            val wallpaperEntries = entries.filterKeys { path ->
                val lower = path.lowercase()
                isImageFile(lower) && (lower.startsWith("wallpaper.") || lower.startsWith("wallpapers/"))
            }
            var wallpaperCount = 0
            wallpaperEntries.values.forEach { bytes ->
                val bmp = decodeBoundedBitmap(bytes, 2560)
                if (bmp != null) {
                    AppSettings.saveCustomWallpaper(context, bmp)
                    bmp.recycle()
                    wallpaperCount++
                }
            }

            // 3. Apply accent hue if provided alongside icons
            if (iconCount > 0 && accentColor != null) {
                runCatching {
                    val colorInt = Color.parseColor(accentColor)
                    val hsv = FloatArray(3)
                    Color.colorToHSV(colorInt, hsv)
                    AppSettings.setCarAccentHue(context, hsv[0].toInt().coerceIn(0, 360))
                }
            }

            if (iconCount == 0 && wallpaperCount == 0) {
                ImportResult(ok = false, error = "No valid icons or wallpapers found in ZIP")
            } else {
                ImportResult(
                    ok = true,
                    packId = packId,
                    packName = packName,
                    iconCount = iconCount,
                    wallpaperCount = wallpaperCount,
                )
            }
        }.getOrElse { e ->
            ImportResult(ok = false, error = e.message ?: "Import failed")
        }
    }

    fun fetchOnlineCatalog(): List<RemotePack> {
        val conn = (URL(CATALOG_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().readText()
            val root = JSONObject(body)
            val arr = root.optJSONArray("items") ?: return emptyList()
            val out = mutableListOf<RemotePack>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val name = obj.optString("name", id)
                val subtitle = obj.optString("subtitle", "")
                val type = obj.optString("type", "bundle")
                val sizeKb = obj.optInt("sizeKb", 0)
                val rawUrl = obj.optString("downloadUrl")
                val sha256 = obj.optString("sha256", "").trim().lowercase()
                if (id.isBlank() || rawUrl.isBlank()) continue
                val fullUrl = if (rawUrl.startsWith("http")) rawUrl else SITE_BASE_URL + rawUrl.trimStart('/')
                out.add(RemotePack(id, name, subtitle, type, sizeKb, fullUrl, sha256))
            }
            return out
        } finally {
            conn.disconnect()
        }
    }

    fun downloadAndInstall(
        context: Context,
        downloadUrl: String,
        expectedSha256: String = "",
    ): ImportResult {
        return runCatching {
            val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 15000
                requestMethod = "GET"
            }
            try {
                if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
                val bytes = conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_TOTAL_BYTES) error("Pack exceeds size limit")
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
                if (expectedSha256.isBlank()) {
                    error("Missing SHA-256 checksum in catalog")
                }
                val actual = MessageDigest.getInstance("SHA-256")
                    .digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) {
                    error("Checksum mismatch")
                }
                ByteArrayInputStream(bytes).use { importFromStream(context, it) }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { e ->
            ImportResult(ok = false, error = e.message ?: "Download failed")
        }
    }

    private fun isImageFile(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
    }

    private fun decodeBoundedBitmap(file: File, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun decodeBoundedBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
