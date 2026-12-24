package com.measurecam

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.Gson
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.FieldDef
import com.measurecam.data.MeasureCategory
import com.measurecam.data.StickyField
import com.measurecam.data.TemplateRepository
import com.measurecam.databinding.ActivityTemplateEditBinding
import com.measurecam.ui.TemplateFormBinder
import com.measurecam.ui.showToast
import com.measurecam.widget.StyleDialogs

class TemplateEditActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ID = "template_id"
    }

    private lateinit var binding: ActivityTemplateEditBinding
    private lateinit var formBinder: TemplateFormBinder
    private var template: CaptureTemplate? = null
    private var initialSnapshotJson: String = ""
    private val gson = Gson()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTemplateEditBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val id = intent.getStringExtra(EXTRA_ID)
        val found = TemplateRepository.load(this).firstOrNull { it.id == id }
        if (found == null) {
            finish()
            return
        }

        val draft = gson.fromJson(gson.toJson(found), CaptureTemplate::class.java)
        template = draft
        formBinder = TemplateFormBinder(this, layoutInflater, binding)
        formBinder.bind(draft)
        initialSnapshotJson = gson.toJson(formBinder.snapshot(draft))

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = confirmLeave()
        })

        binding.btnStyle.setOnClickListener {
            val current = template ?: return@setOnClickListener
            StyleDialogs.watermark(
                this, current.watermarkStyle, current.scale(), current.showWeather
            ) { style, scale, weather ->
                current.watermarkStyle = style
                current.watermarkScale = scale
                current.showWeather = weather
            }
        }
        binding.btnAddSticky.setOnClickListener {
            formBinder.addStickyRow(StickyField(label = ""))
        }
        binding.btnAddCategory.setOnClickListener {
            formBinder.addCategoryBlock(
                MeasureCategory(name = "", fields = mutableListOf(FieldDef(label = "")))
            )
        }
        binding.btnSave.setOnClickListener { saveAndFinish() }
    }

    override fun onSupportNavigateUp(): Boolean {
        confirmLeave()
        return true
    }

    private fun confirmLeave() {
        val current = template ?: run {
            finish()
            return
        }
        val currentJson = gson.toJson(formBinder.snapshot(current))
        if (currentJson == initialSnapshotJson) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_unsaved_title)
            .setMessage(R.string.edit_unsaved_message)
            .setPositiveButton(R.string.action_save_template) { _, _ -> saveAndFinish() }
            .setNeutralButton(R.string.edit_discard) { _, _ -> finish() }
            .setNegativeButton(R.string.edit_keep_editing, null)
            .show()
    }

    private fun saveAndFinish() {
        val current = template ?: return
        val collected = formBinder.collectOrNull(current) ?: return
        val list = TemplateRepository.load(this)
        val index = list.indexOfFirst { it.id == collected.id }
        if (index < 0) return

        val updated = list.toMutableList().apply { set(index, collected) }
        if (!TemplateRepository.save(this, updated)) {
            showToast(R.string.record_write_failed, android.widget.Toast.LENGTH_LONG)
            return
        }
        showToast(R.string.template_saved)
        finish()
    }
}
