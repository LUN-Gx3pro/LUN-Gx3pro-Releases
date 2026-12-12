package app.x3pro.video

import java.io.File

// Kept free of Android classes so it can be unit-tested on the JVM.
private val SAFE_PACK_ID = Regex("[a-zA-Z0-9_-]+")

/** Folder of an installed theme pack, or null when [packId] could point anywhere else ("..", "a/b"). */
internal fun packDirFor(root: File, packId: String): File? =
    if (SAFE_PACK_ID.matches(packId)) File(root, packId) else null
