package com.measurecam

import com.measurecam.data.CaptureRecord
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.FieldDef
import com.measurecam.data.MeasureCategory
import com.measurecam.data.RecordField
import com.measurecam.data.StickyField
import com.measurecam.data.WatermarkStyle
import com.measurecam.render.CaptureMetaFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureMetaFactoryTest {

    @Test
    fun fromTemplateFiltersEmptyValuesAndKeepsFields() {
        val sticky = StickyField(id = "s1", label = "项目名称", value = "默认项目")
        val emptySticky = StickyField(id = "s2", label = "标段", value = "")
        val depth = FieldDef(id = "f1", label = "深度", unit = "mm")
        val flat = FieldDef(id = "f2", label = "平整度", unit = "mm", valueCount = 2)
        val category = MeasureCategory(name = "基平台", fields = mutableListOf(depth, flat))
        val template = CaptureTemplate(
            title = "现场记录",
            sticky = mutableListOf(sticky, emptySticky),
            categories = mutableListOf(category),
            watermarkStyle = WatermarkStyle(theme = "#1565C0", opacity = 0.5f)
        )

        val meta = CaptureMetaFactory.fromTemplate(
            template = template,
            category = category,
            stickyValues = mapOf("s1" to "航道工程", "s2" to "  "),
            measureValues = mapOf("f1" to "850", "f2" to "3.1/3.2"),
            timeMillis = 123456L,
            lat = 30.5,
            lon = 114.3,
            address = "武汉市",
            weather = "天气：晴 24.0℃"
        )

        assertEquals("现场记录", meta.titleLine)
        assertEquals("基平台", meta.categoryName)
        assertEquals(listOf("项目名称: 航道工程"), meta.stickyLines)
        assertEquals(listOf("深度: 850 mm", "平整度: 3.1 / 3.2 mm"), meta.measureLines)
        assertEquals(2, meta.stickyFields?.size)
        assertEquals(2, meta.measureFields?.size)
        assertEquals("#1565C0", meta.style.theme)
        assertEquals("天气：晴 24.0℃", meta.weather)
    }

    @Test
    fun fromRecordCopiesListsAndRespectsDefaults() {
        val record = CaptureRecord(
            titleLine = "复核",
            categoryName = "坡面",
            timeMillis = 999L,
            showTime = null,
            showAddress = false,
            weather = "天气：多云 20.0℃"
        )
        val stickies = mutableListOf(RecordField(label = "标段", values = listOf("TJ-01")))
        val fields = mutableListOf(
            RecordField(label = "宽度", unit = "mm", values = listOf("2000")),
            RecordField(label = "空项", unit = "mm", values = listOf(""))
        )

        val meta = CaptureMetaFactory.fromRecord(record, stickies, fields, WatermarkStyle(opacity = 0.8f))

        assertTrue(meta.showTime)
        assertEquals(false, meta.showAddress)
        assertEquals(listOf("标段: TJ-01"), meta.stickyLines)
        assertEquals(listOf("宽度: 2000 mm"), meta.measureLines)
        assertEquals(0.8f, meta.style.opacity, 0.001f)
        assertEquals("天气：多云 20.0℃", meta.weather)
    }
}
