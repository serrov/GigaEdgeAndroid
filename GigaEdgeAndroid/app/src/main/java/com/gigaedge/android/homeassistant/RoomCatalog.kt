package com.gigaedge.android.homeassistant

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class RoomArea(
    val id: String,
    val name: String,
    val stableId: Boolean = false,
)

data class McpIntegrationInfo(
    val mode: String,
    val connected: Boolean,
    val server: String = "",
    val version: String = "",
    val areas: List<RoomArea> = emptyList(),
)

/** Разбор структурированного ответа `NativeEngine.nativeIntegrationInfo()` (JSON без секретов). */
object RoomCatalog {
    fun parseInfo(json: String): McpIntegrationInfo? {
        if (json.isBlank()) return null
        return try {
            val root = JSONObject(json)
            val areas = parseAreas(root.optJSONArray("areas"))
            McpIntegrationInfo(
                mode = root.optString("mode", "local"),
                connected = root.optBoolean("connected", false),
                server = root.optString("server", ""),
                version = root.optString("version", ""),
                areas = areas,
            )
        } catch (_: Exception) {
            null
        }
    }

    fun parseAreas(array: JSONArray?): List<RoomArea> {
        if (array == null) return emptyList()
        val unique = LinkedHashMap<String, RoomArea>()
        for (index in 0 until array.length()) {
            val item = array.opt(index)
            val area = when (item) {
                is JSONObject -> {
                    val name = item.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    val id = item.optString("id", "").trim().ifEmpty { normalizeId(name) }
                    RoomArea(
                        id = id,
                        name = name,
                        stableId = item.optBoolean("stable_id", false),
                    )
                }
                is String -> {
                    val name = item.trim()
                    if (name.isEmpty()) continue
                    RoomArea(id = normalizeId(name), name = name, stableId = false)
                }
                else -> continue
            }
            unique.putIfAbsent(area.id, area)
        }
        return unique.values.toList()
    }

    /** Нормализованный идентификатор для случая, когда сервер отдаёт только имя area. */
    fun normalizeId(name: String): String =
        name.trim().replace(WHITESPACE, " ").lowercase(Locale.ROOT)

    private val WHITESPACE = Regex("\\s+")
}
