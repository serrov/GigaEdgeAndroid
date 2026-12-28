package com.gigaedge.android

import android.app.Activity
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView

/**
 * Минимальный Android-shell этапа 4.
 *
 * Start/Stop управляют только локальным состоянием экрана: микрофон, аудио,
 * JNI, сеть, Home Assistant и MCP здесь намеренно отсутствуют.
 */
class MainActivity : Activity() {

    private enum class ShellState {
        IDLE,
        RUNNING,
        ERROR;

        companion object {
            fun fromStored(value: String?): ShellState =
                entries.firstOrNull { it.name == value } ?: ERROR
        }
    }

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var errorText: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button

    private var state: ShellState = ShellState.IDLE
    private var errorMessage: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusDot = findViewById(R.id.statusDot)
        statusText = findViewById(R.id.statusText)
        errorText = findViewById(R.id.errorText)
        startButton = findViewById(R.id.startButton)
        stopButton = findViewById(R.id.stopButton)

        if (savedInstanceState != null) {
            state = ShellState.fromStored(savedInstanceState.getString(STATE_KEY))
            errorMessage = savedInstanceState.getString(ERROR_KEY)
        }

        startButton.setOnClickListener { transitionTo(ShellState.RUNNING) }
        stopButton.setOnClickListener { transitionTo(ShellState.IDLE) }

        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_KEY, state.name)
        outState.putString(ERROR_KEY, errorMessage)
        super.onSaveInstanceState(outState)
    }

    private fun transitionTo(target: ShellState) {
        try {
            state = target
            errorMessage = null
            render()
        } catch (error: RuntimeException) {
            state = ShellState.ERROR
            errorMessage = error.message ?: error.javaClass.simpleName
            renderErrorFallback()
        }
    }

    private fun render() {
        val isRunning = state == ShellState.RUNNING
        val isError = state == ShellState.ERROR

        statusText.setText(
            when (state) {
                ShellState.IDLE -> R.string.state_idle
                ShellState.RUNNING -> R.string.state_running
                ShellState.ERROR -> R.string.state_error
            }
        )
        statusDot.backgroundTintList = ColorStateList.valueOf(
            getColor(
                when (state) {
                    ShellState.IDLE -> R.color.status_idle
                    ShellState.RUNNING -> R.color.status_running
                    ShellState.ERROR -> R.color.status_error
                }
            )
        )

        startButton.isEnabled = !isRunning && !isError
        stopButton.isEnabled = isRunning || isError

        if (isError) {
            errorText.text = getString(R.string.error_detail, errorMessage ?: getString(R.string.error_unknown))
            errorText.visibility = View.VISIBLE
        } else {
            errorText.text = ""
            errorText.visibility = View.GONE
        }
    }

    /** Последний безопасный рендер, если основной render() неожиданно завершился ошибкой. */
    private fun renderErrorFallback() {
        statusText.setText(R.string.state_error)
        statusDot.backgroundTintList = ColorStateList.valueOf(getColor(R.color.status_error))
        startButton.isEnabled = false
        stopButton.isEnabled = true
        errorText.text = getString(R.string.error_detail, errorMessage ?: getString(R.string.error_unknown))
        errorText.visibility = View.VISIBLE
    }

    companion object {
        private const val STATE_KEY = "shell_state"
        private const val ERROR_KEY = "shell_error"
    }
}
