package com.measurecam.render

import com.measurecam.data.CaptureMeta
import com.measurecam.data.CaptureRecord
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.MeasureCategory
import com.measurecam.data.RecordField
import com.measurecam.data.WatermarkStyle

/**
 * 集中构建水印渲染所需的 [CaptureMeta]，保证预览、成片拍摄、导入与重绘同源。
 */
object CaptureMetaFactory {

    fun fromTemplate(
        template: CaptureTemplate,
        category: MeasureCategory?,
        stickyValues: Map<String, String>,
        measureValues: Map<String, String>,
        timeMillis: Long,
        lat: Double? = null,
        lon: Double? = null,
        address: String? = null,
        weather: String? = null
    ): CaptureMeta {
        val activeSticky = template.activeSticky()
        val stickyLines = activeSticky.mapNotNull { field ->
            val value = (stickyValues[field.id] ?: field.value).trim()
            if (value.isEmpty()) null else "${field.label}: $value"
        }
        val stickyFields = activeSticky.map { field ->
            RecordField(
                label = field.label,
                values = listOf((stickyValues[field.id] ?: field.value).trim()),
                appearance = field.appearance
            )
        }

        val activeMeasures = category?.activeFields().orEmpty()
        val measureLines = activeMeasures.mapNotNull { field ->
            field.format(measureValues[field.id].orEmpty()).trim().ifEmpty { null }
        }
        val measureFields = activeMeasures.map { field ->
            RecordField(
                label = field.label,
                unit = field.unit,
                values = field.splitValue(measureValues[field.id].orEmpty()),
                appearance = field.appearance
            )
        }

        return CaptureMeta(
            titleLine = template.title,
            stickyLines = stickyLines,
            categoryName = category?.name.orEmpty(),
            measureLines = measureLines,
            timeMillis = timeMillis,
            lat = lat,
            lon = lon,
            address = address,
            showTime = template.showTime,
            showAddress = template.showAddress,
            style = template.watermarkStyle ?: WatermarkStyle(),
            stickyFields = stickyFields,
            measureFields = measureFields,
            weather = weather
        )
    }

    fun fromRecord(
        record: CaptureRecord,
        stickies: List<RecordField>,
        fields: List<RecordField>,
        style: WatermarkStyle
    ): CaptureMeta = CaptureMeta(
        titleLine = record.titleLine,
        stickyLines = stickies.map { it.display() }.filter { it.isNotBlank() },
        categoryName = record.categoryName,
        measureLines = fields.map { it.display() }.filter { it.isNotBlank() },
        timeMillis = record.timeMillis,
        lat = record.lat,
        lon = record.lon,
        address = record.address,
        showTime = record.showTime ?: true,
        showAddress = record.showAddress ?: true,
        style = style,
        stickyFields = stickies.map { it.copy(values = it.valueList().toList()) },
        measureFields = fields.map { it.copy(values = it.valueList().toList()) },
        weather = record.weather
    )
}
