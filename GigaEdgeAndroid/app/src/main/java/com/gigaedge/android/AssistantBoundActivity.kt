package com.gigaedge.android

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log

/**
 * Базовый экран настроек, которому нужен живой AssistantService (статус, live-применение,
 * integrationInfo, диагностика Wake Word). Привязка строго в onStart/onStop.
 */
abstract class AssistantBoundActivity : Activity() {
    protected var assistantService: AssistantService? = null
        private set
    private var serviceBound = false

    private val listener = AssistantService.UiListener { snapshot -> onAssistantSnapshot(snapshot) }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? AssistantService.LocalBinder ?: return
            val assistant = binder.getService()
            assistantService = assistant
            serviceBound = true
            assistant.addListener(listener)
            onAssistantConnected(assistant)
            onAssistantSnapshot(assistant.currentSnapshot())
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            assistantService?.removeListener(listener)
            assistantService = null
            serviceBound = false
            onAssistantDisconnected()
        }
    }

    override fun onStart() {
        super.onStart()
        if (!serviceBound) {
            try {
                serviceBound = bindService(
                    Intent(this, AssistantService::class.java),
                    connection,
                    Context.BIND_AUTO_CREATE
                )
            } catch (error: Exception) {
                serviceBound = false
                Log.w(TAG, "bindService failed: ${error.javaClass.simpleName}")
            }
        }
    }

    override fun onStop() {
        if (serviceBound) {
            assistantService?.removeListener(listener)
            try {
                unbindService(connection)
            } catch (_: IllegalArgumentException) {
            }
            serviceBound = false
            assistantService = null
        }
        super.onStop()
    }

    protected open fun onAssistantConnected(service: AssistantService) = Unit

    protected open fun onAssistantDisconnected() = Unit

    protected open fun onAssistantSnapshot(snapshot: AssistantService.Snapshot) = Unit

    protected val isAssistantActive: Boolean
        get() {
            val phase = assistantService?.currentSnapshot()?.phase ?: return false
            return phase == AssistantService.Phase.LOADING ||
                phase == AssistantService.Phase.RUNNING ||
                phase == AssistantService.Phase.PAUSED
        }

    companion object {
        private const val TAG = "GigaEdgeSettings"
    }
}
