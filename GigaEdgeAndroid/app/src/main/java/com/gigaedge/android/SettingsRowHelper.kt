package com.gigaedge.android

import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Строка меню настроек: иконка + заголовок + краткое значение + шеврон. */
object SettingsRowHelper {
    fun addRow(
        container: LinearLayout,
        iconRes: Int,
        title: String,
        summary: String,
        onClick: () -> Unit,
    ) {
        val row = LayoutInflater.from(container.context).inflate(R.layout.item_settings_row, container, false)
        row.findViewById<ImageView>(R.id.rowIcon).setImageResource(iconRes)
        row.findViewById<TextView>(R.id.rowTitle).text = title
        val summaryView = row.findViewById<TextView>(R.id.rowSummary)
        if (summary.isBlank()) {
            summaryView.visibility = View.GONE
        } else {
            summaryView.visibility = View.VISIBLE
            summaryView.text = summary
        }
        row.contentDescription = if (summary.isBlank()) title else "$title, $summary"
        row.setOnClickListener { onClick() }
        container.addView(row)
    }
}
