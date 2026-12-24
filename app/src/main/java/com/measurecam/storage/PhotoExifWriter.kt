package com.measurecam.storage

import androidx.exifinterface.media.ExifInterface
import com.measurecam.data.CaptureMeta
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 统一写入拍摄时间、GPS 经纬度及可选的方向归零 EXIF 标签。
 * 消除拍照、导入与记录重绘三处的重复实现。
 */
object PhotoExifWriter {
    fun write(file: File, meta: CaptureMeta, resetOrientation: Boolean = false) {
        runCatching {
            val exif = ExifInterface(file.absolutePath)
            val stamp = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
                .format(Date(meta.timeMillis))
            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, stamp)
            if (meta.lat != null && meta.lon != null) {
                exif.setLatLong(meta.lat, meta.lon)
            }
            if (resetOrientation) {
                exif.setAttribute(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL.toString()
                )
            }
            exif.saveAttributes()
        }
    }
}
