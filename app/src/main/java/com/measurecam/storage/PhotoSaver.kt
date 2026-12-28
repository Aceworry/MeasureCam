package com.measurecam.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * 写入系统相册。Android 10+ 走 MediaStore 分区存储，9 及以下走传统目录。
 * 支持按模板独立子文件夹归档：Pictures/图数相机/<文件夹名>/。
 */
object PhotoSaver {

    const val ALBUM = "图数相机"

    fun sanitizeFolder(folderName: String?): String =
        PhotoNameGenerator.sanitizeFolderName(folderName)

    fun relativePath(folderName: String? = null): String {
        val sub = sanitizeFolder(folderName)
        return if (sub.isEmpty()) "${Environment.DIRECTORY_PICTURES}/$ALBUM"
        else "${Environment.DIRECTORY_PICTURES}/$ALBUM/$sub"
    }

    /**
     * 确保模板对应子文件夹在系统存储中存在。
     * Android 10+ 通过插入 IS_PENDING=1 的非点号临时条目并打开流物化目录，随后立即删除临时条目。
     */
    fun ensureFolder(context: Context, folderName: String?): Boolean {
        val sub = sanitizeFolder(folderName)
        if (sub.isEmpty()) return true
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ensureFolderScoped(context, sub)
            } else {
                ensureFolderLegacy(sub)
            }
        }.getOrDefault(false)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun ensureFolderScoped(context: Context, sanitizedSub: String): Boolean {
        val resolver = context.contentResolver
        val rel = relativePath(sanitizedSub)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "measurecam_init_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, rel)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { }
            true
        } finally {
            runCatching { resolver.delete(uri, null, null) }
        }
    }

    private fun ensureFolderLegacy(sanitizedSub: String): Boolean {
        @Suppress("DEPRECATION")
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "$ALBUM/$sanitizedSub"
        )
        return dir.exists() || dir.mkdirs()
    }

    /** 在指定子目录内生成不重名的 .jpg 文件名。 */
    fun uniqueDisplayName(
        context: Context,
        baseName: String,
        folderName: String? = null
    ): String {
        val trimmed = baseName.trim().ifEmpty { PhotoNameGenerator.defaultFileName(System.currentTimeMillis()) }
        val normalized = if (trimmed.endsWith(".jpg", ignoreCase = true) || trimmed.endsWith(".jpeg", ignoreCase = true)) {
            trimmed.replace(Regex("(?i)\\.jpe?g$"), ".jpg")
        } else {
            "$trimmed.jpg"
        }
        val stem = normalized.removeSuffix(".jpg")
        var candidate = normalized
        var index = 2
        while (index < 1000 && findUri(context, candidate, folderName) != null) {
            candidate = "${stem}_$index.jpg"
            index++
        }
        if (index >= 1000) {
            candidate = "${stem}_${System.currentTimeMillis()}.jpg"
        }
        return candidate
    }

    /**
     * [jpeg] 是已经渲染好水印、写好 EXIF 的成品文件。
     * 返回实际发布后的 DISPLAY_NAME；失败返回 null。
     */
    fun saveAndResolveName(
        context: Context,
        jpeg: File,
        displayName: String,
        folderName: String? = null
    ): String? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveScoped(context, jpeg, displayName, folderName)
        } else {
            if (saveLegacy(context, jpeg, displayName, folderName)) displayName else null
        }
    }.getOrNull()

    /**
     * [jpeg] 是已经渲染好水印、写好 EXIF 的成品文件。
     * 返回 true 表示已成功进入相册。
     */
    fun save(
        context: Context,
        jpeg: File,
        displayName: String,
        folderName: String? = null
    ): Boolean = saveAndResolveName(context, jpeg, displayName, folderName) != null

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun saveScoped(
        context: Context,
        jpeg: File,
        displayName: String,
        folderName: String?
    ): String? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, relativePath(folderName))
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: return null
        var published = false
        try {
            val out = resolver.openOutputStream(uri) ?: return null
            val bytes = out.use { stream -> jpeg.inputStream().use { it.copyTo(stream) } }
            if (bytes == 0L) return null
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            published = resolver.update(uri, values, null, null) > 0
            if (!published) return null
            return runCatching {
                resolver.query(uri, arrayOf(MediaStore.Images.Media.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: displayName
        } finally {
            if (!published) runCatching { resolver.delete(uri, null, null) }
        }
    }

    private fun saveLegacy(
        context: Context,
        jpeg: File,
        displayName: String,
        folderName: String?
    ): Boolean {
        val sub = sanitizeFolder(folderName)
        val albumPath = if (sub.isEmpty()) ALBUM else "$ALBUM/$sub"
        @Suppress("DEPRECATION")
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            albumPath
        )
        if (!dir.exists() && !dir.mkdirs()) return false

        val target = File(dir, displayName)
        jpeg.inputStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        MediaScannerConnection.scanFile(
            context, arrayOf(target.absolutePath), arrayOf("image/jpeg"), null
        )
        return true
    }

    // ---------------- 改写与删除（记录编辑用）----------------

    /** 按文件名与所属子目录在相册里定位那张图 */
    fun findUri(
        context: Context,
        displayName: String,
        folderName: String? = null
    ): Uri? = runCatching {
        val projection = arrayOf(MediaStore.Images.Media._ID)
        val scoped = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val pathColumn = if (scoped) MediaStore.Images.Media.RELATIVE_PATH else MediaStore.Images.Media.DATA
        val rel = relativePath(folderName)
        val sub = sanitizeFolder(folderName)
        val legacyPath = if (scoped) "" else {
            val albumPath = if (sub.isEmpty()) ALBUM else "$ALBUM/$sub"
            @Suppress("DEPRECATION")
            File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "$albumPath/$displayName"
            ).absolutePath
        }
        val pathMatch = if (scoped) "$pathColumn IN (?, ?)" else "$pathColumn = ?"
        val args = if (scoped) arrayOf(displayName, "$rel/", rel) else arrayOf(displayName, legacyPath)
        val selection = "${MediaStore.Images.Media.DISPLAY_NAME} = ? AND $pathMatch"
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection, selection, args, null
        )?.use { c ->
            if (c.moveToFirst()) {
                ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)
                )
            } else {
                null
            }
        }
    }.getOrNull()

    /**
     * 用新的 jpeg 覆盖相册里同名的那张。
     *
     * 文件名保持不变，这样记录不用改 photoName；相册的缩略图缓存靠
     * DATE_MODIFIED 变脏来触发刷新。找不到原图就退回新建一张。
     */
    fun overwrite(
        context: Context,
        jpeg: File,
        displayName: String,
        folderName: String? = null
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return runCatching { saveLegacy(context, jpeg, displayName, folderName) }.getOrDefault(false)
        }

        val uri = findUri(context, displayName, folderName)
        if (uri == null) return runCatching { saveScoped(context, jpeg, displayName, folderName) != null }.getOrDefault(false)

        val ok = runCatching {
            // "wt" = write + truncate。必须截断，否则新图比旧图小时尾部会留着旧数据
            context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                jpeg.inputStream().use { it.copyTo(out) }
            } != null
        }.getOrDefault(false)
        if (!ok) return false

        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DATE_MODIFIED, System.currentTimeMillis() / 1000)
                put(MediaStore.Images.Media.SIZE, jpeg.length())
            }
            context.contentResolver.update(uri, values, null, null)
        }
        return true
    }

    /** 从相册删掉这张。本来就不在也算成功 */
    fun deleteByName(
        context: Context,
        displayName: String,
        folderName: String? = null
    ): Boolean {
        val uri = findUri(context, displayName, folderName) ?: return true
        return runCatching {
            context.contentResolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
    }
}
