package com.measurecam.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 统一封装应用级 SharedPreferences("measurecam") 的读写。
 * 键名与历史版本保持完全一致，确保升级后常驻字段值与变焦倍率不丢失。
 */
object AppPreferences {
    private const val PREF_NAME = "measurecam"
    private const val KEY_ZOOM = "zoom_ratio"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun stickyKey(templateId: String, fieldId: String): String =
        "sticky:$templateId:$fieldId"

    fun stickyValue(context: Context, templateId: String, field: StickyField): String =
        prefs(context).getString(stickyKey(templateId, field.id), field.value) ?: field.value

    fun stickyValuesFor(context: Context, template: CaptureTemplate): Map<String, String> =
        template.activeSticky().associate { field ->
            field.id to stickyValue(context, template.id, field)
        }

    fun setStickyValue(context: Context, templateId: String, fieldId: String, value: String) {
        prefs(context).edit().putString(stickyKey(templateId, fieldId), value).apply()
    }

    fun zoomRatio(context: Context): Float =
        prefs(context).getFloat(KEY_ZOOM, 1f)

    fun setZoomRatio(context: Context, ratio: Float) {
        prefs(context).edit().putFloat(KEY_ZOOM, ratio).apply()
    }
}
