package com.gigaedge.android

/**
 * JNI-обёртка над локальным Giga Edge SDK (этап 9).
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
     * [testMcpUrl] пустой — локальный диалог без инструментов и сети (этап 7);
     * непустой — Stage 9 Test MCP: граф Home Assistant adapter и подключение к
     * указанному тестовому endpoint (virtual_house) по Streamable HTTP.
     */
    external fun nativeCreate(modelDir: String, testMcpUrl: String): Long

    external fun nativeLastError(): String

    external fun nativeStart(handle: Long): Boolean

    external fun nativeStop(handle: Long)

    external fun nativeDestroy(handle: Long)

    /** PCM16 16 кГц, моно; длина обычно 800 сэмплов (50 мс). */
    external fun nativePushAudio(handle: Long, pcm: ShortArray, length: Int)

    /** [kind, text] или null, если событий нет. */
    external fun nativePollEvent(handle: Long): Array<String>?

    /** PCM16 моно; null, если за timeoutMs аудио не появилось. */
    external fun nativePollTtsAudio(handle: Long, timeoutMs: Int): ShortArray?

    external fun nativeGetTtsSampleRate(handle: Long): Int
}
