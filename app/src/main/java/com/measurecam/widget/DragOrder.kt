package com.measurecam.widget

import android.content.ClipData
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.DragEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.measurecam.R
import com.measurecam.ui.dp

/** 直接移动原来的 View，保留焦点内容、字段 ID 和尚未保存的输入。 */
object DragOrder {

    private data class Drag(val row: View, val parent: LinearLayout)

    fun handle(row: View, container: LinearLayout): ImageView {
        val context = row.context
        val size = context.dp(48)
        val pad = context.dp(12)
        val selectable = TypedValue().also {
            context.theme.resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, it, true
            )
        }
        return ImageView(context).apply {
            setImageResource(R.drawable.ic_drag_handle)
            ImageViewCompat.setImageTintList(
                this,
                ColorStateList.valueOf(ContextCompat.getColor(context, R.color.text_secondary))
            )
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(pad, pad, pad, pad)
            setBackgroundResource(selectable.resourceId)
            contentDescription = context.getString(R.string.drag_order_desc)
            layoutParams = LinearLayout.LayoutParams(size, size)
            attachHandle(this, row, container)
        }
    }

    fun attachHandle(handleView: View, row: View, container: LinearLayout) {
        handleView.contentDescription = row.context.getString(R.string.drag_order_desc)
        handleView.setOnLongClickListener {
            row.startDragAndDrop(
                ClipData.newPlainText("order", ""),
                View.DragShadowBuilder(row),
                Drag(row, container),
                0
            )
        }
        handleView.setOnClickListener {
            val ctx = row.context
            MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.drag_order_title)
                .setItems(
                    arrayOf(
                        ctx.getString(R.string.drag_move_up),
                        ctx.getString(R.string.drag_move_down)
                    )
                ) { _, which ->
                    val from = container.indexOfChild(row)
                    val delta = if (which == 0) -1 else 1
                    move(container, row, (from + delta).coerceIn(0, container.childCount - 1))
                }
                .show()
        }
        container.setOnDragListener { _, event ->
            val drag = event.localState as? Drag
            if (drag?.parent !== container) return@setOnDragListener false
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> {
                    drag.row.alpha = 0.35f
                    true
                }
                DragEvent.ACTION_DRAG_LOCATION -> {
                    val target = (0 until container.childCount).firstOrNull { index ->
                        val child = container.getChildAt(index)
                        event.y < child.top + child.height / 2f
                    } ?: container.childCount
                    val from = container.indexOfChild(drag.row)
                    val destination = (if (target > from) target - 1 else target)
                        .coerceIn(0, container.childCount - 1)
                    move(container, drag.row, destination)
                    autoScrollIfNearEdge(container, event.y)
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    drag.row.alpha = 1f
                    true
                }
                else -> true
            }
        }
    }

    private fun autoScrollIfNearEdge(container: LinearLayout, eventY: Float) {
        var ancestor = container.parent
        while (ancestor != null && ancestor !is ScrollView) {
            ancestor = ancestor.parent
        }
        val scroll = ancestor as? ScrollView ?: return
        val here = IntArray(2)
        val there = IntArray(2)
        container.getLocationOnScreen(here)
        scroll.getLocationOnScreen(there)
        val y = here[1] + eventY - there[1]
        val edge = container.dp(64)
        if (y < edge) scroll.smoothScrollBy(0, -24)
        else if (y > scroll.height - edge) scroll.smoothScrollBy(0, 24)
    }

    fun move(container: LinearLayout, row: View, to: Int) {
        if (container.indexOfChild(row) == to) return
        container.removeView(row)
        container.addView(row, to)
    }
}
