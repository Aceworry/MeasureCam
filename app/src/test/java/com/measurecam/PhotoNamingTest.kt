package com.measurecam

import com.google.gson.Gson
import com.measurecam.data.CaptureRecord
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.FieldDef
import com.measurecam.data.FieldRole
import com.measurecam.data.FieldType
import com.measurecam.data.MeasureCategory
import com.measurecam.data.PhotoNamingMode
import com.measurecam.data.PhotoNamingRule
import com.measurecam.data.RecordFilter
import com.measurecam.data.StickyField
import com.measurecam.storage.CsvExporter
import com.measurecam.storage.PhotoNameGenerator
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.zip.ZipInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoNamingTest {

    private fun fixedTime(): Long = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.OCTOBER, 29, 9, 15, 30)
        set(Calendar.MILLISECOND, 123)
    }.timeInMillis

    private fun sampleTemplate(): CaptureTemplate = CaptureTemplate(
        name = "航道整治",
        sticky = mutableListOf(
            StickyField(id = "s_project", label = "项目名称", value = "东堤工程"),
            StickyField(id = "s_section", label = "标段", value = "一标段")
        ),
        categories = mutableListOf(
            MeasureCategory(
                id = "c_base",
                name = "基平台",
                fields = mutableListOf(
                    FieldDef(id = "f_chain", label = "测点桩号", type = FieldType.TEXT, role = FieldRole.CHAINAGE),
                    FieldDef(id = "f_depth", label = "深度", unit = "mm", type = FieldType.INTEGER),
                    FieldDef(id = "f_flat", label = "平整度", unit = "mm", type = FieldType.DECIMAL, valueCount = 2)
                )
            )
        )
    )

    @Test
    fun defaultMode_generatesTimestampName() {
        val input = PhotoNameGenerator.fromTemplate(
            template = sampleTemplate(),
            category = sampleTemplate().activeCategories().first(),
            stickyValues = emptyMap(),
            measureValues = emptyMap(),
            timeMillis = fixedTime()
        )
        assertEquals("MC_20261029_091530_123.jpg", PhotoNameGenerator.generateFileName(null, input))
        assertEquals(
            "MC_20261029_091530_123.jpg",
            PhotoNameGenerator.generateFileName(PhotoNamingRule(mode = PhotoNamingMode.DEFAULT), input)
        )
    }

    @Test
    fun fieldsMode_joinsSelectedTokensInOrderAndHandlesMultiValue() {
        val tpl = sampleTemplate()
        val cat = tpl.activeCategories().first()
        val input = PhotoNameGenerator.fromTemplate(
            template = tpl,
            category = cat,
            stickyValues = mapOf("s_project" to "东堤工程"),
            measureValues = mapOf("f_chain" to "K0+350", "f_flat" to "3.1/3.2"),
            timeMillis = fixedTime()
        )
        val rule = PhotoNamingRule(
            mode = PhotoNamingMode.FIELDS,
            selectedTokens = listOf(
                PhotoNameGenerator.stickyToken("项目名称"),
                PhotoNameGenerator.TOKEN_CATEGORY,
                PhotoNameGenerator.fieldToken("测点桩号"),
                PhotoNameGenerator.fieldToken("平整度")
            ),
            separator = "_",
            appendTimestamp = true
        )
        assertEquals(
            "东堤工程_基平台_K0+350_3.1-3.2_20261029_091530.jpg",
            PhotoNameGenerator.generateFileName(rule, input)
        )
    }

    @Test
    fun fieldsMode_skipsEmptyValuesAndSupportsEmptySeparator() {
        val tpl = sampleTemplate()
        val cat = tpl.activeCategories().first()
        val input = PhotoNameGenerator.fromTemplate(
            template = tpl,
            category = cat,
            stickyValues = mapOf("s_project" to "东堤工程", "s_section" to ""),
            measureValues = mapOf("f_chain" to "K1+020"),
            timeMillis = fixedTime()
        )
        val rule = PhotoNamingRule(
            mode = PhotoNamingMode.FIELDS,
            selectedTokens = listOf(
                PhotoNameGenerator.stickyToken("项目名称"),
                PhotoNameGenerator.stickyToken("标段"),
                PhotoNameGenerator.fieldToken("测点桩号")
            ),
            separator = ""
        )
        assertEquals("东堤工程K1+020.jpg", PhotoNameGenerator.generateFileName(rule, input))
    }

    @Test
    fun fieldsMode_fallsBackToTimestampWhenAllSelectedValuesEmpty() {
        val input = PhotoNameGenerator.NamingInput(
            templateName = "模板",
            categoryName = "基平台",
            stickyByLabel = mapOf("项目名称" to ""),
            measureByLabel = mapOf("深度" to ""),
            timeMillis = fixedTime()
        )
        val rule = PhotoNamingRule(
            mode = PhotoNamingMode.FIELDS,
            selectedTokens = listOf(
                PhotoNameGenerator.stickyToken("项目名称"),
                PhotoNameGenerator.fieldToken("深度")
            )
        )
        assertEquals("MC_20261029_091530_123.jpg", PhotoNameGenerator.generateFileName(rule, input))
    }

    @Test
    fun customMode_replacesAliasesCleansSeparatorsAndStripsDuplicateExtension() {
        val tpl = sampleTemplate()
        val cat = tpl.activeCategories().first()
        val input = PhotoNameGenerator.fromTemplate(
            template = tpl,
            category = cat,
            stickyValues = mapOf("s_project" to "A/B:项目", "s_section" to ""),
            measureValues = mapOf("f_chain" to "K0+500"),
            timeMillis = fixedTime()
        )
        val rule = PhotoNamingRule(
            mode = PhotoNamingMode.CUSTOM,
            customPattern = "{项目名称}_{标段}_{分类}_{桩号}_{日期}.jpg"
        )
        assertEquals("A-B-项目_基平台_K0+500_20261029.jpg", PhotoNameGenerator.generateFileName(rule, input))
    }

    @Test
    fun sanitizeFolderName_and_truncatesLongUtf8WithoutBreakingChars() {
        assertEquals("东堤-一标段", PhotoNameGenerator.sanitizeFolderName("  /东堤:一标段*?\". "))
        assertEquals("", PhotoNameGenerator.sanitizeFolderName(".."))
        assertEquals("", PhotoNameGenerator.sanitizeFolderName("///"))
        val longChinese = "工".repeat(100) // 300 bytes in UTF-8
        val truncated = PhotoNameGenerator.sanitizeFolderName(longChinese)
        assertTrue(truncated.isNotEmpty())
        assertTrue(truncated.toByteArray(Charsets.UTF_8).size <= 120)
        assertTrue(truncated.all { it == '工' })
    }

    @Test
    fun templateEffectivePhotoFolder_andLegacyJsonCompatibility() {
        val legacy = Gson().fromJson("""{"name":"旧模板"}""", CaptureTemplate::class.java)
        assertFalse(legacy.useTemplateFolder)
        assertNull(legacy.effectivePhotoFolder())
        assertEquals(PhotoNamingMode.DEFAULT, legacy.namingRule().resolvedMode())

        val enabledDefault = CaptureTemplate(name = "南堤工程", useTemplateFolder = true, photoFolder = null)
        assertEquals("南堤工程", enabledDefault.effectivePhotoFolder())

        val enabledCustom = CaptureTemplate(name = "南堤工程", useTemplateFolder = true, photoFolder = "自定义目录")
        assertEquals("自定义目录", enabledCustom.effectivePhotoFolder())
    }

    @Test
    fun recordFilter_matchesFolderName() {
        val records = listOf(
            CaptureRecord(id = "1", photoName = "a.jpg", photoFolder = "东堤工程"),
            CaptureRecord(id = "2", photoName = "b.jpg", photoFolder = "西堤工程")
        )
        assertEquals(listOf("1"), RecordFilter(query = "东堤").apply(records).map { it.id })
    }

    @Test
    fun zipBundle_handlesSameFileNameInDifferentFoldersAndUpdatesCsvPaths() {
        val r1 = CaptureRecord(id = "1", photoName = "测点1.jpg", photoFolder = "模板A")
        val r2 = CaptureRecord(id = "2", photoName = "测点1.jpg", photoFolder = "模板B")
        val r3 = CaptureRecord(id = "3", photoName = "缺失.jpg", photoFolder = "模板A")
        val sink = ByteArrayOutputStream()
        val bytesA = byteArrayOf(1, 2, 3)
        val bytesB = byteArrayOf(4, 5, 6)

        val counts = CsvExporter.writeBundleWithFolders(sink, listOf(r1, r2, r3)) { folder, photo ->
            when {
                folder == "模板A" && photo == "测点1.jpg" -> bytesA.inputStream()
                folder == "模板B" && photo == "测点1.jpg" -> bytesB.inputStream()
                else -> null
            }
        }
        assertEquals(2 to 1, counts)

        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(sink.toByteArray().inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                files[entry.name] = zip.readBytes()
            }
        }
        assertArrayEquals(bytesA, files["照片/模板A/测点1.jpg"])
        assertArrayEquals(bytesB, files["照片/模板B/测点1.jpg"])
        val csv = files.getValue("记录.csv").toString(Charsets.UTF_8)
        assertTrue(csv.contains("照片/模板A/测点1.jpg"))
        assertTrue(csv.contains("照片/模板B/测点1.jpg"))
        assertFalse(csv.contains("模板A/照片/"))
        assertEquals("模板A/缺失.jpg", files.getValue("缺失照片.txt").toString(Charsets.UTF_8))
    }
}
