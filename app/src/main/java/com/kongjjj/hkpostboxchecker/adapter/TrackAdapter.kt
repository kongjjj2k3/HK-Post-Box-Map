package com.kongjjj.hkpostboxchecker.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.kongjjj.hkpostboxchecker.R
import com.kongjjj.hkpostboxchecker.databinding.ItemTrackRecordBinding
import com.kongjjj.hkpostboxchecker.model.TrackRecord

class TrackAdapter(
    private val isTc: Boolean = true,
    private val onShowOnMap: (TrackRecord) -> Unit,
    private val onExportGpx: (TrackRecord) -> Unit,
    private val onDelete: (TrackRecord) -> Unit,
) : ListAdapter<TrackRecord, TrackAdapter.TrackViewHolder>(TrackDiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TrackViewHolder {
        val binding = ItemTrackRecordBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return TrackViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TrackViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class TrackViewHolder(private val binding: ItemTrackRecordBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(track: TrackRecord) {
            val context = binding.root.context
            binding.tvTrackTitle.text = track.title

            val startRes = if (isTc) R.string.track_start_time_format_tc else R.string.track_start_time_format_en
            val distRes = if (isTc) R.string.track_distance_format_tc else R.string.track_distance_format_en
            val timeRes = if (isTc) R.string.track_duration_format_tc else R.string.track_duration_format_en

            binding.tvTrackDate.text = context.getString(startRes, track.getFormattedDate())
            binding.tvTrackDistance.text = context.getString(distRes, track.getFormattedDistance())
            binding.tvTrackDuration.text = context.getString(timeRes, track.getFormattedDuration())

            binding.btnShowOnMap.text = if (isTc) "在地圖上顯示軌跡" else "Show Track on Map"
            binding.btnShowOnMap.setOnClickListener {
                onShowOnMap(track)
            }

            binding.btnExportGpx.text = if (isTc) "另存為 .gpx 檔案" else "Export as .gpx File"
            binding.btnExportGpx.setOnClickListener {
                onExportGpx(track)
            }

            binding.btnDeleteTrack.setOnClickListener {
                onDelete(track)
            }
        }
    }

    private class TrackDiffCallback : DiffUtil.ItemCallback<TrackRecord>() {
        override fun areItemsTheSame(oldItem: TrackRecord, newItem: TrackRecord): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: TrackRecord, newItem: TrackRecord): Boolean {
            return oldItem == newItem
        }
    }
}
