package com.gigaedge.android.dialogue

/** Структурированный смысловой исход хода ассистента (не результат анализа текста ответа). */
enum class ReplyOutcome {
    SUCCESS,
    ERROR,
    CLARIFICATION,
    UNKNOWN,
}
