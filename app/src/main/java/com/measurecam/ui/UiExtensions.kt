package com.measurecam.ui

import android.content.Context
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.measurecam.R
import com.measurecam.data.FieldType

fun Context.dp(value: Int): Int =
    TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

fun View.dp(value: Int): Int = context.dp(value)

fun Context.showToast(message: String, duration: Int = Toast.LENGTH_SHORT) {
    Toast.makeText(this, message, duration).show()
}

fun Context.showToast(resId: Int, duration: Int = Toast.LENGTH_SHORT) {
    Toast.makeText(this, resId, duration).show()
}

/**
 * 根据字段类型配置输入法键盘类型；小数和整数均允许负号输入。
 */
fun EditText.applyFieldInputType(type: FieldType) {
    inputType = when (type) {
        FieldType.DECIMAL ->
            InputType.TYPE_CLASS_NUMBER or
                InputType.TYPE_NUMBER_FLAG_DECIMAL or
                InputType.TYPE_NUMBER_FLAG_SIGNED
        FieldType.INTEGER ->
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
        FieldType.TEXT ->
            InputType.TYPE_CLASS_TEXT
    }
}

/**
 * 点击已填输入框时在 ACTION_UP 之后补一次全选，方便工地现场直接覆盖旧读数。
 */
fun EditText.applySelectAllOnTap() {
    setOnTouchListener { view, event ->
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            view.post {
                if (selectionStart == selectionEnd && text.isNotEmpty()) {
                    setSelection(0, text.length)
                }
            }
        }
        false
    }
}

/**
 * 统一的取景页/速录弹窗芯片控件，保证间距、字号、圆角和选中状态一致。
 */
fun Context.createSelectableChip(text: String, selected: Boolean): TextView =
    TextView(this).apply {
        this.text = text
        setTextColor(ContextCompat.getColor(context, R.color.white))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_body_sm))
        val h = dp(12)
        val v = dp(6)
        setPadding(h, v, h, v)
        minHeight = dp(34)
        gravity = Gravity.CENTER_VERTICAL
        background = ContextCompat.getDrawable(context, R.drawable.bg_chip)
        isSelected = selected
        maxLines = 1
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8) }
    }

/**
 * 动态适配系统状态栏、刘海屏和导航栏安全区，在初始 padding 上叠加 insets。
 */
fun View.applyEdgeInsets(applyTop: Boolean = false, applyBottom: Boolean = false) {
    val initialTop = paddingTop
    val initialBottom = paddingBottom
    val initialLeft = paddingLeft
    val initialRight = paddingRight
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, windowInsets ->
        val bars = windowInsets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        view.setPadding(
            initialLeft,
            initialTop + if (applyTop) bars.top else 0,
            initialRight,
            initialBottom + if (applyBottom) bars.bottom else 0
        )
        windowInsets
    }
    ViewCompat.requestApplyInsets(this)
}
