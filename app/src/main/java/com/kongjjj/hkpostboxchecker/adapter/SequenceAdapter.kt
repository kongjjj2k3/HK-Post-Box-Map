package com.kongjjj.hkpostboxchecker.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.kongjjj.hkpostboxchecker.databinding.ItemSequenceBoxBinding
import com.kongjjj.hkpostboxchecker.model.PostBox
import java.util.Collections
import java.util.Locale
import kotlin.math.abs

class SequenceAdapter(
    private var isTc: Boolean = true,
    private val onRemove: (PostBox) -> Unit,
) : RecyclerView.Adapter<SequenceAdapter.SequenceViewHolder>() {

    private val localItems = mutableListOf<PostBox>()

    fun submitList(list: List<PostBox>) {
        val oldSize = localItems.size
        localItems.clear()
        localItems.addAll(list)
        val newSize = localItems.size
        if (oldSize == 0 && newSize > 0) {
            notifyItemRangeInserted(0, newSize)
        } else if (oldSize > 0 && newSize == 0) {
            notifyItemRangeRemoved(0, oldSize)
        } else if (newSize > 0) {
            notifyItemRangeChanged(0, maxOf(oldSize, newSize))
        }
    }

    fun onItemMove(fromPosition: Int, toPosition: Int): Boolean {
        if ((fromPosition in localItems.indices) && (toPosition in localItems.indices)) {
            Collections.swap(localItems, fromPosition, toPosition)
            notifyItemMoved(fromPosition, toPosition)
            val start = minOf(fromPosition, toPosition)
            val count = abs(fromPosition - toPosition) + 1
            notifyItemRangeChanged(start, count)
            return true
        }
        return false
    }

    fun getItems(): List<PostBox> = localItems.toList()

    override fun getItemCount(): Int = localItems.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SequenceViewHolder {
        val binding = ItemSequenceBoxBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return SequenceViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SequenceViewHolder, position: Int) {
        if (position in localItems.indices) {
            holder.bind(localItems[position], position)
        }
    }

    inner class SequenceViewHolder(private val binding: ItemSequenceBoxBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(postBox: PostBox, position: Int) {
            binding.tvSequenceNum.text = String.format(Locale.US, "%d", position + 1)
            binding.tvSeqBoxName.text = postBox.getDisplayName(isTc)
            binding.tvSeqBoxAddress.text = postBox.getDisplayAddress(isTc)

            binding.btnRemoveSeq.setOnClickListener { onRemove(postBox) }
        }
    }
}
