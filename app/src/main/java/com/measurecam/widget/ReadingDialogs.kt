package com.measurecam.widget

import android.app.AlertDialog
import android.content.Context
import android.util.TypedValue
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.measurecam.R
import com.measurecam.data.FieldType
import com.measurecam.data.ReadingRange
import com.measurecam.ui.applyFieldInputType
import com.measurecam.ui.dp

object ReadingDialogs {
    fun range(
        context: Context,
        title: String,
        initial: ReadingRange?,
        apply: (ReadingRange?) -> Unit
    ) {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = context.dp(20)
            setPadding(pad, context.dp(8), pad, context.dp(4))
        }

        fun addInput(labelRes: Int, value: Double?, topMarginDp: Int = 0): EditText {
            box.addView(
                TextView(context).apply {
                    text = context.getString(labelRes)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_caption))
                    setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                    setPadding(0, context.dp(topMarginDp), 0, context.dp(4))
                }
            )
            return EditText(context).apply {
                isSingleLine = true
                applyFieldInputType(FieldType.DECIMAL)
                hint = context.getString(R.string.range_unlimited)
                minHeight = context.dp(48)
                setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
                background = ContextCompat.getDrawable(context, R.drawable.bg_value_box)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setHintTextColor(ContextCompat.getColor(context, R.color.text_hint))
                setText(value?.toString().orEmpty())
                box.addView(this)
            }
        }

        val low = addInput(R.string.range_low, initial?.min)
        val high = addInput(R.string.range_high, initial?.max, topMarginDp = 12)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.range_dialog_title, title))
            .setMessage(R.string.range_dialog_message)
            .setView(box)
            .setPositiveButton(R.string.apply, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val parsed = listOf(low, high).map { field ->
                    val raw = field.text.toString().trim()
                    if (raw.isEmpty()) null
                    else raw.toDoubleOrNull()?.takeIf { it.isFinite() } ?: run {
                        field.error = context.getString(R.string.range_err_invalid)
                        return@setOnClickListener
                    }
                }
                val min = parsed[0]
                val max = parsed[1]
                if (min != null && max != null && min > max) {
                    high.error = context.getString(R.string.range_err_order)
                    return@setOnClickListener
                }
                apply(if (min == null && max == null) null else ReadingRange(min, max))
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    fun confirm(context: Context, warnings: List<String>, save: () -> Unit) {
        if (warnings.isEmpty()) {
            save()
            return
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.reading_confirm_title)
            .setMessage(warnings.joinToString("\n"))
            .setPositiveButton(R.string.reading_confirm_save) { _, _ -> save() }
            .setNegativeButton(R.string.reading_confirm_back, null)
            .show()
    }
}
