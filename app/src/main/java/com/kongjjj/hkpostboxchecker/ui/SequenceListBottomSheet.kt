package com.kongjjj.hkpostboxchecker.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.kongjjj.hkpostboxchecker.adapter.SequenceAdapter
import com.kongjjj.hkpostboxchecker.databinding.BottomSheetSequenceListBinding
import com.kongjjj.hkpostboxchecker.viewmodel.MainViewModel
import kotlinx.coroutines.launch

class SequenceListBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetSequenceListBinding? = null
    private val binding get() = _binding!!

    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var sequenceAdapter: SequenceAdapter

    companion object {
        fun newInstance(): SequenceListBottomSheet {
            return SequenceListBottomSheet()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetSequenceListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val isTc = viewModel.uiState.value.isTraditionalChinese
        binding.tvSeqTitle.text = if (isTc) "郵箱預定順序列表" else "Planned Route Sequence"
        binding.tvDragHint.text = if (isTc) "提示：可手指長按項目拖曳 (Drag & Drop) 手動排序" else "Hint: Long-press and drag items to reorder sequence"
        binding.btnClearSeq.text = if (isTc) "清空" else "Clear"
        binding.tvEmptySeq.text = if (isTc) "尚未加入任何郵箱目標\n在地圖點擊郵箱即可加入預定順序" else "No post boxes added\nClick any post box on the map to add"

        setupRecyclerView()
        setupButtons(isTc)
        observeViewModel()
    }

    private fun setupRecyclerView() {
        sequenceAdapter = SequenceAdapter(
            isTc = viewModel.uiState.value.isTraditionalChinese,
            onRemove = { postBox -> viewModel.removePostBoxFromPlannedRoute(postBox) }
        )

        binding.recyclerSeq.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = sequenceAdapter
        }

        val itemTouchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                @Suppress("DEPRECATION")
                val fromPos = viewHolder.adapterPosition
                @Suppress("DEPRECATION")
                val toPos = target.adapterPosition
                if (fromPos != RecyclerView.NO_POSITION && toPos != RecyclerView.NO_POSITION) {
                    return sequenceAdapter.onItemMove(fromPos, toPos)
                }
                return false
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                viewModel.updateAllPlannedPostBoxes(sequenceAdapter.getItems())
            }
        })

        itemTouchHelper.attachToRecyclerView(binding.recyclerSeq)
    }

    private fun setupButtons(isTc: Boolean) {
        binding.btnClearSeq.setOnClickListener {
            if (viewModel.uiState.value.plannedPostBoxes.isEmpty()) return@setOnClickListener
            val title = if (isTc) "清空預定路徑" else "Clear Planned Route"
            val msg = if (isTc) "確定要清空所有預定郵箱目標嗎？" else "Are you sure to clear all planned post boxes?"
            val posBtn = if (isTc) "清空" else "Clear"
            val negBtn = if (isTc) "取消" else "Cancel"

            AlertDialog.Builder(requireContext())
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton(posBtn) { _, _ ->
                    viewModel.clearPlannedRoute()
                }
                .setNegativeButton(negBtn, null)
                .show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    val list = state.plannedPostBoxes
                    if (list.isEmpty()) {
                        binding.tvEmptySeq.visibility = View.VISIBLE
                        binding.recyclerSeq.visibility = View.GONE
                    } else {
                        binding.tvEmptySeq.visibility = View.GONE
                        binding.recyclerSeq.visibility = View.VISIBLE
                        sequenceAdapter.submitList(list)
                    }
                }
            }
        }
    }
}
