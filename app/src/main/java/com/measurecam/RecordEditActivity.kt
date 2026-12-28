package com.measurecam

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.measurecam.data.CaptureRecord
import com.measurecam.data.RecordField
import com.measurecam.data.RecordRepository
import com.measurecam.data.WatermarkAnchor
import com.measurecam.data.WatermarkPosition
import com.measurecam.data.WatermarkStyle
import com.measurecam.databinding.ActivityRecordEditBinding
import com.measurecam.render.CaptureMetaFactory
import com.measurecam.storage.RecordPhotoEditor
import com.measurecam.ui.RecordFieldEditorBinder
import com.measurecam.ui.showToast
import com.measurecam.util.Chainage
import com.measurecam.widget.PhotoWatermarkDrag
import com.measurecam.widget.ReadingDialogs
import com.measurecam.widget.StyleDialogs
import java.util.IdentityHashMap
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * 编辑已拍摄照片的数值、常驻信息、水印位置、字号与样式。
 */
class RecordEditActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_RECORD_ID = "record_id"
        private const val PREVIEW_DEBOUNCE_MS = 240L
    }

    private lateinit var binding: ActivityRecordEditBinding
    private lateinit var fieldBinder: RecordFieldEditorBinder
    private lateinit var drag: PhotoWatermarkDrag

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var record: CaptureRecord? = null
    private val fields = mutableListOf<RecordField>()
    private val stickies = mutableListOf<RecordField>()
    private val originalValues = IdentityHashMap<RecordField, List<String>>()

    private var customPosition: WatermarkPosition? = null
    private var anchor = WatermarkAnchor.BOTTOM_LEFT
    private var wmScale = 1f
    private var wmStyle = WatermarkStyle()

    private var previewBase: Bitmap? = null
    private var previewGeneration = 0
    private var saving = false

    private val previewTask = Runnable { renderPreview() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRecordEditBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        fieldBinder = RecordFieldEditorBinder(this, layoutInflater) { schedulePreview() }
        drag = PhotoWatermarkDrag(binding.ivPreview) { position ->
            customPosition = position
            updateAnchorLabel()
        }

        binding.btnSave.isEnabled = false
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = confirmLeave()
        })

        val id = intent.getStringExtra(EXTRA_RECORD_ID)
        if (id.isNullOrBlank()) {
            finish()
            return
        }

        binding.previewLoading.visibility = View.VISIBLE
        io.execute {
            val found = runCatching { RecordRepository.find(this, id) }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (found == null) {
                    showToast(R.string.edit_record_missing)
                    finish()
                    return@runOnUiThread
                }
                bind(found)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacks(previewTask)
        previewGeneration++
        drag.clear()
        binding.ivPreview.setImageDrawable(null)
        io.execute {
            previewBase?.recycle()
            previewBase = null
        }
        io.shutdown()
    }

    override fun onSupportNavigateUp(): Boolean {
        confirmLeave()
        return true
    }

    private fun confirmLeave() {
        if (saving) {
            showToast(R.string.edit_saving_wait)
            return
        }
        val r = record
        val changed = r != null && (
            fields != r.fieldList() ||
                stickies != r.stickyList() ||
                wmStyle != (r.watermarkStyle ?: WatermarkStyle()) ||
                anchor != r.anchor() ||
                customPosition != r.watermarkPosition ||
                abs(wmScale - (r.watermarkScale ?: 1f)) > 0.005f
            )
        if (!changed) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_unsaved_title)
            .setMessage(R.string.edit_unsaved_message)
            .setPositiveButton(R.string.edit_save) { _, _ -> save() }
            .setNeutralButton(R.string.edit_discard) { _, _ -> finish() }
            .setNegativeButton(R.string.edit_keep_editing, null)
            .show()
    }

    private fun bind(r: CaptureRecord) {
        record = r
        fields.clear()
        fields.addAll(r.fieldList().map { it.copy(values = it.valueList().toList()) })
        originalValues.clear()
        fields.forEach { originalValues[it] = it.valueList().toList() }

        stickies.clear()
        stickies.addAll(r.stickyList().map { it.copy(values = it.valueList().toList()) })

        wmStyle = r.watermarkStyle ?: WatermarkStyle()
        anchor = r.anchor()
        customPosition = r.watermarkPosition
        wmScale = (r.watermarkScale ?: 1f).coerceIn(0.7f, 1.8f)

        binding.tvCategory.text = r.categoryName.ifBlank { getString(R.string.edit_no_category) }
        binding.tvCategory.visibility = if (r.categoryName.isBlank()) View.GONE else View.VISIBLE

        binding.anchorPicker.setAnchor(anchor)
        updateAnchorLabel()
        binding.anchorPicker.onAnchorChanged = { selected ->
            anchor = selected
            customPosition = null
            updateAnchorLabel()
            schedulePreview()
        }

        binding.seekScale.progress = ((wmScale - 0.7f) * 100f).toInt().coerceIn(0, 110)
        updateScaleLabel()
        binding.seekScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                wmScale = 0.7f + progress / 100f
                updateScaleLabel()
                if (fromUser) schedulePreview()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        binding.btnWatermarkStyle.setOnClickListener {
            StyleDialogs.watermark(this, wmStyle, wmScale, false, allowWeather = false) { style, scale, _ ->
                wmStyle = style
                wmScale = scale
                binding.seekScale.progress = ((wmScale - 0.7f) * 100f).toInt().coerceIn(0, 110)
                updateScaleLabel()
                schedulePreview()
            }
        }
        binding.btnAddField.setOnClickListener {
            fieldBinder.showAddFieldDialog { newField ->
                fields.add(newField)
                rebuildFieldRows()
                schedulePreview()
            }
        }
        binding.btnCancel.setOnClickListener { confirmLeave() }
        binding.btnSave.setOnClickListener { save() }

        rebuildFieldRows()
        rebuildStickyRows()

        if (!r.editable()) {
            binding.tvHint.visibility = View.GONE
            binding.tvWarningBanner.setText(R.string.edit_no_original_hint)
            binding.tvWarningBanner.visibility = View.VISIBLE
            binding.btnAddField.visibility = View.GONE
            binding.btnSave.isEnabled = false
            binding.btnSave.alpha = 0.45f
            binding.seekScale.isEnabled = false
            binding.btnWatermarkStyle.isEnabled = false
            binding.anchorPicker.isEnabled = false
            loadFallbackPreview(r)
            return
        }

        binding.tvWarningBanner.visibility = View.GONE
        binding.tvHint.visibility = View.VISIBLE
        binding.tvHint.setText(R.string.edit_hint)
        loadPreviewBase(r)
    }

    private fun updateAnchorLabel() {
        binding.anchorPicker.hasCustomPosition = customPosition != null
        val names = resources.getStringArray(R.array.anchor_names)
        binding.tvAnchorValue.text = customPosition?.let {
            String.format(
                Locale.getDefault(),
                getString(R.string.edit_custom_pos_fmt),
                it.x * 100,
                it.y * 100
            )
        } ?: names.getOrElse(anchor.ordinal) { "" }
    }

    private fun updateScaleLabel() {
        binding.tvScaleValue.text = String.format(Locale.US, "%.1f×", wmScale)
    }

    private fun loadPreviewBase(r: CaptureRecord) {
        binding.previewLoading.visibility = View.VISIBLE
        io.execute {
            val base = RecordPhotoEditor.loadPreviewBase(this, r.originalName)
            if (base == null) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.tvHint.visibility = View.GONE
                    binding.tvWarningBanner.setText(R.string.edit_original_lost)
                    binding.tvWarningBanner.visibility = View.VISIBLE
                    binding.btnSave.isEnabled = false
                    loadFallbackPreview(r)
                }
                return@execute
            }
            previewBase = base
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.previewLoading.visibility = View.GONE
                binding.btnSave.isEnabled = true
                schedulePreview(immediate = true)
            }
        }
    }

    private fun loadFallbackPreview(r: CaptureRecord) {
        io.execute {
            val bmp = RecordPhotoEditor.loadFallbackPreview(this, r.photoName, r.photoFolder)
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    bmp?.recycle()
                    return@runOnUiThread
                }
                binding.previewLoading.visibility = View.GONE
                if (bmp != null) binding.ivPreview.setImageBitmap(bmp)
                else binding.ivPreview.setImageResource(R.drawable.bg_watermark)
            }
        }
    }

    private fun rebuildFieldRows() {
        fieldBinder.bindRows(
            container = binding.fieldContainer,
            items = fields,
            emptyTextRes = R.string.edit_no_fields,
            textOnly = false,
            warningProvider = { field, slot, value ->
                RecordFieldEditorBinder.readingWarning(field, slot, value, originalValues)
            }
        )
    }

    private fun rebuildStickyRows() {
        fieldBinder.bindRows(
            container = binding.stickyContainer,
            items = stickies,
            emptyTextRes = R.string.edit_no_sticky,
            textOnly = true
        )
    }

    private fun schedulePreview(immediate: Boolean = false) {
        if (isFinishing || isDestroyed || saving) return
        previewGeneration++
        main.removeCallbacks(previewTask)
        if (immediate) main.post(previewTask)
        else main.postDelayed(previewTask, PREVIEW_DEBOUNCE_MS)
    }

    private fun renderPreview() {
        val base = previewBase ?: return
        val current = record ?: return
        val gen = previewGeneration
        val scale = wmScale
        val meta = CaptureMetaFactory.fromRecord(current, stickies, fields, wmStyle)

        io.execute {
            val layer = RecordPhotoEditor.renderWatermarkLayer(base, meta, scale)
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != previewGeneration) {
                    layer.bitmap?.recycle()
                    return@runOnUiThread
                }
                drag.show(
                    base,
                    layer.bitmap,
                    layer.travelArea,
                    customPosition ?: WatermarkPosition.fromAnchor(anchor)
                )
            }
        }
    }

    private fun save() {
        val r = record ?: return
        if (saving) return
        if (!r.editable()) {
            showToast(R.string.edit_no_original_hint)
            return
        }

        val warnings = fields.flatMap { field ->
            field.valueList().mapIndexedNotNull { slot, value ->
                RecordFieldEditorBinder.readingWarning(field, slot, value, originalValues)?.let { reason ->
                    "${field.label}（${slot + 1}） $value · $reason"
                }
            }
        }
        ReadingDialogs.confirm(this, warnings) { saveConfirmed(r) }
    }

    private fun saveConfirmed(r: CaptureRecord) {
        if (saving) return
        saving = true
        setFormEnabled(false)
        main.removeCallbacks(previewTask)
        previewGeneration++
        binding.btnSave.isEnabled = false
        binding.btnSave.setText(R.string.saving)

        val newFields = fields.map { it.copy(values = it.valueList().map(String::trim)) }
        val newStickies = stickies.map { it.copy(values = it.valueList().map(String::trim)) }
        val chainField = newFields.firstOrNull { it.isChainage() }
        val chainText = chainField?.valueList()?.firstOrNull()?.trim().orEmpty()
        val hasChainage = chainField != null || r.fieldList().any { it.isChainage() }

        val updated = r.copy(
            sticky = newStickies,
            fields = newFields,
            chainage = if (hasChainage) chainText else r.chainage,
            chainageMeters = if (hasChainage) Chainage.parse(chainText) else r.chainageMeters,
            watermarkAnchor = anchor.key,
            watermarkPosition = customPosition,
            watermarkScale = wmScale,
            watermarkStyle = wmStyle
        )
        val meta = CaptureMetaFactory.fromRecord(updated, newStickies, newFields, wmStyle)

        io.execute {
            val outcome = RecordPhotoEditor.saveEditedRecord(this, updated, meta)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (outcome) {
                    RecordPhotoEditor.SaveOutcome.SAVED -> {
                        showToast(R.string.edit_saved)
                        finish()
                    }
                    RecordPhotoEditor.SaveOutcome.ORIGINAL_LOST ->
                        restoreEditingState(R.string.edit_original_lost)
                    RecordPhotoEditor.SaveOutcome.WRITE_FAILED ->
                        restoreEditingState(R.string.edit_write_failed)
                    RecordPhotoEditor.SaveOutcome.RECORD_WRITE_FAILED ->
                        restoreEditingState(R.string.edit_record_write_failed)
                }
            }
        }
    }

    private fun restoreEditingState(messageRes: Int) {
        saving = false
        setFormEnabled(true)
        binding.btnSave.isEnabled = true
        binding.btnSave.setText(R.string.edit_save)
        showToast(messageRes)
    }

    private fun setFormEnabled(enabled: Boolean) {
        fun apply(view: View) {
            view.isEnabled = enabled
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) apply(view.getChildAt(i))
            }
        }
        apply(binding.formScroll)
        binding.btnCancel.isEnabled = enabled
    }
}
