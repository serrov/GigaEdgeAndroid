package com.gigaedge.android.settings

import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import com.gigaedge.android.AssistantBoundActivity
import com.gigaedge.android.AssistantService
import com.gigaedge.android.R
import com.gigaedge.android.ScreenHeaderHelper
import com.gigaedge.android.homeassistant.RoomArea
import com.gigaedge.android.homeassistant.RoomCatalog

class RoomSettingsActivity : AssistantBoundActivity() {

    private data class RoomOption(val area: RoomArea?, val label: String)

    private lateinit var statusText: TextView
    private lateinit var savedText: TextView
    private lateinit var warningText: TextView
    private lateinit var roomSpinner: Spinner
    private lateinit var refreshButton: Button
    private lateinit var saveButton: Button
    private lateinit var actionStatusText: TextView

    private var savedSettings = AssistantSettings()
    private var roomOptions: List<RoomOption> = emptyList()
    private var catalogAvailable = false
    private var catalogAreas: List<RoomArea> = emptyList()
    private var lastPhase: AssistantService.Phase? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_room_settings)
        ScreenHeaderHelper.bind(this, R.string.settings_row_room)
        statusText = findViewById(R.id.roomStatusText)
        savedText = findViewById(R.id.roomSavedText)
        warningText = findViewById(R.id.roomWarningText)
        roomSpinner = findViewById(R.id.roomSpinner)
        refreshButton = findViewById(R.id.roomRefreshButton)
        saveButton = findViewById(R.id.roomSaveButton)
        actionStatusText = findViewById(R.id.roomActionStatusText)

        savedSettings = AssistantSettingsRepository.load(this)
        refreshButton.setOnClickListener { refreshRoomCatalog() }
        saveButton.setOnClickListener { saveRoomSelection() }
        renderRoomSection()
    }

    override fun onResume() {
        super.onResume()
        savedSettings = AssistantSettingsRepository.load(this)
        refreshRoomCatalog()
    }

    override fun onAssistantConnected(service: AssistantService) {
        refreshRoomCatalog()
    }

    override fun onAssistantSnapshot(snapshot: AssistantService.Snapshot) {
        if (snapshot.phase != lastPhase) {
            lastPhase = snapshot.phase
            refreshRoomCatalog()
        }
    }

    private fun refreshRoomCatalog() {
        val info = RoomCatalog.parseInfo(assistantService?.integrationInfo().orEmpty())
        val mcpActive = info != null && (info.mode == "test_mcp" || info.mode == "ha") && info.connected
        catalogAvailable = mcpActive
        catalogAreas = if (mcpActive) info?.areas.orEmpty() else emptyList()
        renderRoomSection()
    }

    private fun renderRoomSection() {
        if (!::statusText.isInitialized) return
        val savedName = savedSettings.roomName?.trim().orEmpty()
        val savedArea = savedName.takeIf { it.isNotEmpty() }?.let {
            RoomArea(
                id = savedSettings.roomId?.trim()?.takeIf { id -> id.isNotEmpty() }
                    ?: RoomCatalog.normalizeId(it),
                name = it,
                stableId = false,
            )
        }

        val options = mutableListOf<RoomOption>()
        options += RoomOption(null, getString(R.string.settings_room_none))
        var savedMissing = false
        if (catalogAvailable) {
            for (area in catalogAreas) options += RoomOption(area, area.name)
            savedMissing = savedArea != null && catalogAreas.none { sameArea(it, savedArea) }
            if (savedMissing && savedArea != null) {
                options += RoomOption(savedArea, getString(R.string.settings_room_saved_missing_option, savedArea.name))
            }
            statusText.text = if (catalogAreas.isEmpty()) {
                getString(R.string.settings_room_status_empty_catalog)
            } else {
                getString(R.string.settings_room_status_catalog, catalogAreas.size)
            }
        } else {
            if (savedArea != null) options += RoomOption(savedArea, savedArea.name)
            statusText.text = if (savedArea != null) {
                getString(R.string.settings_room_status_no_mcp)
            } else {
                getString(R.string.settings_room_status_no_saved)
            }
        }
        savedText.text = if (savedName.isNotEmpty()) getString(R.string.settings_room_saved_name, savedName) else ""
        if (savedMissing && savedArea != null) {
            warningText.text = getString(R.string.settings_room_warning_missing, savedArea.name)
            warningText.visibility = View.VISIBLE
        } else {
            warningText.text = ""
            warningText.visibility = View.GONE
        }

        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, options.map { it.label })
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        roomSpinner.adapter = adapter
        roomOptions = options
        val selectedIndex = when {
            savedArea == null -> 0
            else -> options.indexOfFirst { option -> option.area != null && sameArea(option.area, savedArea) }
                .takeIf { it >= 0 } ?: 0
        }
        roomSpinner.setSelection(selectedIndex, false)
    }

    private fun saveRoomSelection() {
        val position = roomSpinner.selectedItemPosition
        val selected = roomOptions.getOrNull(position)?.area
        val updated = savedSettings.copy(roomId = selected?.id, roomName = selected?.name)
        try {
            AssistantSettingsRepository.save(this, updated)
            savedSettings = updated
            savedText.text = if (selected != null) getString(R.string.settings_room_saved_name, selected.name) else ""
            actionStatusText.text = getString(
                if (isAssistantActive) R.string.settings_room_saved_restart else R.string.settings_room_saved_offline
            )
        } catch (error: Exception) {
            Log.e(TAG, "room setting save failed: ${error.javaClass.simpleName}")
            actionStatusText.text = getString(
                R.string.settings_room_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun sameArea(left: RoomArea, right: RoomArea): Boolean =
        left.id == right.id || left.name == right.name

    companion object {
        private const val TAG = "GigaEdgeSettings"
    }
}
