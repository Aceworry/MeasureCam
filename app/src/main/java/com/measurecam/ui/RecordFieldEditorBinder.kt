package com.measurecam.ui

import android.app.AlertDialog
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.measurecam.R
import com.measurecam.data.FieldType
import com.measurecam.data.RecordField
import com.measurecam.databinding.ItemEditFieldBinding
import com.measurecam.util.ReadingChecks
import com.measurecam.widget.StyleDialogs

/**
 * 构建记录编辑页的测量字段行、常驻信息行以及“添加一行数值”弹窗。
 */
class RecordFieldEditorBinder(
    private val context: Context,
    private val layoutInflater: LayoutInflater,
    private val onValueChanged: () -> Unit
) {

    fun bindRows(
        container: LinearLayout,
        items: MutableList<RecordField>,
        emptyTextRes: Int,
        textOnly: Boolean = false,
        warningProvider: ((RecordField, Int, String) -> String?)? = null
    ) {
        container.removeAllViews()
        if (items.isEmpty()) {
            val empty = TextView(context).apply {
                text = context.getString(emptyTextRes)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, context.resources.getDimension(R.dimen.text_body_sm))
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                setPadding(0, dp(8), 0, dp(8))
            }
            container.addView(empty)
            return
        }

        items.forEachIndexed { index, field ->
            if (index > 0) {
                val divider = View(context).apply {
                    setBackgroundColor(ContextCompat.getColor(context, R.color.divider))
                }
                container.addView(
                    divider,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        bottomMargin = dp(8)
                    }
                )
            }
            container.addView(
                buildRow(
                    parent = container,
                    field = field,
                    textOnly = textOnly,
                    warningProvider = warningProvider,
                    onRemove = {
                        items.removeAt(index)
                        bindRows(container, items, emptyTextRes, textOnly, warningProvider)
                        onValueChanged()
                    }
                )
            )
        }
    }

    private fun buildRow(
        parent: LinearLayout,
        field: RecordField,
        textOnly: Boolean,
        warningProvider: ((RecordField, Int, String) -> String?)?,
        onRemove: () -> Unit
    ): View {
        val row = ItemEditFieldBinding.inflate(layoutInflater, parent, false)
        row.tvLabel.text = field.label
        row.tvUnit.text = field.unit
        row.tvUnit.visibility = if (field.unit.isBlank()) View.GONE else View.VISIBLE
        row.btnFormat.setOnClickListener {
            StyleDialogs.field(context, field.label, field.appearance) { updated ->
                field.appearance = updated
                onValueChanged()
            }
        }
        row.btnRemove.setOnClickListener { onRemove() }

        val values = field.valueList().ifEmpty { listOf("") }
        row.valueContainer.removeAllViews()

        values.forEachIndexed { slotIndex, initial ->
            val edit = EditText(context).apply {
                setText(initial)
                isSingleLine = true
                setTextSize(TypedValue.COMPLEX_UNIT_PX, context.resources.getDimension(R.dimen.text_body_lg))
                minHeight = dp(48)
                contentDescription = if (values.size > 1) "${field.label} ${slotIndex + 1}" else field.label
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = ContextCompat.getDrawable(context, R.drawable.bg_value_box)
                hint = if (values.size > 1) context.getString(R.string.edit_value_index, slotIndex + 1) else null
                if (textOnly) {
                    inputType = InputType.TYPE_CLASS_TEXT
                } else {
                    applyFieldInputType(field.inputFieldType())
                }
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setHintTextColor(ContextCompat.getColor(context, R.color.text_hint))
                imeOptions = EditorInfo.IME_ACTION_NEXT
                applySelectAllOnTap()
            }
            edit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val updated = field.valueList().toMutableList()
                    while (updated.size <= slotIndex) updated.add("")
                    val value = s?.toString().orEmpty()
                    updated[slotIndex] = value
                    field.values = updated
                    edit.error = warningProvider?.invoke(field, slotIndex, value)
                    onValueChanged()
                }
            })
            row.valueContainer.addView(
                edit,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (slotIndex > 0) marginStart = dp(8)
                }
            )
        }
        return row.root
    }

    fun showAddFieldDialog(onAdded: (RecordField) -> Unit) {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, dp(8), pad, dp(4))
        }

        fun makeInput(hintRes: Int, topMarginDp: Int = 0): EditText =
            EditText(context).apply {
                hint = context.getString(hintRes)
                inputType = InputType.TYPE_CLASS_TEXT
                isSingleLine = true
                minHeight = dp(48)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = ContextCompat.getDrawable(context, R.drawable.bg_value_box)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setHintTextColor(ContextCompat.getColor(context, R.color.text_hint))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(topMarginDp) }
            }

        val etLabel = makeInput(R.string.edit_field_label_hint)
        val etValue = makeInput(R.string.edit_field_value_hint, topMarginDp = 10)
        val etUnit = makeInput(R.string.edit_field_unit_hint, topMarginDp = 10)

        box.addView(etLabel)
        box.addView(etValue)
        box.addView(etUnit)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.edit_add_field)
            .setView(box)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val label = etLabel.text.toString().trim()
                if (label.isEmpty()) {
                    etLabel.error = context.getString(R.string.edit_field_label_required)
                    return@setOnClickListener
                }
                onAdded(
                    RecordField(
                        label = label,
                        unit = etUnit.text.toString().trim(),
                        values = listOf(etValue.text.toString().trim())
                    )
                )
                dialog.dismiss()
            }
            dialog.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            )
            etLabel.requestFocus()
            etLabel.postDelayed({
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(etLabel, InputMethodManager.SHOW_IMPLICIT)
            }, 120)
        }
        dialog.show()
    }

    private fun dp(value: Int): Int = context.dp(value)

    companion object {
        fun readingWarning(
            field: RecordField,
            slot: Int,
            raw: String,
            originalValues: Map<RecordField, List<String>>
        ): String? {
            if (field.inputFieldType() == FieldType.TEXT || field.isChainage()) return null
            val before = originalValues[field]?.getOrNull(slot)
            if (before == raw) return null
            return ReadingChecks.warning(raw, before, field.warningRange)
        }
    }
}
