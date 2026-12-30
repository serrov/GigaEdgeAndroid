package com.gigaedge.android

/**
 * JNI-обёртка над локальным Giga Edge SDK (этап 10).
 *
 * Загружает `libgigaedge_jni.so`; сам SDK приходит как `libgiga_edge_runtime.so`
 * и `libc++_shared.so` в том же APK.
 */
internal object NativeEngine {

    init {
        System.loadLibrary("gigaedge_jni")
    }

    /**
     * Загружает модель из app-private storage. Возвращает 0 при ошибке.
     * Все URL пустые — локальный диалог без инструментов и сети (этап 7).
     * [testMcpUrl] непустой — Stage 9 Test MCP (virtual_house, без токена).
     * [haUrl] + [haToken] непустые — Stage 10 Home Assistant MCP: upstream-граф и
     * подключение по Streamable HTTP с заголовком Authorization: Bearer <token>;
     * [caInfoPath] — путь к PEM CA bundle для HTTPS. Test MCP и Home Assistant
     * одновременно включать нельзя (проверяется и здесь, и в Kotlin).
     * [replyOutputMode] — VOICE (TTS feature), BEEP или SILENT (TTS feature отключён,
     * используется штатный tts_stub графа).
     */
    external fun nativeCreate(
        modelDir: String,
        testMcpUrl: String,
        haUrl: String,
        haToken: String,
        caInfoPath: String,
        replyOutputMode: String
    ): Long

    /** Техническая сводка интеграции (JSON: mode, endpoint, connected, server, tools, entities, areas, error). Без токена. */
    external fun nativeIntegrationInfo(handle: Long): String

    external fun nativeLastError(): String

    external fun nativeStart(handle: Long): Boolean

    external fun nativeStop(handle: Long)

    external fun nativeDestroy(handle: Long)

    /** PCM16 16 кГц, моно; длина обычно 800 сэмплов (50 мс). */
    external fun nativePushAudio(handle: Long, pcm: ShortArray, length: Int)

    /** Одноразовый manual_activation на следующем аудиотике (окно продолжения диалога). */
    external fun nativeRequestManualActivation(handle: Long)

    /** Одноразовый cancel_session на следующем аудиотике (истечение окна продолжения). */
    external fun nativeRequestCancelSession(handle: Long)

    /** [kind, text] или null, если событий нет; kind="outcome" несёт SUCCESS/ERROR/CLARIFICATION/UNKNOWN. */
    external fun nativePollEvent(handle: Long): Array<String>?

    /** PCM16 моно; null, если за timeoutMs аудио не появилось. */
    external fun nativePollTtsAudio(handle: Long, timeoutMs: Int): ShortArray?

    external fun nativeGetTtsSampleRate(handle: Long): Int

    /** Диагностика spotter: JSON {available, has_value, score, event, age_ms}; без аудио и токенов. */
    external fun nativeGetWakeDiagnostics(handle: Long): String
}
