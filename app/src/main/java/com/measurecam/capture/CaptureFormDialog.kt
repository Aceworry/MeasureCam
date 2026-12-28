package com.measurecam.capture

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.measurecam.R
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.FieldDef
import com.measurecam.data.FieldType
import com.measurecam.data.MeasureCategory
import com.measurecam.data.PhotoNamingMode
import com.measurecam.databinding.DialogCaptureFormBinding
import com.measurecam.databinding.ItemMeasureFieldBinding
import com.measurecam.storage.PhotoNameGenerator
import com.measurecam.storage.PhotoSaver
import com.measurecam.ui.applyFieldInputType
import com.measurecam.ui.applySelectAllOnTap
import com.measurecam.ui.createSelectableChip
import com.measurecam.ui.dp
import com.measurecam.util.Chainage
import com.measurecam.util.ReadingChecks
import com.measurecam.widget.ReadingDialogs

/**
 * 拍完立刻弹出的速录面板。
 * 保持极速录入路径：自动聚焦第一格、点击全选覆盖、回车跳格、末格回车保存、
 * 面板内切换分类保留已填值、桩号自动预填并校验推进上限。
 */
class CaptureFormDialog(
    context: Context,
    private val template: CaptureTemplate,
    initialCategoryId: String?,
    private val lastValues: Map<String, String>,
    private val chainagePrefill: String,
    private val chainageNote: String,
    private val lastChainage: Double?,
    private val onConfirmed: (categoryId: String, values: Map<String, String>) -> Unit,
    private val onCancelled: () -> Unit = {},
    private val stickyValues: Map<String, String> = emptyMap(),
    private val capturedAt: Long = System.currentTimeMillis()
) : Dialog(context) {

    private val binding = DialogCaptureFormBinding.inflate(LayoutInflater.from(context))
    private var confirmed = false

    private val categories: List<MeasureCategory> = template.activeCategories()
    private var category: MeasureCategory =
        categories.firstOrNull { it.id == initialCategoryId } ?: categories.firstOrNull()
        ?: MeasureCategory(name = context.getString(R.string.template_default_category))

    /** 当前分类里的输入框，按屏幕顺序展开（多值字段会有多格） */
    private val editors = ArrayList<EditText>()

    /** 每个字段填过的值，key=字段 id，值已按 "/" 合成。换分类靠它保住已填内容 */
    private val typed = LinkedHashMap<String, String>()

    /** 上一次回车跳格的时间，用于吃掉重复触发的第二次动作 */
    private var lastAdvanceAt = 0L

    init {
        setContentView(binding.root)
        setCancelable(true)
        setCanceledOnTouchOutside(false)
        setOnDismissListener { if (!confirmed) onCancelled() }
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.44f).toInt()
            .coerceIn(context.dp(160), context.dp(420))
        binding.scrollFields.maxHeight = maxScrollH

        binding.btnSave.setOnClickListener { confirm() }
        binding.btnCancel.setOnClickListener {
            confirmed = false
            dismiss()
        }
        binding.btnReuse.setOnClickListener { applyLastValues() }

        buildCategoryChips()
        rebuildFields()
    }

    private fun buildCategoryChips() {
        if (categories.size <= 1) {
            binding.scrollCategory.visibility = ViewGroup.GONE
            return
        }
        binding.scrollCategory.visibility = ViewGroup.VISIBLE
        binding.categoryRow.removeAllViews()

        categories.forEach { cat ->
            val chip = context.createSelectableChip(cat.name, cat.id == category.id)
            chip.setOnClickListener {
                if (cat.id == category.id) return@setOnClickListener
                collectTyped()
                category = cat
                buildCategoryChips()
                rebuildFields()
            }
            binding.categoryRow.addView(chip)
        }

        val activeIndex = categories.indexOfFirst { it.id == category.id }.coerceAtLeast(0)
        binding.categoryRow.getChildAt(activeIndex)?.post {
            val active = binding.categoryRow.getChildAt(activeIndex) ?: return@post
            binding.scrollCategory.smoothScrollTo(
                (active.left - context.dp(12)).coerceAtLeast(0), 0
            )
        }
    }

    private fun rebuildFields() {
        binding.fieldsContainer.removeAllViews()
        editors.clear()

        binding.tvTitle.text = context.getString(R.string.fill_title_cat, category.name)
        binding.tvHint.text = if (category.chainageField() == null) {
            context.getString(R.string.fill_hint)
        } else {
            chainageNote.ifBlank { context.getString(R.string.fill_hint) }
        }

        val fields = category.activeFields()
        val inflater = LayoutInflater.from(context)
        val flat = ArrayList<Pair<FieldDef, EditText>>()

        fields.forEach { field ->
            val row = ItemMeasureFieldBinding.inflate(inflater, binding.fieldsContainer, false)
            row.tvLabel.text = field.shortLabel()
            row.tvUnit.text = field.unit

            val raw = typed[field.id]
                ?: if (field.isChainage() && chainagePrefill.isNotBlank()) {
                    chainagePrefill
                } else {
                    field.defaultValue
                }
            val values = field.splitValue(raw)
            val slots = field.slots()

            for (i in 0 until slots) {
                val et = makeEditor(field, i, slots)
                et.doAfterTextChanged {
                    et.error = warning(field, i, it.toString())
                    updateSavePreview()
                }
                et.setText(values.getOrElse(i) { "" })
                if (field.isChainage()) et.setSelection(0, et.text.length)
                row.valueRow.addView(et)
                flat.add(field to et)
            }
            binding.fieldsContainer.addView(row.root)
        }

        flat.forEachIndexed { index, (_, et) ->
            et.imeOptions = if (index == flat.lastIndex) {
                EditorInfo.IME_ACTION_DONE
            } else {
                EditorInfo.IME_ACTION_NEXT
            }
            et.setOnEditorActionListener { _, actionId, _ ->
                when (actionId) {
                    EditorInfo.IME_ACTION_DONE -> { advanceOnce { confirm() }; true }
                    EditorInfo.IME_ACTION_NEXT -> { advanceOnce { focusNext(index) }; true }
                    else -> false
                }
            }
            // 物理回车从 key 事件层拦截，防止 TextView 先默认跳格再触发 editor action 导致连跳两格。
            et.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        advanceOnce {
                            if (index == flat.lastIndex) confirm() else focusNext(index)
                        }
                    }
                    true
                } else {
                    false
                }
            }
            editors.add(et)
        }

        updateSavePreview()

        if (isShowing) {
            val first = editors.firstOrNull()
            first?.post {
                first.requestFocus()
                first.setSelection(0, first.text.length)
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(first, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun makeEditor(field: FieldDef, index: Int, slots: Int): EditText =
        EditText(context).apply {
            applyFieldInputType(if (field.isChainage()) FieldType.TEXT else field.type)
            isSingleLine = true
            maxLines = 1
            setTextSize(TypedValue.COMPLEX_UNIT_PX, context.resources.getDimension(R.dimen.text_title_sm))
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_hint))
            setSelectAllOnFocus(true)
            applySelectAllOnTap()
            minHeight = context.dp(44)
            background = ContextCompat.getDrawable(context, R.drawable.bg_value_box)
            setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
            if (slots > 1) {
                hint = context.getString(R.string.edit_value_index, index + 1)
                gravity = Gravity.CENTER
            } else {
                hint = context.getString(R.string.edit_field_value_hint)
            }
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                if (index > 0) marginStart = context.dp(6)
            }
        }

    private fun collectTyped() {
        val fields = category.activeFields()
        var cursor = 0
        fields.forEach { field ->
            val slots = field.slots()
            val parts = ArrayList<String>(slots)
            for (i in 0 until slots) {
                parts.add(editors.getOrNull(cursor + i)?.text?.toString()?.trim().orEmpty())
            }
            cursor += slots
            typed[field.id] = field.joinValues(parts)
        }
    }

    private fun focusNext(from: Int) {
        val next = editors.getOrNull(from + 1)
        if (next != null) next.requestFocus() else confirm()
    }

    private fun advanceOnce(action: () -> Unit) {
        val now = SystemClock.uptimeMillis()
        if (now - lastAdvanceAt < 220L) return
        lastAdvanceAt = now
        action()
    }

    private fun applyLastValues() {
        if (lastValues.isEmpty()) {
            Toast.makeText(context, R.string.no_last_values, Toast.LENGTH_SHORT).show()
            return
        }
        var filled = 0
        var cursor = 0
        category.activeFields().forEach { field ->
            val slots = field.slots()
            val stored = lastValues[field.id]
            if (!stored.isNullOrBlank()) {
                val parts = field.splitValue(stored)
                for (i in 0 until slots) {
                    val et = editors.getOrNull(cursor + i)
                    val candidate = parts.getOrElse(i) { "" }
                    if (et != null && et.text.isNullOrBlank() && candidate.isNotBlank()) {
                        et.setText(candidate)
                        filled++
                    }
                }
            }
            cursor += slots
        }
        val msg = if (filled == 0) {
            context.getString(R.string.reuse_nothing_empty)
        } else {
            context.getString(R.string.reused_count, filled)
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    private fun updateSavePreview() {
        val folder = PhotoSaver.sanitizeFolder(template.effectivePhotoFolder()).ifEmpty { null }
        val mode = template.namingRule().resolvedMode()
        if (folder == null && mode == PhotoNamingMode.DEFAULT) {
            binding.tvSavePreview.visibility = View.GONE
            return
        }
        val currentValues = LinkedHashMap<String, String>()
        var cursor = 0
        category.activeFields().forEach { field ->
            val slots = field.slots()
            val parts = (0 until slots).map { offset ->
                editors.getOrNull(cursor + offset)?.text?.toString()?.trim().orEmpty()
            }
            cursor += slots
            currentValues[field.id] = field.joinValues(parts)
        }
        val input = PhotoNameGenerator.fromTemplate(
            template = template,
            category = category,
            stickyValues = stickyValues,
            measureValues = currentValues,
            timeMillis = capturedAt
        )
        val fileName = PhotoNameGenerator.generateFileName(template.namingRule(), input)
        val target = if (folder != null) "$folder/$fileName" else fileName
        binding.tvSavePreview.text = context.getString(R.string.save_preview_fmt, target)
        binding.tvSavePreview.visibility = View.VISIBLE
    }

    private fun warning(field: FieldDef, slot: Int, value: String): String? {
        if (field.type == FieldType.TEXT || field.isChainage()) return null
        val previous = field.splitValue(lastValues[field.id].orEmpty()).getOrNull(slot)
        return ReadingChecks.warning(value, previous, field.warningRange)
    }

    private fun confirm() {
        if (confirmed) return
        collectTyped()
        val warnings = mutableListOf<String>()
        val values = LinkedHashMap<String, String>()
        var cursor = 0

        for (field in category.activeFields()) {
            val slots = field.slots()
            val rawValue = typed[field.id].orEmpty().trim()
            if (!field.isChainage() && rawValue.isNotEmpty() && !accepts(field.type, rawValue)) {
                val target = editors.getOrNull(cursor)
                target?.error = context.getString(R.string.err_number)
                target?.requestFocus()
                Toast.makeText(context, R.string.err_number, Toast.LENGTH_SHORT).show()
                return
            }
            if (field.isChainage() && template.autoChainage && rawValue.isNotBlank()) {
                val metres = Chainage.parse(rawValue)
                val limit = template.advanceLimit()
                val error = when {
                    metres == null -> context.getString(R.string.err_chainage_invalid)
                    lastChainage != null && Chainage.exceedsLimit(lastChainage, metres, limit) ->
                        context.getString(
                            R.string.err_chainage_limit,
                            Chainage.format(lastChainage),
                            limit
                        )
                    else -> null
                }
                if (error != null) {
                    editors[cursor].error = error
                    editors[cursor].requestFocus()
                    return
                }
            }
            field.splitValue(rawValue).forEachIndexed { i, slotVal ->
                warning(field, i, slotVal)?.let { reason ->
                    val label = if (slots == 1) field.label else "${field.label}（${i + 1}）"
                    warnings.add("$label $slotVal ${field.unit} · $reason")
                }
            }
            cursor += slots
            values[field.id] = rawValue
        }

        ReadingDialogs.confirm(context, warnings) {
            if (!confirmed) {
                confirmed = true
                dismiss()
                onConfirmed(category.id, values)
            }
        }
    }

    private fun accepts(type: FieldType, raw: String): Boolean = when (type) {
        FieldType.DECIMAL -> raw.split("/").all {
            it.isBlank() || it.trim().toDoubleOrNull()?.isFinite() == true
        }
        FieldType.INTEGER -> raw.split("/").all {
            it.isBlank() || it.trim().toLongOrNull() != null
        }
        FieldType.TEXT -> true
    }

    fun showForm() {
        show()
        val dm = context.resources.displayMetrics
        val maxWidth = context.resources.getDimensionPixelSize(R.dimen.dialog_max_width)
        window?.apply {
            setLayout(
                minOf((dm.widthPixels * 0.94f).toInt(), maxWidth),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setDimAmount(0.55f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        }
        val first = editors.firstOrNull() ?: return
        first.post {
            first.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(first, InputMethodManager.SHOW_IMPLICIT)
        }
    }
}
