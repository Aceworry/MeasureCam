package com.measurecam.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import androidx.core.content.ContextCompat
import com.measurecam.R
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.FieldAppearance
import com.measurecam.data.FieldDef
import com.measurecam.data.FieldRole
import com.measurecam.data.FieldType
import com.measurecam.data.MeasureCategory
import com.measurecam.data.ReadingRange
import com.measurecam.data.StickyField
import com.measurecam.databinding.ActivityTemplateEditBinding
import com.measurecam.databinding.ItemCategoryEditBinding
import com.measurecam.databinding.ItemMeasureEditBinding
import com.measurecam.databinding.ItemStickyEditBinding
import com.measurecam.widget.DragOrder
import com.measurecam.widget.StyleDialogs
import com.measurecam.widget.ReadingDialogs
import java.util.UUID

/**
 * 负责模板编辑页的双向视图绑定、拖拽排序手柄挂接、字段格式/预警范围编辑与保存前校验。
 * 保持 container_sticky 子项为 LinearLayout 且 getChildAt(0) 为拖动手柄、tag 为字段 id。
 */
class TemplateFormBinder(
    private val context: Context,
    private val layoutInflater: LayoutInflater,
    private val binding: ActivityTemplateEditBinding
) {
    private val typeNames = arrayOf(
        context.getString(R.string.type_decimal),
        context.getString(R.string.type_integer),
        context.getString(R.string.type_text)
    )
    private val countNames = Array(6) { context.getString(R.string.value_count_fmt, it + 1) }

    fun bind(template: CaptureTemplate) {
        binding.etName.setText(template.name)
        binding.etTitle.setText(template.title)
        binding.cbTime.isChecked = template.showTime
        binding.cbAddress.isChecked = template.showAddress
        binding.cbAutoChainage.isChecked = template.autoChainage
        binding.etAdvanceLimit.setText(template.advanceLimit().toString())
        binding.etStep.setText(
            if (template.chainageStep % 1.0 == 0.0) template.chainageStep.toInt().toString()
            else template.chainageStep.toString()
        )

        binding.containerSticky.removeAllViews()
        template.stickyList().forEach { addStickyRow(it) }

        binding.containerCategory.removeAllViews()
        template.categoryList().forEach { addCategoryBlock(it) }
    }

    fun addStickyRow(field: StickyField) {
        val row = ItemStickyEditBinding.inflate(layoutInflater, binding.containerSticky, false)
        row.etLabel.setText(field.label)
        row.root.tag = field.id
        row.root.setTag(R.id.field_appearance, field.appearance)
        DragOrder.attachHandle(row.btnDrag, row.root, binding.containerSticky)
        row.btnFormat.setOnClickListener {
            val label = row.etLabel.text.toString().ifBlank { context.getString(R.string.field_label) }
            StyleDialogs.field(
                context,
                label,
                row.root.getTag(R.id.field_appearance) as? FieldAppearance
            ) { updated ->
                row.root.setTag(R.id.field_appearance, updated)
            }
        }
        row.btnRemove.setOnClickListener {
            binding.containerSticky.removeView(row.root)
        }
        binding.containerSticky.addView(row.root)
    }

    fun addCategoryBlock(category: MeasureCategory) {
        val block = ItemCategoryEditBinding.inflate(layoutInflater, binding.containerCategory, false)
        block.etCatName.setText(category.name)
        block.root.tag = category.id
        DragOrder.attachHandle(block.btnDrag, block.root, binding.containerCategory)
        block.btnRemoveCategory.setOnClickListener {
            binding.containerCategory.removeView(block.root)
        }
        block.btnAddField.setOnClickListener {
            addFieldRow(block.containerFields, FieldDef(label = ""))
        }
        category.fieldList().forEach { addFieldRow(block.containerFields, it) }
        binding.containerCategory.addView(block.root)
    }

    private fun addFieldRow(container: LinearLayout, field: FieldDef) {
        val row = ItemMeasureEditBinding.inflate(layoutInflater, container, false)
        row.etLabel.setText(field.label)
        row.etUnit.setText(field.unit)
        row.root.tag = field.id
        row.root.setTag(R.id.field_appearance, field.appearance)
        row.root.setTag(R.id.field_range, field.warningRange)

        DragOrder.attachHandle(row.btnDrag, row.root, container)
        row.btnFormat.setOnClickListener {
            val label = row.etLabel.text.toString().ifBlank { context.getString(R.string.field_label) }
            StyleDialogs.field(
                context,
                label,
                row.root.getTag(R.id.field_appearance) as? FieldAppearance
            ) { updated ->
                row.root.setTag(R.id.field_appearance, updated)
            }
        }
        row.btnRemove.setOnClickListener { container.removeView(row.root) }

        val typeAdapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, typeNames)
        typeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        row.spType.adapter = typeAdapter
        row.spType.setSelection(
            when (field.type) {
                FieldType.DECIMAL -> 0
                FieldType.INTEGER -> 1
                FieldType.TEXT -> 2
            }
        )

        val countAdapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, countNames)
        countAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        row.spCount.adapter = countAdapter
        row.spCount.setSelection((field.slots() - 1).coerceIn(0, 5))

        row.cbChainage.isChecked = field.isChainage()

        fun formatRangeLabel(range: ReadingRange?): String = if (range == null) {
            context.getString(R.string.range_unset)
        } else {
            val unlimited = context.getString(R.string.range_unlimited)
            context.getString(
                R.string.range_fmt,
                range.min?.toString() ?: unlimited,
                range.max?.toString() ?: unlimited
            )
        }

        row.btnRange.text = formatRangeLabel(field.warningRange)
        row.btnRange.setOnClickListener {
            ReadingDialogs.range(
                context,
                row.etLabel.text.toString(),
                row.root.getTag(R.id.field_range) as? ReadingRange
            ) { updated ->
                row.root.setTag(R.id.field_range, updated)
                row.btnRange.text = formatRangeLabel(updated)
            }
        }

        fun updateRangeVisibility() {
            row.btnRange.visibility =
                if (row.spType.selectedItemPosition != 2 && !row.cbChainage.isChecked) View.VISIBLE
                else View.GONE
        }
        row.cbChainage.setOnCheckedChangeListener { _, _ -> updateRangeVisibility() }
        row.spType.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) =
                updateRangeVisibility()
            override fun onNothingSelected(parent: AdapterView<*>?) = updateRangeVisibility()
        }
        updateRangeVisibility()

        // 字段之间用柔和分隔线区分，避免拥挤感
        row.dividerTop.visibility = if (container.childCount > 0) View.VISIBLE else View.GONE
        container.addView(row.root)
    }

    /**
     * 校验表单并构造更新后的模板对象；校验失败时在对应输入框标记错误并返回 null。
     */
    fun collectOrNull(base: CaptureTemplate): CaptureTemplate? {
        val limit = binding.etAdvanceLimit.text.toString().trim().toIntOrNull()
        if (limit == null || limit <= 0) {
            binding.etAdvanceLimit.error = context.getString(R.string.err_advance_limit)
            binding.etAdvanceLimit.requestFocus()
            return null
        }
        return buildTemplate(base, limit)
    }

    /** 用于未保存变更检测，不触发错误提示。 */
    fun snapshot(base: CaptureTemplate): CaptureTemplate {
        val limit = binding.etAdvanceLimit.text.toString().trim().toIntOrNull()?.takeIf { it > 0 }
            ?: base.advanceLimit()
        return buildTemplate(base, limit)
    }

    private fun buildTemplate(base: CaptureTemplate, advanceLimit: Int): CaptureTemplate {
        val oldSticky = base.stickyList().toList()
        val oldFields = base.categoryList().flatMap { it.fieldList() }

        val newSticky = mutableListOf<StickyField>()
        for (i in 0 until binding.containerSticky.childCount) {
            val row = binding.containerSticky.getChildAt(i)
            val label = row.findViewById<EditText>(R.id.et_label).text.toString().trim()
            if (label.isEmpty()) continue
            val id = row.tag as? String ?: UUID.randomUUID().toString()
            val previous = oldSticky.firstOrNull { it.id == id }
            newSticky.add(
                StickyField(
                    id = id,
                    label = label,
                    value = previous?.value.orEmpty(),
                    enabled = previous?.enabled ?: true,
                    appearance = row.getTag(R.id.field_appearance) as? FieldAppearance
                )
            )
        }

        val newCategories = mutableListOf<MeasureCategory>()
        for (i in 0 until binding.containerCategory.childCount) {
            val block = binding.containerCategory.getChildAt(i)
            val name = block.findViewById<EditText>(R.id.et_cat_name).text.toString().trim()
            if (name.isEmpty()) continue
            val catId = block.tag as? String ?: UUID.randomUUID().toString()
            val fieldBox = block.findViewById<LinearLayout>(R.id.container_fields)

            val fields = mutableListOf<FieldDef>()
            for (j in 0 until fieldBox.childCount) {
                val row = fieldBox.getChildAt(j)
                val label = row.findViewById<EditText>(R.id.et_label).text.toString().trim()
                if (label.isEmpty()) continue
                val unit = row.findViewById<EditText>(R.id.et_unit).text.toString().trim()
                val typeSpin = row.findViewById<Spinner>(R.id.sp_type)
                val countSpin = row.findViewById<Spinner>(R.id.sp_count)
                val chainCb = row.findViewById<CheckBox>(R.id.cb_chainage)

                val type = when (typeSpin.selectedItemPosition) {
                    0 -> FieldType.DECIMAL
                    1 -> FieldType.INTEGER
                    else -> FieldType.TEXT
                }
                val count = (countSpin.selectedItemPosition + 1).coerceIn(1, 6)
                val role = if (chainCb.isChecked) FieldRole.CHAINAGE else FieldRole.NONE
                val id = row.tag as? String ?: UUID.randomUUID().toString()
                val previous = oldFields.firstOrNull { it.id == id }

                fields.add(
                    FieldDef(
                        id = id,
                        label = label,
                        unit = unit,
                        type = type,
                        defaultValue = previous?.defaultValue.orEmpty(),
                        valueCount = count,
                        role = role,
                        enabled = previous?.enabled ?: true,
                        warningRange = if (type != FieldType.TEXT && role != FieldRole.CHAINAGE) {
                            row.getTag(R.id.field_range) as? ReadingRange
                        } else null,
                        appearance = row.getTag(R.id.field_appearance) as? FieldAppearance
                    )
                )
            }

            // 每个分类只保留一个桩号字段
            var seenChainage = false
            fields.replaceAll { field ->
                if (field.isChainage()) {
                    if (seenChainage) field.copy(role = FieldRole.NONE)
                    else {
                        seenChainage = true
                        field
                    }
                } else {
                    field
                }
            }

            newCategories.add(
                MeasureCategory(
                    id = catId,
                    name = name,
                    fields = fields,
                    enabled = base.categoryList().firstOrNull { it.id == catId }?.enabled ?: true
                )
            )
        }

        return base.copy(
            name = binding.etName.text.toString().trim().ifEmpty { context.getString(R.string.template_unnamed) },
            title = binding.etTitle.text.toString().trim(),
            showTime = binding.cbTime.isChecked,
            showAddress = binding.cbAddress.isChecked,
            autoChainage = binding.cbAutoChainage.isChecked,
            chainageStep = binding.etStep.text.toString().trim().toDoubleOrNull() ?: 20.0,
            maxChainageAdvance = advanceLimit,
            sticky = newSticky,
            categories = newCategories
        )
    }
}
