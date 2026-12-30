package com.gigaedge.android.dialogue

/**
 * Клиентское окно общего продолжения диалога после успешного ответа.
 * Deadline монотонный (передаётся clockMs, в сервисе — SystemClock.elapsedRealtime()).
 * Не управляет clarification follow-up: он остаётся на стороне graph (listen_again/reply_played).
 */
class ConversationWindowController(private val clockMs: () -> Long) {
    private var deadlineMs: Long? = null

    val isOpen: Boolean
        get() = deadlineMs != null

    /** Открывает окно на windowSeconds; возвращает false для неположительного окна. */
    fun open(windowSeconds: Int): Boolean {
        if (windowSeconds <= 0) return false
        deadlineMs = clockMs() + windowSeconds.toLong() * 1000L
        return true
    }

    fun close() {
        deadlineMs = null
    }

    fun remainingMs(): Long {
        val deadline = deadlineMs ?: return 0L
        return (deadline - clockMs()).coerceAtLeast(0L)
    }

    /** Оставшиеся секунды с округлением вверх; 0, если окно закрыто. */
    fun remainingSeconds(): Int {
        if (deadlineMs == null) return 0
        return ((remainingMs() + 999L) / 1000L).toInt()
    }

    /** Если deadline достигнут — закрывает окно и возвращает true (один раз). */
    fun consumeExpired(): Boolean {
        val deadline = deadlineMs ?: return false
        if (clockMs() < deadline) return false
        deadlineMs = null
        return true
    }
}
