package com.measurecam.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import com.measurecam.data.CaptureMeta
import com.measurecam.data.CaptureRecord
import com.measurecam.data.RecordRepository
import com.measurecam.data.WatermarkAnchor
import com.measurecam.data.WatermarkArea
import com.measurecam.render.WatermarkRenderer
import com.measurecam.util.ImageLoader
import java.io.File
import kotlin.math.ceil

/**
 * 记录编辑页的图像处理与保存服务：
 * 负责降采样预览底图解码、透明水印层渲染及全分辨率覆盖保存。
 */
object RecordPhotoEditor {

    const val PREVIEW_MAX_DIMENSION = 720

    data class WatermarkLayer(val bitmap: Bitmap?, val travelArea: WatermarkArea?)

    enum class SaveOutcome {
        SAVED,
        ORIGINAL_LOST,
        WRITE_FAILED,
        RECORD_WRITE_FAILED
    }

    fun loadPreviewBase(context: Context, originalName: String?): Bitmap? {
        val file = OriginalStore.readable(context, originalName) ?: return null
        return runCatching { ImageLoader.load(file, PREVIEW_MAX_DIMENSION) }.getOrNull()
    }

    fun loadFallbackPreview(context: Context, photoName: String, photoFolder: String? = null): Bitmap? {
        val uri = PhotoSaver.findUri(context, photoName, photoFolder) ?: return null
        return runCatching { ImageLoader.load(context, uri, PREVIEW_MAX_DIMENSION) }.getOrNull()
    }

    fun renderWatermarkLayer(
        base: Bitmap,
        meta: CaptureMeta,
        scale: Float
    ): WatermarkLayer {
        val transparent = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        var travel: WatermarkArea? = null
        var rect: RectF? = null
        WatermarkRenderer.render(
            src = transparent,
            meta = meta,
            anchor = WatermarkAnchor.TOP_LEFT,
            scale = scale,
            onLayout = { bounds, area ->
                rect = bounds
                travel = area
            }
        )
        val layer = rect?.let {
            val left = it.left.toInt().coerceIn(0, base.width - 1)
            val top = it.top.toInt().coerceIn(0, base.height - 1)
            val right = ceil(it.right).toInt().coerceIn(left + 1, base.width)
            val bottom = ceil(it.bottom).toInt().coerceIn(top + 1, base.height)
            Bitmap.createBitmap(transparent, left, top, right - left, bottom - top)
        }
        if (layer !== transparent) transparent.recycle()
        return WatermarkLayer(layer, travel)
    }

    fun saveEditedRecord(
        context: Context,
        updated: CaptureRecord,
        meta: CaptureMeta
    ): SaveOutcome {
        val srcFile = OriginalStore.readable(context, updated.originalName)
        val src = srcFile?.let { runCatching { ImageLoader.load(it) }.getOrNull() }
            ?: return SaveOutcome.ORIGINAL_LOST

        val rendered = runCatching {
            WatermarkRenderer.render(
                src = src,
                meta = meta,
                anchor = updated.anchor(),
                scale = updated.watermarkScale ?: 1f,
                position = updated.watermarkPosition
            )
        }.getOrNull()

        if (rendered == null) {
            src.recycle()
            return SaveOutcome.WRITE_FAILED
        }

        val tmp = File(context.cacheDir, "edit_${System.currentTimeMillis()}.jpg")
        val compressed = runCatching {
            tmp.outputStream().use { out ->
                rendered.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
        }.getOrDefault(false)

        if (compressed) PhotoExifWriter.write(tmp, meta)

        val overwritten = compressed && PhotoSaver.overwrite(context, tmp, updated.photoName, updated.photoFolder)

        runCatching { tmp.delete() }
        if (rendered !== src) runCatching { rendered.recycle() }
        runCatching { src.recycle() }

        if (!overwritten) return SaveOutcome.WRITE_FAILED
        val recordSaved = runCatching { RecordRepository.update(context, updated) }.getOrDefault(false)
        return if (recordSaved) SaveOutcome.SAVED else SaveOutcome.RECORD_WRITE_FAILED
    }
}
