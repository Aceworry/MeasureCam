package com.measurecam.widget

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.measurecam.R
import com.measurecam.data.CaptureMeta
import com.measurecam.data.FieldAppearance
import com.measurecam.data.RecordField
import com.measurecam.data.TextFormat
import com.measurecam.data.WatermarkStyle
import com.measurecam.render.WatermarkRenderer
import com.measurecam.ui.dp

/** 模板设置和单张照片编辑共享同一套控件，确认后才提交草稿。 */
object StyleDialogs {

    private val PRESET_HEX = listOf(
        "#FFFFFF", "#000000", "#1B6B4A",
        "#8FE3B4", "#1565C0", "#D32F2F",
        "#FF9800", "#FFEB3B", "#808080"
    )
    private val PRESET_NAMES = listOf(
        "白色", "黑色", "深绿",
        "浅绿", "蓝色", "红色",
        "橙色", "黄色", "灰色"
    )
    private val HEX_PATTERN = Regex("#[0-9A-F]{6}")
    private const val WEATHER_LICENSE_URL = "https://api.met.no/doc/License"

    private fun rounded(context: Context, color: Int, border: Boolean = false, radiusDp: Int = 14) =
        GradientDrawable().apply {
            cornerRadius = context.dp(radiusDp).toFloat()
            setColor(color)
            if (border) {
                setStroke(context.dp(1), ContextCompat.getColor(context, R.color.divider))
            }
        }

    private fun column(context: Context, bottomPadDp: Int = 16) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(20), context.dp(8), context.dp(20), context.dp(bottomPadDp))
    }

    private fun addLabel(box: LinearLayout, text: String, topDp: Int = 8, bottomDp: Int = 6): TextView =
        TextView(box.context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_caption))
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setLineSpacing(context.dp(2).toFloat(), 1f)
            setPadding(0, context.dp(topDp), 0, context.dp(bottomDp))
            box.addView(this)
        }

    private fun addSection(box: LinearLayout, title: String): LinearLayout {
        val context = box.context
        TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_body))
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.brand))
            setPadding(0, context.dp(14), 0, context.dp(8))
            box.addView(this)
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(context, ContextCompat.getColor(context, R.color.surface), border = true, radiusDp = 16)
            setPadding(context.dp(14), context.dp(4), context.dp(14), context.dp(4))
            box.addView(
                this,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
    }

    private fun addDivider(box: LinearLayout) {
        val context = box.context
        View(context).apply {
            setBackgroundColor(ContextCompat.getColor(context, R.color.divider))
            box.addView(
                this,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(1))
            )
        }
    }

    private fun addOutlinedButton(
        box: LinearLayout,
        label: String,
        topMarginDp: Int = 8,
        action: () -> Unit
    ): MaterialButton = MaterialButton(
        box.context,
        null,
        com.google.android.material.R.attr.materialButtonOutlinedStyle
    ).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_body_sm))
        isAllCaps = false
        cornerRadius = context.dp(12)
        minHeight = context.dp(48)
        setOnClickListener { action() }
        box.addView(
            this,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = context.dp(topMarginDp) }
        )
    }

    private fun addColorRow(
        box: LinearLayout,
        title: String,
        initial: String?,
        allowInherit: Boolean,
        onPicked: (String?) -> Unit
    ) {
        val context = box.context
        val selectable = TypedValue().also {
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        }
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(52)
            setBackgroundResource(selectable.resourceId)
        }
        row.addView(
            TextView(context).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_body))
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val hexText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_caption))
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, 0, context.dp(10), 0)
        }
        row.addView(hexText)
        val swatch = View(context)
        row.addView(swatch, LinearLayout.LayoutParams(context.dp(24), context.dp(24)))

        var selected = initial
        fun updateDisplay() {
            hexText.text = selected ?: context.getString(R.string.style_color_default)
            swatch.background = rounded(
                context,
                WatermarkRenderer.parseColor(selected, Color.TRANSPARENT),
                border = true,
                radiusDp = 12
            )
        }
        updateDisplay()

        row.contentDescription = title
        row.isFocusable = true
        row.setOnClickListener {
            showColorPicker(context, title, selected, allowInherit) { chosen ->
                selected = chosen
                updateDisplay()
                onPicked(chosen)
            }
        }
        box.addView(row)
    }

    private fun showColorPicker(
        context: Context,
        title: String,
        initial: String?,
        allowInherit: Boolean,
        done: (String?) -> Unit
    ) {
        val box = column(context, bottomPadDp = 8)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(box)
            .setNegativeButton(R.string.cancel, null)
            .create()

        PRESET_HEX.chunked(3).forEachIndexed { rowIndex, rowColors ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            rowColors.forEachIndexed { colIndex, hex ->
                val idx = rowIndex * 3 + colIndex
                val isSelected = initial.equals(hex, ignoreCase = true)
                val button = MaterialButton(
                    context,
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle
                ).apply {
                    text = PRESET_NAMES[idx]
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_caption))
                    minWidth = 0
                    minimumWidth = 0
                    insetTop = 0
                    insetBottom = 0
                    icon = rounded(context, Color.parseColor(hex), border = true, radiusDp = 9)
                    iconSize = context.dp(18)
                    iconTint = null
                    iconPadding = context.dp(6)
                    cornerRadius = context.dp(12)
                    setPadding(context.dp(8), 0, context.dp(8), 0)
                    if (isSelected) {
                        backgroundTintList = ColorStateList.valueOf(
                            ContextCompat.getColor(context, R.color.brand_soft)
                        )
                        strokeColor = ColorStateList.valueOf(
                            ContextCompat.getColor(context, R.color.brand)
                        )
                        strokeWidth = context.dp(2)
                    }
                    setOnClickListener {
                        done(hex)
                        dialog.dismiss()
                    }
                }
                row.addView(
                    button,
                    LinearLayout.LayoutParams(0, context.dp(50), 1f).apply {
                        if (colIndex < rowColors.lastIndex) marginEnd = context.dp(8)
                    }
                )
            }
            box.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (rowIndex > 0) topMargin = context.dp(8) }
            )
        }

        addOutlinedButton(box, context.getString(R.string.style_color_custom), topMarginDp = 12) {
            val input = EditText(context).apply {
                setText(initial ?: "#FFFFFF")
                hint = "#RRGGBB"
                inputType = InputType.TYPE_CLASS_TEXT
                isSingleLine = true
                minHeight = context.dp(48)
                setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
                background = ContextCompat.getDrawable(context, R.drawable.bg_value_box)
                selectAll()
            }
            val customBox = column(context, bottomPadDp = 4).apply { addView(input) }
            val custom = MaterialAlertDialogBuilder(context)
                .setTitle(R.string.style_color_custom)
                .setMessage(R.string.style_color_custom_hint)
                .setView(customBox)
                .setPositiveButton(R.string.ok, null)
                .setNegativeButton(R.string.cancel, null)
                .create()
            custom.setOnShowListener {
                custom.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val value = input.text.toString().trim().uppercase()
                    if (!HEX_PATTERN.matches(value)) {
                        input.error = context.getString(R.string.style_color_custom_err)
                    } else {
                        done(value)
                        custom.dismiss()
                        dialog.dismiss()
                    }
                }
            }
            custom.show()
        }

        if (allowInherit) {
            addOutlinedButton(box, context.getString(R.string.style_color_reset), topMarginDp = 6) {
                done(null)
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun addSlider(
        box: LinearLayout,
        title: String,
        maxValue: Int,
        initial: Int,
        offset: Int = 0,
        onChange: (Int) -> Unit
    ) {
        val context = box.context
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(6), 0, 0)
        }
        row.addView(
            TextView(context).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_body))
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val valueLabel = TextView(context).apply {
            text = "${initial + offset}%"
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_body))
            setTextColor(ContextCompat.getColor(context, R.color.brand))
            setTypeface(typeface, Typeface.BOLD)
        }
        row.addView(valueLabel)
        box.addView(
            row,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(34))
        )
        box.addView(
            SeekBar(context).apply {
                max = maxValue
                progress = initial.coerceIn(0, maxValue)
                contentDescription = title
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        valueLabel.text = "${progress + offset}%"
                        if (fromUser) onChange(progress)
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                })
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(42))
        )
    }

    private fun createPreview(box: LinearLayout): TextView {
        val context = box.context
        addLabel(box, context.getString(R.string.style_preview_label), topDp = 0, bottomDp = 6)
        val frame = FrameLayout(context).apply {
            background = rounded(context, Color.rgb(98, 117, 106), border = false, radiusDp = 16)
            val inset = context.dp(14)
            setPadding(inset, inset, inset, inset)
        }
        box.addView(
            frame,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        return TextView(context).apply {
            contentDescription = context.getString(R.string.style_preview_desc)
            typeface = Typeface.SANS_SERIF
            val insetH = context.dp(10)
            val insetV = context.dp(8)
            setPadding(insetH, insetV, insetH, insetV)
            frame.addView(
                this,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
    }

    private fun renderPreview(view: TextView, meta: CaptureMeta, scale: Float) {
        view.text = WatermarkRenderer.previewText(meta)
        view.textSize = 15f * scale
        view.background = GradientDrawable().apply {
            cornerRadius = view.dp(8).toFloat()
            setColor(WatermarkRenderer.parseColor(meta.style.background, Color.BLACK))
            alpha = meta.style.alpha()
        }
    }

    fun watermark(
        context: Context,
        initial: WatermarkStyle?,
        initialScale: Float,
        initialWeather: Boolean,
        allowWeather: Boolean = true,
        done: (WatermarkStyle, Float, Boolean) -> Unit
    ) {
        var style = initial ?: WatermarkStyle()
        var scale = initialScale
        var weather = initialWeather

        val box = column(context)
        val preview = createPreview(box)
        fun redraw() {
            renderPreview(
                preview,
                CaptureMeta(
                    titleLine = "现场测量",
                    categoryName = "基平台",
                    measureLines = listOf("深度: 850 mm", "平整度: 3.1 / 3.2 mm"),
                    showTime = false,
                    style = style,
                    weather = if (weather) "天气示例：晴 24℃" else null
                ),
                scale
            )
        }

        addLabel(
            box,
            context.getString(
                if (allowWeather) R.string.style_hint_template else R.string.style_hint_photo
            ),
            topDp = 10,
            bottomDp = 2
        )

        val colorsSection = addSection(box, context.getString(R.string.style_section_colors))
        addColorRow(colorsSection, context.getString(R.string.style_color_theme), style.theme, false) {
            style = style.copy(theme = it!!)
            redraw()
        }
        addDivider(colorsSection)
        addColorRow(colorsSection, context.getString(R.string.style_color_bg), style.background, false) {
            style = style.copy(background = it!!)
            redraw()
        }
        addDivider(colorsSection)
        addColorRow(colorsSection, context.getString(R.string.style_color_text), style.text, false) {
            style = style.copy(text = it!!)
            redraw()
        }

        val sizeSection = addSection(box, context.getString(R.string.style_section_size))
        addSlider(
            sizeSection,
            context.getString(R.string.style_bg_opacity),
            maxValue = 100,
            initial = 100 - (style.opacity * 100).toInt()
        ) {
            style = style.copy(opacity = 1f - it / 100f)
            redraw()
        }
        addDivider(sizeSection)
        addSlider(
            sizeSection,
            context.getString(R.string.style_scale),
            maxValue = 110,
            initial = ((scale - 0.7f) * 100).toInt(),
            offset = 70
        ) {
            scale = 0.7f + it / 100f
            redraw()
        }

        if (allowWeather) {
            val weatherSection = addSection(box, context.getString(R.string.style_section_system))
            weatherSection.addView(
                MaterialSwitch(context).apply {
                    text = context.getString(R.string.style_weather_toggle)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_body))
                    minHeight = context.dp(52)
                    isChecked = weather
                    setOnCheckedChangeListener { _, checked ->
                        weather = checked
                        redraw()
                    }
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            addLabel(weatherSection, context.getString(R.string.style_weather_desc), topDp = 0, bottomDp = 8)
            addLabel(box, context.getString(R.string.style_weather_license_note), topDp = 12, bottomDp = 4)
            addOutlinedButton(box, context.getString(R.string.style_weather_license_btn), topMarginDp = 4) {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(WEATHER_LICENSE_URL)))
            }
        }

        redraw()
        MaterialAlertDialogBuilder(context)
            .setTitle(
                if (allowWeather) R.string.watermark_settings_title
                else R.string.photo_watermark_settings_title
            )
            .setView(ScrollView(context).apply { addView(box) })
            .setPositiveButton(R.string.apply) { _, _ -> done(style, scale, weather) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun field(
        context: Context,
        name: String,
        initial: FieldAppearance?,
        done: (FieldAppearance?) -> Unit
    ) {
        var appearance = initial ?: FieldAppearance()
        val box = column(context)
        val preview = createPreview(box)
        fun redraw() {
            renderPreview(
                preview,
                CaptureMeta(
                    measureFields = listOf(
                        RecordField(name, values = listOf("850 / 示例文字"), appearance = appearance)
                    ),
                    showTime = false
                ),
                1f
            )
        }

        val weightLabels = listOf(
            context.getString(R.string.style_weight_default),
            context.getString(R.string.style_weight_normal),
            context.getString(R.string.style_weight_bold)
        )

        listOf(false, true).forEach { isValue ->
            fun current(): TextFormat =
                (if (isValue) appearance.value else appearance.label) ?: TextFormat()

            fun update(format: TextFormat) {
                appearance = if (isValue) appearance.copy(value = format) else appearance.copy(label = format)
                redraw()
            }

            val section = addSection(
                box,
                context.getString(
                    if (isValue) R.string.style_target_value else R.string.style_target_label
                )
            )
            section.addView(
                Spinner(context).apply {
                    minimumHeight = context.dp(48)
                    adapter = ArrayAdapter(
                        context,
                        android.R.layout.simple_spinner_dropdown_item,
                        weightLabels
                    )
                    setSelection(
                        when (current().bold) {
                            null -> 0
                            false -> 1
                            true -> 2
                        }
                    )
                    onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                            val bold = when (position) {
                                1 -> false
                                2 -> true
                                else -> null
                            }
                            update(current().copy(bold = bold))
                        }
                        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                    }
                }
            )
            addDivider(section)
            section.addView(
                MaterialSwitch(context).apply {
                    text = context.getString(R.string.style_underline)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_body))
                    minHeight = context.dp(48)
                    isChecked = current().underline
                    setOnCheckedChangeListener { _, checked ->
                        update(current().copy(underline = checked))
                    }
                }
            )
            addDivider(section)
            addColorRow(section, context.getString(R.string.style_color_fg), current().color, true) {
                update(current().copy(color = it))
            }
            addDivider(section)
            addColorRow(section, context.getString(R.string.style_color_highlight), current().background, true) {
                update(current().copy(background = it))
            }
        }

        redraw()
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.field_format_title, name))
            .setView(ScrollView(context).apply { addView(box) })
            .setPositiveButton(R.string.apply) { _, _ -> done(appearance) }
            .setNeutralButton(R.string.style_restore_default) { _, _ -> done(null) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
