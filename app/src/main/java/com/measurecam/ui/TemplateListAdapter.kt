package com.measurecam.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.measurecam.R
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.PhotoNamingMode
import com.measurecam.databinding.ItemTemplateBinding
import com.measurecam.storage.PhotoSaver

data class TemplateRow(
    val template: CaptureTemplate,
    val selected: Boolean,
    val stickyCount: Int,
    val categoryCount: Int,
    val fieldCount: Int
)

class TemplateListAdapter(
    private val onEdit: (CaptureTemplate) -> Unit,
    private val onMenu: (View, CaptureTemplate) -> Unit,
    private val onDelete: (CaptureTemplate) -> Unit
) : ListAdapter<TemplateRow, TemplateListAdapter.VH>(DIFF_CALLBACK) {

    class VH(val binding: ItemTemplateBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemTemplateBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = getItem(position)
        val template = row.template
        val ctx = holder.binding.root.context

        holder.binding.tvCurrent.visibility = if (row.selected) View.VISIBLE else View.INVISIBLE
        holder.binding.root.strokeWidth = ctx.dp(if (row.selected) 2 else 1)
        holder.binding.root.strokeColor = ContextCompat.getColor(
            ctx,
            if (row.selected) R.color.brand else R.color.divider
        )
        holder.binding.tvName.text = template.name
        val parts = mutableListOf(
            ctx.getString(
                R.string.summary_fmt,
                row.stickyCount,
                row.categoryCount,
                row.fieldCount
            )
        )
        val folder = PhotoSaver.sanitizeFolder(template.effectivePhotoFolder())
        if (folder.isNotEmpty()) {
            parts.add(ctx.getString(R.string.summary_folder_fmt, folder))
        }
        when (template.namingRule().resolvedMode()) {
            PhotoNamingMode.FIELDS -> parts.add(ctx.getString(R.string.summary_naming_fields))
            PhotoNamingMode.CUSTOM -> parts.add(ctx.getString(R.string.summary_naming_custom))
            PhotoNamingMode.DEFAULT -> Unit
        }
        holder.binding.tvSummary.text = parts.joinToString(" · ")

        holder.binding.root.setOnClickListener { onEdit(template) }
        holder.binding.btnMore.setOnClickListener { view -> onMenu(view, template) }
        holder.binding.root.setOnLongClickListener {
            onDelete(template)
            true
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<TemplateRow>() {
            override fun areItemsTheSame(oldItem: TemplateRow, newItem: TemplateRow): Boolean =
                oldItem.template.id == newItem.template.id

            override fun areContentsTheSame(oldItem: TemplateRow, newItem: TemplateRow): Boolean =
                oldItem == newItem
        }
    }
}
