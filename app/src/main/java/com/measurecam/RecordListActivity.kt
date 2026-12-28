package com.measurecam

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.measurecam.data.AppPreferences
import com.measurecam.data.CaptureRecord
import com.measurecam.data.RecordFilter
import com.measurecam.data.RecordRepository
import com.measurecam.data.TemplateRepository
import com.measurecam.databinding.ActivityRecordListBinding
import com.measurecam.render.WatermarkRenderer
import com.measurecam.storage.CsvExporter
import com.measurecam.storage.GalleryNavigation
import com.measurecam.storage.OriginalStore
import com.measurecam.storage.PhotoImporter
import com.measurecam.storage.PhotoSaver
import com.measurecam.ui.RecordListAdapter
import com.measurecam.ui.RecordRow
import com.measurecam.ui.showToast
import java.util.concurrent.Executors

/**
 * 记录页：筛选、搜索、查看、导入照片、批量删除与 CSV/ZIP 导出。
 */
class RecordListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRecordListBinding
    private val items = mutableListOf<CaptureRecord>()
    private var allRecords = emptyList<CaptureRecord>()
    private var editableIds = emptySet<String>()
    private var filter = RecordFilter()
    private var working = false
    private var loadFailed = false

    private val io = Executors.newSingleThreadExecutor()
    private val adapter = RecordListAdapter(
        isBusy = { working },
        onClick = { row ->
            if (row.editable) openEditor(row.record) else openPhoto(row.record)
        },
        onActions = { record -> showActions(record) }
    )

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMPORT)
    ) { uris ->
        if (!uris.isNullOrEmpty()) startImport(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRecordListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        filter = RecordFilter(
            category = savedInstanceState?.getString(STATE_CATEGORY),
            days = savedInstanceState?.getInt(STATE_DAYS) ?: 0
        )

        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter
        binding.btnExport.setOnClickListener { exportCsv() }
        binding.btnClear.setOnClickListener { confirmClearAll() }
        binding.btnImport.setOnClickListener { pickImages() }
        binding.searchInput.doAfterTextChanged { applyFilters() }

        binding.btnCategory.setOnClickListener { showCategoryPicker() }
        binding.btnPeriod.setOnClickListener { showPeriodPicker() }
        binding.btnReset.setOnClickListener { resetFilters() }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_CATEGORY, filter.category)
        outState.putInt(STATE_DAYS, filter.days)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }

    private fun showCategoryPicker() {
        val categories = allRecords.map { it.categoryName }.distinct().sorted()
        val labels = arrayOf(getString(R.string.filter_all_categories)) + categories.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.filter_category)
            .setSingleChoiceItems(labels, categories.indexOf(filter.category) + 1) { dialog, which ->
                filter = filter.copy(category = categories.getOrNull(which - 1))
                dialog.dismiss()
                applyFilters()
            }
            .show()
    }

    private fun showPeriodPicker() {
        val days = PERIOD_DAYS
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.filter_period)
            .setSingleChoiceItems(R.array.record_periods, days.indexOf(filter.days).coerceAtLeast(0)) { dialog, which ->
                filter = filter.copy(days = days[which])
                dialog.dismiss()
                applyFilters()
            }
            .show()
    }

    private fun resetFilters() {
        filter = RecordFilter()
        binding.searchInput.text?.clear()
        applyFilters()
    }

    private fun reload() {
        if (isFinishing || isDestroyed) return
        binding.loading.visibility = View.VISIBLE
        io.execute {
            val result = runCatching { RecordRepository.load(this) }
            val loaded = result.getOrDefault(emptyList())
            val editable = loaded
                .filter { OriginalStore.exists(this, it.originalName) }
                .map { it.id }
                .toSet()

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.loading.visibility = View.GONE
                if (result.isFailure) {
                    loadFailed = true
                    showToast(R.string.record_load_failed)
                    updateEmptyState()
                    return@runOnUiThread
                }
                loadFailed = false
                allRecords = loaded.reversed()
                editableIds = editable
                applyFilters()
            }
        }
    }

    private fun applyFilters() {
        filter = filter.copy(query = binding.searchInput.text?.toString().orEmpty())
        items.clear()
        items.addAll(filter.apply(allRecords))
        adapter.submitList(items.map { RecordRow(it, it.id in editableIds) })

        binding.tvCount.text = getString(R.string.record_filtered_count, items.size, allRecords.size)
        val isFiltered = filter != RecordFilter()
        binding.btnCategory.text = filter.category ?: getString(R.string.filter_all_categories)
        val periodLabels = resources.getStringArray(R.array.record_periods)
        binding.btnPeriod.text = periodLabels[PERIOD_DAYS.indexOf(filter.days).coerceAtLeast(0)]
        binding.btnReset.visibility = if (isFiltered) View.VISIBLE else View.GONE
        binding.btnExport.text = getString(
            if (isFiltered) R.string.record_export_filtered else R.string.record_export
        )
        val hasItems = items.isNotEmpty()
        binding.btnExport.isEnabled = !working && hasItems
        binding.btnClear.isEnabled = !working && hasItems
        binding.btnClear.alpha = if (!working && hasItems) 1f else 0.4f

        updateEmptyState()
    }

    private fun updateEmptyState() {
        val showError = loadFailed && allRecords.isEmpty()
        val showEmpty = !showError && items.isEmpty()
        when {
            showError -> {
                binding.tvEmpty.setText(R.string.record_load_failed)
                binding.tvEmpty.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    0, R.drawable.ic_error_circle, 0, 0
                )
                binding.tvEmpty.visibility = View.VISIBLE
                binding.btnEmptyAction.setText(R.string.reload)
                binding.btnEmptyAction.setOnClickListener { reload() }
                binding.btnEmptyAction.visibility = View.VISIBLE
            }
            showEmpty && allRecords.isEmpty() -> {
                binding.tvEmpty.setText(R.string.record_empty)
                binding.tvEmpty.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    0, R.drawable.ic_empty_records, 0, 0
                )
                binding.tvEmpty.visibility = View.VISIBLE
                binding.btnEmptyAction.setText(R.string.record_empty_import_action)
                binding.btnEmptyAction.setOnClickListener { pickImages() }
                binding.btnEmptyAction.visibility = View.VISIBLE
            }
            showEmpty -> {
                binding.tvEmpty.setText(R.string.record_no_match)
                binding.tvEmpty.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    0, R.drawable.ic_empty_search, 0, 0
                )
                binding.tvEmpty.visibility = View.VISIBLE
                binding.btnEmptyAction.setText(R.string.filter_reset_action)
                binding.btnEmptyAction.setOnClickListener { resetFilters() }
                binding.btnEmptyAction.visibility = View.VISIBLE
            }
            else -> {
                binding.tvEmpty.visibility = View.GONE
                binding.btnEmptyAction.visibility = View.GONE
            }
        }
    }

    private fun setWorking(value: Boolean) {
        working = value
        binding.btnImport.isEnabled = !value
        binding.loading.visibility = if (value) View.VISIBLE else View.GONE
        applyFilters()
    }

    // ---------------- 图片导入 ----------------

    private fun pickImages() {
        runCatching {
            importLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }.onFailure { showToast(R.string.import_all_failed) }
    }

    private fun startImport(uris: List<Uri>) {
        if (working) return
        val template = TemplateRepository.selectedTemplate(this)
        val category = template.category(TemplateRepository.selectedCategory(this, template.id))
            ?: template.activeCategories().firstOrNull()
        if (category == null) {
            showToast(R.string.import_no_template)
            return
        }

        val stickyValues = AppPreferences.stickyValuesFor(this, template)
        val selected = uris.take(MAX_IMPORT)
        setWorking(true)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.import_progress_title)
            .setMessage(getString(R.string.import_progress, 0, selected.size))
            .setCancelable(false)
            .create()
        dialog.show()

        io.execute {
            val result = PhotoImporter(this)
                .import(selected, template, category, stickyValues) { done, all ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            dialog.setMessage(getString(R.string.import_progress, done, all))
                        }
                    }
                }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                dialog.dismiss()
                setWorking(false)
                when {
                    result.imported == 0 -> showToast(R.string.import_all_failed)
                    result.failed > 0 -> showToast(
                        getString(R.string.import_done_partial, result.imported, result.failed)
                    )
                    else -> showToast(getString(R.string.import_done, result.imported))
                }
                reload()
                if (result.imported == 1 && result.failed == 0) {
                    openEditor(result.records.first())
                }
            }
        }
    }

    // ---------------- 删除 ----------------

    private fun showActions(record: CaptureRecord) {
        val actions = mutableListOf<String>()
        if (record.id in editableIds) actions.add(getString(R.string.action_edit))
        actions.add(getString(R.string.action_view_photo))
        actions.add(getString(R.string.action_delete))

        val title = record.chainage.ifBlank { WatermarkRenderer.formatTime(record.timeMillis) }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setItems(actions.toTypedArray()) { _, which ->
                when (actions[which]) {
                    getString(R.string.action_edit) -> openEditor(record)
                    getString(R.string.action_view_photo) -> openPhoto(record)
                    else -> confirmDelete(record)
                }
            }
            .show()
    }

    private fun confirmDelete(record: CaptureRecord) {
        val options = arrayOf(
            getString(R.string.delete_record_only),
            getString(R.string.delete_with_photo)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_record_title)
            .setItems(options) { _, which -> performDelete(listOf(record), which == 1) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmClearAll() {
        if (items.isEmpty()) return
        val options = arrayOf(
            getString(R.string.clear_keep_photo),
            getString(R.string.clear_with_photo)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.delete_filtered_title, items.size))
            .setItems(options) { _, which ->
                performDelete(ArrayList(items), withPhoto = which == 1)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun performDelete(targets: List<CaptureRecord>, withPhoto: Boolean) {
        if (targets.isEmpty() || working) return
        setWorking(true)
        val ids = targets.map { it.id }
        io.execute {
            val removed = runCatching { RecordRepository.deleteAll(this, ids) }.getOrDefault(0)
            var photoFailures = 0
            if (removed > 0) {
                targets.forEach { r ->
                    if (withPhoto && !PhotoSaver.deleteByName(this, r.photoName, r.photoFolder)) photoFailures++
                    OriginalStore.delete(this, r.originalName)
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                setWorking(false)
                when {
                    removed == 0 -> showToast(R.string.record_write_failed)
                    photoFailures > 0 -> showToast(
                        getString(R.string.delete_partial, removed, photoFailures)
                    )
                    else -> showToast(getString(R.string.deleted_count, removed))
                }
                reload()
            }
        }
    }

    // ---------------- 跳转与导出 ----------------

    private fun openEditor(record: CaptureRecord) {
        startActivity(
            Intent(this, RecordEditActivity::class.java)
                .putExtra(RecordEditActivity.EXTRA_RECORD_ID, record.id)
        )
    }

    private fun openPhoto(record: CaptureRecord) {
        val uri = PhotoSaver.findUri(this, record.photoName, record.photoFolder)
        if (uri == null) {
            showToast(R.string.photo_missing)
            return
        }
        GalleryNavigation.viewRecordPhoto(this, uri)
    }

    private fun exportCsv() {
        if (working) return
        if (items.isEmpty()) {
            showToast(R.string.record_no_data)
            return
        }
        val toExport = items.reversed()
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.record_export_title, toExport.size))
            .setItems(
                arrayOf(
                    getString(R.string.record_export_zip),
                    getString(R.string.record_export_csv)
                )
            ) { _, index -> exportRecords(toExport, index == 0) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun exportRecords(records: List<CaptureRecord>, withPhotos: Boolean) {
        setWorking(true)
        io.execute {
            val result = runCatching { CsvExporter.export(this, records, withPhotos) }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                setWorking(false)
                if (result == null || !result.ok) {
                    showToast(R.string.export_fail)
                    return@runOnUiThread
                }
                val where = result.publicPath ?: result.fileName
                val detail = buildString {
                    append(getString(R.string.export_ok, result.count, where))
                    if (withPhotos) append(getString(R.string.record_export_photo_count, result.photoCount))
                    if (result.missing > 0) append(getString(R.string.record_export_missing, result.missing))
                }
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.record_export)
                    .setMessage(detail)
                    .setPositiveButton(R.string.export_share) { _, _ -> share(result) }
                    .setNegativeButton(R.string.ok, null)
                    .show()
            }
        }
    }

    private fun share(result: CsvExporter.Result) {
        val uri: Uri = result.shareUri ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = result.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, result.fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivity(Intent.createChooser(intent, getString(R.string.export_chooser)))
        }.onFailure { showToast(R.string.export_fail) }
    }

    companion object {
        private const val MAX_IMPORT = 20
        private const val STATE_CATEGORY = "category"
        private const val STATE_DAYS = "days"
        private val PERIOD_DAYS = listOf(0, 1, 7, 30)
    }
}
