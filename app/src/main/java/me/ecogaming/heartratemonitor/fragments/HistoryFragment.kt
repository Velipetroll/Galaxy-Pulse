package me.ecogaming.heartratemonitor.fragments

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import me.ecogaming.heartratemonitor.R
import me.ecogaming.heartratemonitor.database.HeartRateHistory
import me.ecogaming.heartratemonitor.database.HeartRateHistoryEntry
import me.ecogaming.heartratemonitor.databinding.FragmentHistoryBinding
import me.ecogaming.heartratemonitor.widget.PulseWidgetProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

class HistoryFragment : Fragment() {

    private var _binding: FragmentHistoryBinding? = null
    private val binding get() = _binding!!

    private lateinit var heartRateHistory: HeartRateHistory
    private val adapter = HistoryAdapter()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        heartRateHistory = HeartRateHistory(requireContext())
        _binding = FragmentHistoryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val menuHost: MenuHost = requireActivity()
        menuHost.addMenuProvider(
            object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    menuInflater.inflate(R.menu.menu_history, menu)
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                    return when (menuItem.itemId) {
                        R.id.action_export_history -> {
                            showExportDialog()
                            true
                        }
                        R.id.action_clear_history -> {
                            clearHistory()
                            true
                        }
                        else -> false
                    }
                }
            },
            viewLifecycleOwner, Lifecycle.State.RESUMED
        )

        binding.recyclerHistory.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerHistory.adapter = adapter
        attachSwipeToDelete()
        refreshHistory()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            refreshHistory()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun attachSwipeToDelete() {
        val deleteBg = ColorDrawable(Color.parseColor("#33F43F5E"))
        val deleteIcon = ContextCompat.getDrawable(requireContext(), R.drawable.ic_delete)?.mutate()
        deleteIcon?.setTint(ContextCompat.getColor(requireContext(), R.color.pulse_crimson))

        val callback = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val pos = viewHolder.adapterPosition
                val entry = adapter.getItem(pos) ?: return
                heartRateHistory.deleteEntry(entry.id)
                PulseWidgetProvider.updateAllWidgets(requireContext())
                refreshHistory()

                Snackbar.make(binding.root, R.string.history_entry_deleted, Snackbar.LENGTH_LONG)
                    .setAction(R.string.history_undo) {
                        heartRateHistory.pushValue(entry)
                        PulseWidgetProvider.updateAllWidgets(requireContext())
                        refreshHistory()
                    }
                    .setActionTextColor(ContextCompat.getColor(requireContext(), R.color.pulse_rose))
                    .show()
            }

            override fun onChildDraw(
                c: Canvas,
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {
                val itemView = viewHolder.itemView
                if (dX < 0) {
                    deleteBg.setBounds(
                        itemView.right + dX.toInt(),
                        itemView.top,
                        itemView.right,
                        itemView.bottom
                    )
                    deleteBg.draw(c)

                    deleteIcon?.let { icon ->
                        val margin = (itemView.height - icon.intrinsicHeight) / 2
                        val top = itemView.top + margin
                        val right = itemView.right - margin
                        val left = right - icon.intrinsicWidth
                        if (left > itemView.right + dX.toInt()) {
                            icon.setBounds(left, top, right, top + icon.intrinsicHeight)
                            icon.draw(c)
                        }
                    }
                }
                super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive)
            }
        }

        ItemTouchHelper(callback).attachToRecyclerView(binding.recyclerHistory)
    }

    private fun refreshHistory() {
        val entries = heartRateHistory.queryList()
        adapter.submitList(entries)

        binding.textHistoryCount.text = entries.size.toString()
        if (entries.isEmpty()) {
            binding.textHistoryAvg.text = "--"
            binding.textHistoryLast.text = "--"
            binding.chartCard.visibility = View.GONE
            binding.textSwipeHint.visibility = View.GONE
            binding.emptyStateContainer.visibility = View.VISIBLE
            binding.recyclerHistory.visibility = View.GONE
        } else {
            val values = entries.map { it.heartRateValue }
            val avg = values.average().toInt()
            binding.textHistoryAvg.text = avg.toString()
            binding.textHistoryLast.text = values.first().toString()
            binding.historyTrendChart.setValuesNewestFirst(values)
            binding.chartCard.visibility = View.VISIBLE
            binding.textSwipeHint.visibility = View.VISIBLE
            binding.emptyStateContainer.visibility = View.GONE
            binding.recyclerHistory.visibility = View.VISIBLE
        }
    }

    private fun showExportDialog() {
        val entries = heartRateHistory.queryList()
        if (entries.isEmpty()) {
            Toast.makeText(requireContext(), R.string.history_no_entries, Toast.LENGTH_SHORT).show()
            return
        }

        val options = arrayOf(
            getString(R.string.export_option_csv),
            getString(R.string.export_option_summary)
        )

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.export_dialog_title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> exportCsv(entries)
                    1 -> shareTextSummary(entries)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun exportCsv(entries: List<HeartRateHistoryEntry>) {
        val ctx = requireContext()
        val exportDir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val csvFile = File(exportDir, "pulse_heart_rate_history.csv")

        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

        val sb = StringBuilder()
        sb.appendLine("Date,Time,BPM,Zone")
        for (entry in entries) {
            val bpm = entry.heartRateValue
            val zone = getString(zoneResForBpm(bpm))
            sb.appendLine("${dateFmt.format(entry.dateTime)},${timeFmt.format(entry.dateTime)},$bpm,$zone")
        }
        csvFile.writeText(sb.toString(), Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", csvFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.export_share_subject))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.export_history)))
    }

    private fun shareTextSummary(entries: List<HeartRateHistoryEntry>) {
        val values = entries.map { it.heartRateValue }
        val avg = values.average().toInt()
        val min = values.min()
        val max = values.max()
        val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

        val sb = StringBuilder()
        sb.appendLine(getString(R.string.export_summary_header))
        sb.appendLine(getString(R.string.export_summary_stats, entries.size, avg, min, max))
        sb.appendLine()
        entries.take(15).forEach { entry ->
            val zone = getString(zoneResForBpm(entry.heartRateValue))
            sb.appendLine("• ${fmt.format(entry.dateTime)} — ${entry.heartRateValue} bpm ($zone)")
        }

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.export_share_subject))
            putExtra(Intent.EXTRA_TEXT, sb.toString())
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.export_history)))
    }

    private fun zoneResForBpm(bpm: Int): Int = when {
        bpm < 75 -> R.string.zone_resting
        bpm < 100 -> R.string.zone_normal
        bpm < 130 -> R.string.zone_elevated
        else -> R.string.zone_intense
    }

    private fun clearHistory() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.clear_history)
            .setMessage(R.string.clear_history_dialog_message)
            .setPositiveButton(R.string.clear_history) { _, _ ->
                heartRateHistory.clearList()
                PulseWidgetProvider.updateAllWidgets(requireContext())
                refreshHistory()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private class HistoryAdapter : RecyclerView.Adapter<HistoryAdapter.EntryViewHolder>() {

        private val items = mutableListOf<HeartRateHistoryEntry>()
        private val dateFormat = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.getDefault())

        fun submitList(newItems: List<HeartRateHistoryEntry>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        fun getItem(position: Int): HeartRateHistoryEntry? = items.getOrNull(position)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EntryViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_history_entry, parent, false)
            return EntryViewHolder(view)
        }

        override fun onBindViewHolder(holder: EntryViewHolder, position: Int) {
            holder.bind(items[position], dateFormat)
        }

        override fun getItemCount(): Int = items.size

        class EntryViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val bpmText: TextView = itemView.findViewById(R.id.item_bpm_value)
            private val dateText: TextView = itemView.findViewById(R.id.item_date_time)
            private val zoneBadge: TextView = itemView.findViewById(R.id.item_zone_badge)

            fun bind(entry: HeartRateHistoryEntry, dateFormat: SimpleDateFormat) {
                val ctx = itemView.context
                val bpm = entry.heartRateValue
                bpmText.text = bpm.toString()
                dateText.text = dateFormat.format(entry.dateTime)

                val (zoneRes, colorRes) = when {
                    bpm < 75 -> R.string.zone_resting to R.color.zone_green
                    bpm < 100 -> R.string.zone_normal to R.color.zone_green
                    bpm < 130 -> R.string.zone_elevated to R.color.zone_amber
                    else -> R.string.zone_intense to R.color.pulse_crimson
                }
                zoneBadge.text = ctx.getString(zoneRes)
                zoneBadge.setTextColor(ContextCompat.getColor(ctx, colorRes))
            }
        }
    }
}
