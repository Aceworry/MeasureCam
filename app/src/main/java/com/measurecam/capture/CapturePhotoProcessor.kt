package com.measurecam.capture

import android.content.Context
import android.graphics.Bitmap
import com.measurecam.data.CaptureMeta
import com.measurecam.data.CaptureRecord
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.ChainageState
import com.measurecam.data.MeasureCategory
import com.measurecam.data.RecordField
import com.measurecam.data.RecordRepository
import com.measurecam.data.TemplateRepository
import com.measurecam.render.CaptureMetaFactory
import com.measurecam.render.WatermarkRenderer
import com.measurecam.storage.OriginalStore
import com.measurecam.storage.PhotoExifWriter
import com.measurecam.storage.PhotoNameGenerator
import com.measurecam.storage.PhotoSaver
import com.measurecam.util.Chainage
import com.measurecam.util.ImageLoader
import java.io.File
import java.util.UUID
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * 后台执行拍照成片流水线：预解码取用、水印渲染、JPEG 压缩、EXIF 写入、
 * 相册入库、原图备份、记录追加及桩号/上次数值记忆更新。
 */
object CapturePhotoProcessor {

    data class Request(
        val sourceFile: File,
        val template: CaptureTemplate,
        val category: MeasureCategory,
        val stickyValues: Map<String, String>,
        val measureValues: Map<String, String>,
        val capturedAt: Long,
        val lat: Double?,
        val lon: Double?,
        val address: String?,
        val weather: String?,
        val moveMeters: Double?,
        val pendingDecode: Future<Bitmap?>?
    )

    enum class Status {
        SUCCESS,
        DECODE_FAILED,
        SAVE_FAILED,
        RECORD_FAILED
    }

    data class Result(
        val status: Status,
        val chainageText: String = "",
        val photoName: String = "",
        val photoFolder: String? = null
    )

    fun process(context: Context, request: Request): Result {
        val meta = CaptureMetaFactory.fromTemplate(
            template = request.template,
            category = request.category,
            stickyValues = request.stickyValues,
            measureValues = request.measureValues,
            timeMillis = request.capturedAt,
            lat = request.lat,
            lon = request.lon,
            address = request.address,
            weather = request.weather
        )

        val cached = runCatching {
            request.pendingDecode?.get(3, TimeUnit.SECONDS)
        }.getOrNull()
        val src = cached ?: ImageLoader.load(request.sourceFile)
        if (src == null) {
            runCatching { request.sourceFile.delete() }
            return Result(Status.DECODE_FAILED)
        }

        val anchor = request.template.anchor()
        val wmScale = request.template.scale()
        val rendered = WatermarkRenderer.render(
            src, meta, anchor, wmScale, request.template.watermarkPosition
        )

        val outFile = File(context.cacheDir, "out_${System.currentTimeMillis()}.jpg")
        val compressed = runCatching {
            outFile.outputStream().use { out ->
                rendered.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
        }.getOrDefault(false)

        if (compressed) PhotoExifWriter.write(outFile, meta)

        val folder = PhotoSaver.sanitizeFolder(request.template.effectivePhotoFolder()).ifEmpty { null }
        val namingInput = PhotoNameGenerator.fromTemplate(
            template = request.template,
            category = request.category,
            stickyValues = request.stickyValues,
            measureValues = request.measureValues,
            timeMillis = request.capturedAt
        )
        val baseName = PhotoNameGenerator.generateFileName(request.template.namingRule(), namingInput)
        val desiredName = if (compressed) PhotoSaver.uniqueDisplayName(context, baseName, folder) else baseName
        val savedName = if (compressed) PhotoSaver.saveAndResolveName(context, outFile, desiredName, folder) else null
        val saved = savedName != null

        var recorded = false
        if (savedName != null) {
            val origName = "orig_${request.capturedAt}_${UUID.randomUUID().toString().take(8)}.jpg"
            val keptOriginal = OriginalStore.save(context, request.sourceFile, origName)
            val record = buildRecord(
                request = request,
                photoName = savedName,
                photoFolder = folder,
                originalName = if (keptOriginal) origName else null
            )
            recorded = RecordRepository.append(context, record)
            if (recorded) {
                record.chainageMeters?.let { meters ->
                    TemplateRepository.rememberChainage(
                        context,
                        request.template.id,
                        ChainageState(
                            meters = meters,
                            lat = record.lat,
                            lon = record.lon,
                            timeMillis = record.timeMillis
                        )
                    )
                }
                val previous = TemplateRepository.lastMeasureValues(context, request.template.id)
                    .toMutableMap()
                previous.putAll(request.measureValues)
                TemplateRepository.rememberMeasureValues(context, request.template.id, previous)
            }
            runCatching { OriginalStore.trim(context, setOf(origName)) }
        }

        runCatching { request.sourceFile.delete() }
        runCatching { outFile.delete() }
        if (rendered !== src) runCatching { rendered.recycle() }
        runCatching { src.recycle() }

        val chainText = chainageText(request.category, request.measureValues)
        val status = when {
            !saved -> Status.SAVE_FAILED
            !recorded -> Status.RECORD_FAILED
            else -> Status.SUCCESS
        }
        return Result(status, chainText, savedName.orEmpty(), folder)
    }

    private fun chainageText(category: MeasureCategory, values: Map<String, String>): String {
        val field = category.chainageField() ?: return ""
        return values[field.id].orEmpty().trim()
    }

    private fun buildRecord(
        request: Request,
        photoName: String,
        photoFolder: String?,
        originalName: String?
    ): CaptureRecord {
        val template = request.template
        val category = request.category
        val stickyFields = template.activeSticky().map { field ->
            RecordField(
                label = field.label,
                unit = "",
                values = listOf((request.stickyValues[field.id] ?: field.value).trim()),
                appearance = field.appearance
            )
        }
        val measureFields = category.activeFields().map { field ->
            RecordField(
                label = field.label,
                unit = field.unit,
                values = field.splitValue(request.measureValues[field.id].orEmpty()).map { it.trim() },
                role = field.role.name,
                type = field.type.name,
                warningRange = field.warningRange,
                appearance = field.appearance
            )
        }
        val chainText = chainageText(category, request.measureValues)
        return CaptureRecord(
            timeMillis = request.capturedAt,
            templateId = template.id,
            templateName = template.name,
            categoryName = category.name,
            photoName = photoName,
            photoFolder = photoFolder,
            originalName = originalName,
            lat = request.lat,
            lon = request.lon,
            address = request.address,
            chainage = chainText,
            chainageMeters = Chainage.parse(chainText),
            moveMeters = if (category.chainageField() != null) request.moveMeters else null,
            watermarkAnchor = template.anchor().key,
            watermarkPosition = template.watermarkPosition,
            watermarkScale = template.scale(),
            titleLine = template.title,
            showTime = template.showTime,
            showAddress = template.showAddress,
            sticky = stickyFields,
            fields = measureFields,
            watermarkStyle = template.watermarkStyle,
            weather = request.weather
        )
    }
}
