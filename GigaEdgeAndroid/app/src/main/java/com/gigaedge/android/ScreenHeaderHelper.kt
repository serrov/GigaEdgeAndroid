package com.gigaedge.android

import android.app.Activity
import android.widget.TextView

/** Общий заголовок подэкрана: стрелка «Назад» + заголовок. */
object ScreenHeaderHelper {
    fun bind(activity: Activity, titleRes: Int) {
        val back = activity.findViewById<android.view.View>(R.id.screenBackButton)
        back?.setOnClickListener { activity.finish() }
        val title = activity.findViewById<TextView>(R.id.screenTitleText)
        title?.setText(titleRes)
    }
}
