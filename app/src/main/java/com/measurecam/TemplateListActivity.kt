package com.measurecam

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.FieldDef
import com.measurecam.data.FieldType
import com.measurecam.data.MeasureCategory
import com.measurecam.data.StickyField
import com.measurecam.data.TemplateRepository
import com.measurecam.databinding.ActivityTemplateListBinding
import com.measurecam.ui.TemplateListAdapter
import com.measurecam.ui.TemplateRow
import com.measurecam.ui.showToast

class TemplateListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTemplateListBinding
    private val adapter = TemplateListAdapter(
        onEdit = { openEditor(it.id) },
        onMenu = { anchor, template -> showItemMenu(anchor, template) },
        onDelete = { confirmDelete(it) }
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTemplateListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter
        binding.fabAdd.setOnClickListener { createTemplate() }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun reload() {
        val list = TemplateRepository.load(this)
        val selectedId = TemplateRepository.selectedTemplate(this).id
        val rows = list.map { t ->
            TemplateRow(
                template = t,
                selected = t.id == selectedId,
                stickyCount = t.activeSticky().size,
                categoryCount = t.activeCategories().size,
                fieldCount = t.totalFieldCount()
            )
        }
        binding.tvCount.text = getString(R.string.template_count, rows.size)
        binding.tvEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        adapter.submitList(rows)
    }

    private fun showItemMenu(anchor: View, template: CaptureTemplate) {
        PopupMenu(this, anchor).apply {
            menu.add(R.string.template_action_edit).setOnMenuItemClickListener {
                openEditor(template.id)
                true
            }
            menu.add(R.string.template_action_delete).setOnMenuItemClickListener {
                confirmDelete(template)
                true
            }
        }.show()
    }

    private fun createTemplate() {
        val list = TemplateRepository.load(this)
        val template = CaptureTemplate(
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
            )
        )
        if (!TemplateRepository.save(this, (list + template).toMutableList())) {
            showToast(R.string.record_write_failed)
            return
        }
        openEditor(template.id)
    }

    private fun openEditor(templateId: String) {
        startActivity(
            Intent(this, TemplateEditActivity::class.java)
                .putExtra(TemplateEditActivity.EXTRA_ID, templateId)
        )
    }

    private fun confirmDelete(target: CaptureTemplate) {
        val list = TemplateRepository.load(this)
        if (list.size <= 1) {
            showToast(R.string.keep_one_template)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.confirm_delete_title)
            .setMessage(getString(R.string.confirm_delete_msg, target.name))
            .setPositiveButton(R.string.action_delete) { _, _ ->
                val wasSelected = TemplateRepository.selectedTemplate(this).id == target.id
                val updated = list.filter { it.id != target.id }.toMutableList()
                if (!TemplateRepository.save(this, updated)) {
                    showToast(R.string.record_write_failed)
                    return@setPositiveButton
                }
                if (wasSelected) {
                    updated.firstOrNull()?.let { TemplateRepository.select(this, it.id) }
                }
                reload()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
