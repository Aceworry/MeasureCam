package com.measurecam.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.measurecam.R
import com.measurecam.data.CaptureRecord
import com.measurecam.databinding.ItemRecordBinding
import com.measurecam.render.WatermarkRenderer
import com.measurecam.storage.CsvExporter
import java.util.Locale

data class RecordRow(val record: CaptureRecord, val editable: Boolean)

class RecordListAdapter(
    private val isBusy: () -> Boolean,
    private val onClick: (RecordRow) -> Unit,
    private val onActions: (CaptureRecord) -> Unit
) : ListAdapter<RecordRow, RecordListAdapter.VH>(DIFF_CALLBACK) {

    class VH(val binding: ItemRecordBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemRecordBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = getItem(position)
        val record = row.record
        val ctx = holder.binding.root.context

        holder.binding.tvTime.text = WatermarkRenderer.formatTime(record.timeMillis)
        holder.binding.tvCategory.text = record.categoryName.ifBlank { "-" }
        holder.binding.tvChainage.text =
            record.chainage.ifBlank { ctx.getString(R.string.record_no_chainage) }

        val values = CsvExporter.summaryLine(record)
        holder.binding.tvValues.text =
            values.ifBlank { ctx.getString(R.string.record_fill_values) }

        val metaParts = ArrayList<String>()
        if (record.imported()) metaParts.add(ctx.getString(R.string.import_tag))
        record.photoFolder?.takeIf { it.isNotBlank() }?.let { folder ->
            metaParts.add(ctx.getString(R.string.record_folder_fmt, folder))
        }
        record.stickyList().forEach { field ->
            val first = field.valueList().firstOrNull().orEmpty()
            if (first.isNotBlank()) metaParts.add(first)
        }
        record.moveMeters?.let { move ->
            metaParts.add(ctx.getString(R.string.record_move_fmt, move))
        }
        if (!row.editable) metaParts.add(ctx.getString(R.string.record_no_original))

        holder.binding.tvMeta.text = metaParts.joinToString(" · ")
        holder.binding.tvMeta.visibility = if (metaParts.isEmpty()) View.GONE else View.VISIBLE

        holder.binding.btnMore.setOnClickListener {
            if (!isBusy()) onActions(record)
        }
        holder.binding.root.setOnClickListener {
            if (!isBusy()) onClick(row)
        }
        holder.binding.root.setOnLongClickListener {
            if (!isBusy()) onActions(record)
            true
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<RecordRow>() {
            override fun areItemsTheSame(oldItem: RecordRow, newItem: RecordRow): Boolean =
                oldItem.record.id == newItem.record.id

            override fun areContentsTheSame(oldItem: RecordRow, newItem: RecordRow): Boolean =
                oldItem == newItem
        }
    }
}
