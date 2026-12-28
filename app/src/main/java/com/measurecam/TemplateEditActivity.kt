package com.measurecam

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.Gson
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.FieldDef
import com.measurecam.data.FieldType
import com.measurecam.data.MeasureCategory
import com.measurecam.data.PhotoNamingMode
import com.measurecam.data.PhotoNamingRule
import com.measurecam.data.StickyField
import com.measurecam.data.TemplateRepository
import com.measurecam.databinding.ActivityTemplateEditBinding
import com.measurecam.storage.PhotoSaver
import com.measurecam.ui.TemplateFormBinder
import com.measurecam.ui.showToast
import com.measurecam.widget.StyleDialogs

class TemplateEditActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ID = "template_id"
        const val EXTRA_IS_NEW = "is_new"
    }

    private lateinit var binding: ActivityTemplateEditBinding
    private lateinit var formBinder: TemplateFormBinder
    private var template: CaptureTemplate? = null
    private var isNewTemplate = false
    private var initialSnapshotJson: String = ""
    private val gson = Gson()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTemplateEditBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val list = TemplateRepository.load(this)
        isNewTemplate = intent.getBooleanExtra(EXTRA_IS_NEW, false)
        val draft = if (isNewTemplate) {
            supportActionBar?.title = getString(R.string.title_template_new)
            CaptureTemplate(
                name = getString(R.string.template_default_name, list.size + 1),
                sticky = mutableListOf(StickyField(label = getString(R.string.template_default_sticky))),
                categories = mutableListOf(
                    MeasureCategory(
                        name = getString(R.string.template_default_category),
                        fields = mutableListOf(
                            FieldDef(
                                label = getString(R.string.template_default_field),
                                unit = "",
                                type = FieldType.DECIMAL
                            )
                        )
                    )
                ),
                useTemplateFolder = true,
                photoFolder = null,
                photoNaming = PhotoNamingRule(mode = PhotoNamingMode.DEFAULT)
            )
        } else {
            val id = intent.getStringExtra(EXTRA_ID)
            val found = list.firstOrNull { it.id == id }
            if (found == null) {
                finish()
                return
            }
            gson.fromJson(gson.toJson(found), CaptureTemplate::class.java)
        }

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
        val updated = list.toMutableList().apply {
            if (index >= 0) set(index, collected) else add(collected)
        }
        if (!TemplateRepository.save(this, updated)) {
            showToast(R.string.record_write_failed, Toast.LENGTH_LONG)
            return
        }

        val folder = PhotoSaver.sanitizeFolder(collected.effectivePhotoFolder()).ifEmpty { null }
        if (folder != null) {
            val appContext = applicationContext
            Thread {
                val created = PhotoSaver.ensureFolder(appContext, folder)
                Handler(Looper.getMainLooper()).post {
                    val msg = if (created) {
                        appContext.getString(R.string.template_saved_with_folder, folder)
                    } else {
                        appContext.getString(R.string.template_saved_folder_failed, folder)
                    }
                    Toast.makeText(appContext, msg, Toast.LENGTH_LONG).show()
                }
            }.start()
        } else {
            showToast(R.string.template_saved)
        }
        finish()
    }
}
