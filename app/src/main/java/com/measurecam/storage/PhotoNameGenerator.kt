package com.measurecam.storage

import com.measurecam.data.CaptureTemplate
import com.measurecam.data.MeasureCategory
import com.measurecam.data.PhotoNamingMode
import com.measurecam.data.PhotoNamingRule
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 纯 Kotlin 图片文件名与子文件夹名生成/清理引擎。
 * 不依赖 Android Context，便于 JVM 单元测试直接覆盖。
 */
object PhotoNameGenerator {

    const val TOKEN_TEMPLATE = "builtin:template"
    const val TOKEN_CATEGORY = "builtin:category"
    const val TOKEN_DATE = "builtin:date"
    const val TOKEN_TIME = "builtin:time"
    const val TOKEN_DATETIME = "builtin:datetime"

    const val STICKY_PREFIX = "sticky:"
    const val FIELD_PREFIX = "field:"

    private const val MAX_FOLDER_BYTES = 120
    private const val MAX_STEM_BYTES = 180

    private val PLACEHOLDER_REGEX = Regex("\\{([^{}]+)\\}")
    private val ILLEGAL_CHARS_REGEX = Regex("[/\\\\:*?\"<>|]")
    private val JPG_SUFFIX_REGEX = Regex("(?i)\\.jpe?g$")

    fun stickyToken(label: String): String = STICKY_PREFIX + label.trim()

    fun fieldToken(label: String): String = FIELD_PREFIX + label.trim()

    data class NamingTokenOption(
        val token: String,
        val label: String,
        val placeholder: String
    )

    data class NamingInput(
        val templateName: String,
        val categoryName: String,
        val stickyByLabel: Map<String, String>,
        val measureByLabel: Map<String, String>,
        val chainageValue: String = "",
        val timeMillis: Long
    )

    fun fromTemplate(
        template: CaptureTemplate,
        category: MeasureCategory?,
        stickyValues: Map<String, String>,
        measureValues: Map<String, String>,
        timeMillis: Long
    ): NamingInput {
        val stickyByLabel = LinkedHashMap<String, String>()
        template.activeSticky().forEach { field ->
            val label = field.label.trim()
            if (label.isNotEmpty() && label !in stickyByLabel) {
                stickyByLabel[label] = (stickyValues[field.id] ?: field.value).trim()
            }
        }

        val measureByLabel = LinkedHashMap<String, String>()
        category?.activeFields()?.forEach { field ->
            val label = field.label.trim()
            if (label.isNotEmpty()) {
                val raw = measureValues[field.id].orEmpty()
                val joined = field.splitValue(raw)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString("-")
                measureByLabel[label] = joined
            }
        }

        val chainageValue = category?.chainageField()?.let { field ->
            measureValues[field.id].orEmpty().trim()
        }.orEmpty()

        return NamingInput(
            templateName = template.name.trim(),
            categoryName = category?.name?.trim().orEmpty(),
            stickyByLabel = stickyByLabel,
            measureByLabel = measureByLabel,
            chainageValue = chainageValue,
            timeMillis = timeMillis
        )
    }

    fun availableTokens(template: CaptureTemplate): List<NamingTokenOption> {
        val stickyLabels = template.activeSticky().map { it.label }
        val measureLabels = template.activeCategories().flatMap { cat ->
            cat.activeFields().map { it.label }
        }
        return availableTokens(stickyLabels, measureLabels)
    }

    fun availableTokens(
        stickyLabels: List<String>,
        measureLabels: List<String>
    ): List<NamingTokenOption> {
        val options = ArrayList<NamingTokenOption>()
        val seenTokens = HashSet<String>()

        fun add(token: String, label: String) {
            if (label.isBlank()) return
            if (seenTokens.add(token)) {
                options.add(NamingTokenOption(token, label, "{$label}"))
            }
        }

        val cleanSticky = stickyLabels.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val orderedSticky = cleanSticky.filter { it == "项目名称" } +
            cleanSticky.filter { it != "项目名称" }
        orderedSticky.forEach { add(stickyToken(it), it) }

        add(TOKEN_CATEGORY, "分类")

        val cleanMeasure = measureLabels.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        cleanMeasure.forEach { add(fieldToken(it), it) }

        add(TOKEN_TEMPLATE, "模板名称")
        add(TOKEN_DATE, "日期")
        add(TOKEN_TIME, "时间")
        add(TOKEN_DATETIME, "日期时间")
        return options
    }

    fun defaultFileName(timeMillis: Long): String =
        "MC_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(timeMillis)) + ".jpg"

    fun generateFileName(rule: PhotoNamingRule?, input: NamingInput): String {
        val effective = rule ?: PhotoNamingRule()
        return when (effective.resolvedMode()) {
            PhotoNamingMode.DEFAULT -> defaultFileName(input.timeMillis)
            PhotoNamingMode.FIELDS -> generateFromFields(effective, input)
            PhotoNamingMode.CUSTOM -> generateFromPattern(effective.resolvedPattern(), input)
        }
    }

    private fun generateFromFields(rule: PhotoNamingRule, input: NamingInput): String {
        val parts = ArrayList<String>()
        rule.tokenList().forEach { token ->
            val raw = resolveTokenValue(token, input)
            val clean = sanitizeSegment(raw)
            if (clean.isNotEmpty()) parts.add(clean)
        }
        if (parts.isEmpty()) return defaultFileName(input.timeMillis)
        if (rule.appendTimestamp) {
            parts.add(formatDateTime(input.timeMillis))
        }
        val sep = sanitizeSeparator(rule.resolvedSeparator())
        val stem = sanitizeFileStem(parts.joinToString(sep))
        return if (stem.isEmpty()) defaultFileName(input.timeMillis) else "$stem.jpg"
    }

    private fun generateFromPattern(pattern: String, input: NamingInput): String {
        if (pattern.isBlank()) return defaultFileName(input.timeMillis)
        var hadEmptyReplacement = false
        val replaced = PLACEHOLDER_REGEX.replace(pattern) { match ->
            val key = match.groupValues[1].trim()
            val resolved = sanitizeSegment(resolvePlaceholderValue(key, input))
            if (resolved.isEmpty()) hadEmptyReplacement = true
            resolved
        }
        val collapsed = if (hadEmptyReplacement) {
            replaced
                .replace(Regex("_{2,}"), "_")
                .replace(Regex("-{2,}"), "-")
                .replace(Regex("_-|-_"), "_")
                .replace(Regex("\\s{2,}"), " ")
                .trim('_', '-', ' ', '.')
        } else {
            replaced
        }
        val stem = sanitizeFileStem(collapsed)
        return if (stem.isEmpty()) defaultFileName(input.timeMillis) else "$stem.jpg"
    }

    private fun resolveTokenValue(token: String, input: NamingInput): String = when {
        token == TOKEN_TEMPLATE -> input.templateName
        token == TOKEN_CATEGORY -> input.categoryName
        token == TOKEN_DATE -> formatDate(input.timeMillis)
        token == TOKEN_TIME -> formatTime(input.timeMillis)
        token == TOKEN_DATETIME -> formatDateTime(input.timeMillis)
        token.startsWith(STICKY_PREFIX) -> {
            val label = token.removePrefix(STICKY_PREFIX)
            input.stickyByLabel[label].orEmpty()
        }
        token.startsWith(FIELD_PREFIX) -> {
            val label = token.removePrefix(FIELD_PREFIX)
            input.measureByLabel[label].orEmpty()
        }
        else -> ""
    }

    private fun resolvePlaceholderValue(key: String, input: NamingInput): String {
        when (key) {
            "模板名称", "模板" -> return input.templateName
            "分类", "部位" -> return input.categoryName
            "日期" -> return formatDate(input.timeMillis)
            "时间" -> return formatTime(input.timeMillis)
            "日期时间", "时间戳" -> return formatDateTime(input.timeMillis)
        }
        input.stickyByLabel[key]?.let { return it }
        input.measureByLabel[key]?.let { return it }
        if (key == "桩号" || key == "测点桩号") return input.chainageValue
        if (key == "项目名称") {
            input.stickyByLabel.entries.firstOrNull { it.key.contains("项目") }?.value?.let {
                return it
            }
        }
        return ""
    }

    fun samplePreview(
        rule: PhotoNamingRule?,
        templateName: String,
        stickyLabels: List<String>,
        measureLabels: List<String>,
        categoryName: String = "基平台",
        timeMillis: Long = System.currentTimeMillis()
    ): String {
        val stickyMap = LinkedHashMap<String, String>()
        stickyLabels.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { label ->
            stickyMap[label] = when {
                label.contains("项目") -> "东堤工程"
                label.contains("标段") -> "一标段"
                label.contains("区域") -> "A区"
                else -> "${label}示例"
            }
        }
        val measureMap = LinkedHashMap<String, String>()
        measureLabels.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { label ->
            measureMap[label] = when {
                label.contains("桩号") -> "K0+350"
                label.contains("深度") || label.contains("深") -> "850"
                label.contains("宽") -> "2000"
                label.contains("平整度") -> "3.1-3.2"
                else -> "100"
            }
        }
        val input = NamingInput(
            templateName = templateName.trim().ifEmpty { "新模板" },
            categoryName = categoryName.trim().ifEmpty { "默认分类" },
            stickyByLabel = stickyMap,
            measureByLabel = measureMap,
            chainageValue = "K0+350",
            timeMillis = timeMillis
        )
        return generateFileName(rule, input)
    }

    fun sanitizeFolderName(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val cleaned = raw
            .filter { !it.isISOControl() }
            .replace(ILLEGAL_CHARS_REGEX, "-")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("-{2,}"), "-")
            .trim(' ', '.', '-', '_')
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return ""
        return truncateUtf8(cleaned, MAX_FOLDER_BYTES).trim(' ', '.', '-', '_')
    }

    fun sanitizeFileStem(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val withoutExt = raw.trim().replace(JPG_SUFFIX_REGEX, "")
        val cleaned = withoutExt
            .filter { !it.isISOControl() }
            .replace(ILLEGAL_CHARS_REGEX, "-")
            .replace(Regex("\\s+"), "_")
            .replace(Regex("-{2,}"), "-")
            .trim(' ', '.', '-', '_')
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return ""
        return truncateUtf8(cleaned, MAX_STEM_BYTES).trim(' ', '.', '-', '_')
    }

    private fun sanitizeSegment(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .filter { !it.isISOControl() }
            .replace(ILLEGAL_CHARS_REGEX, "-")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("-{2,}"), "-")
            .trim(' ', '.', '-', '_')
    }

    private fun sanitizeSeparator(raw: String): String {
        if (raw.isEmpty()) return ""
        return raw
            .filter { !it.isISOControl() }
            .replace(ILLEGAL_CHARS_REGEX, "-")
    }

    private fun truncateUtf8(text: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        var usedBytes = 0
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val codePoint = text.codePointAt(i)
            val charBytes = when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            if (usedBytes + charBytes > maxBytes) break
            out.appendCodePoint(codePoint)
            usedBytes += charBytes
            i += Character.charCount(codePoint)
        }
        return out.toString()
    }

    private fun formatDate(timeMillis: Long): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(timeMillis))

    private fun formatTime(timeMillis: Long): String =
        SimpleDateFormat("HHmmss", Locale.US).format(Date(timeMillis))

    private fun formatDateTime(timeMillis: Long): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timeMillis))
}
