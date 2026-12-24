package com.measurecam.capture

import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import com.measurecam.R
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.WatermarkAnchor
import com.measurecam.data.WatermarkArea
import com.measurecam.data.WatermarkPosition
import com.measurecam.ui.dp
import kotlin.math.hypot

/**
 * 封装取景页水印预览块的可移动区域计算、锚点/自定义位置映射与拖动持久化。
 */
class WatermarkPreviewDragController(
    private val root: View,
    private val topBar: View,
    private val bottomBar: View,
    private val previewView: View,
    private val templateProvider: () -> CaptureTemplate?,
    private val isBusy: () -> Boolean,
    private val onPositionCommitted: (WatermarkPosition) -> Unit
) {
    private var draggingPosition: WatermarkPosition? = null
    private val slop = ViewConfiguration.get(previewView.context).scaledTouchSlop

    fun attach() {
        previewView.contentDescription =
            previewView.context.getString(R.string.watermark_preview_drag_desc)

        previewView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            templateProvider()?.let { applyAnchor(it.anchor()) }
        }
        bottomBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            templateProvider()?.let { applyAnchor(it.anchor()) }
        }

        var startX = 0f
        var startY = 0f
        var originX = 0f
        var originY = 0f

        previewView.setOnTouchListener { _, event ->
            val template = templateProvider() ?: return@setOnTouchListener false
            if (isBusy()) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    originX = previewView.x
                    originY = previewView.y
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    if (draggingPosition != null || hypot(dx, dy) >= slop) {
                        draggingPosition = previewArea().positionAt(originX + dx, originY + dy)
                        applyAnchor(template.anchor())
                    }
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        val committed = draggingPosition
                        draggingPosition = null
                        if (committed != null) {
                            onPositionCommitted(committed)
                        } else {
                            previewView.performClick()
                        }
                        applyAnchor(template.anchor())
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    draggingPosition = null
                    applyAnchor(template.anchor())
                }
            }
            true
        }
    }

    fun applyAnchor(anchor: WatermarkAnchor) {
        val template = templateProvider()
        val point = (
            draggingPosition
                ?: template?.watermarkPosition
                ?: WatermarkPosition.fromAnchor(anchor)
            ).bounded()
        val area = previewArea()
        val lp = previewView.layoutParams as FrameLayout.LayoutParams
        val gravity = Gravity.TOP or Gravity.START
        if (lp.gravity != gravity || lp.marginStart != 0 || lp.topMargin != 0 || lp.bottomMargin != 0) {
            lp.gravity = gravity
            lp.setMargins(0, 0, 0, 0)
            lp.marginStart = 0
            lp.marginEnd = 0
            previewView.layoutParams = lp
        }
        previewView.translationX = area.x(point)
        previewView.translationY = area.y(point)
    }

    private fun previewArea(): WatermarkArea {
        val edge = previewView.dp(12).toFloat()
        val top = topBar.bottom + edge
        val bottom = bottomBar.top - edge
        return WatermarkArea(
            left = edge,
            top = top,
            travelX = (root.width - previewView.width - 2 * edge).coerceAtLeast(0f),
            travelY = (bottom - top - previewView.height).coerceAtLeast(0f)
        )
    }
}
