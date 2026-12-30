package com.gigaedge.android

import android.app.Activity
import android.content.Intent
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.gigaedge.android.diagnostics.DiagnosticsActivity
import com.gigaedge.android.settings.SettingsActivity

/** Лёгкая нижняя навигация на стандартных View (без AndroidX/Material). */
object BottomNavHelper {
    enum class Tab { ASSISTANT, DIAGNOSTICS, SETTINGS }

    fun bind(activity: Activity, active: Tab) {
        val items = listOf(
            Triple(Tab.ASSISTANT, R.id.navAssistant, R.id.navAssistantIcon to R.id.navAssistantLabel),
            Triple(Tab.DIAGNOSTICS, R.id.navDiagnostics, R.id.navDiagnosticsIcon to R.id.navDiagnosticsLabel),
            Triple(Tab.SETTINGS, R.id.navSettings, R.id.navSettingsIcon to R.id.navSettingsLabel),
        )
        for ((tab, containerId, iconLabel) in items) {
            val container = activity.findViewById<View>(containerId) ?: continue
            val icon = activity.findViewById<ImageView>(iconLabel.first)
            val label = activity.findViewById<TextView>(iconLabel.second)
            val selected = tab == active
            container.isSelected = selected
            val color = activity.getColor(if (selected) R.color.accent else R.color.on_surface_secondary)
            icon?.setColorFilter(color)
            label?.setTextColor(color)
            container.setOnClickListener {
                if (!selected) openTab(activity, tab)
            }
        }
    }

    private fun openTab(activity: Activity, tab: Tab) {
        val target = when (tab) {
            Tab.ASSISTANT -> MainActivity::class.java
            Tab.DIAGNOSTICS -> DiagnosticsActivity::class.java
            Tab.SETTINGS -> SettingsActivity::class.java
        }
        val intent = Intent(activity, target).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
        activity.startActivity(intent)
        // Top-level tabs не накапливаем в back stack.
        if (activity.javaClass == MainActivity::class.java ||
            activity.javaClass == DiagnosticsActivity::class.java ||
            activity.javaClass == SettingsActivity::class.java
        ) {
            activity.finish()
        }
    }
}
