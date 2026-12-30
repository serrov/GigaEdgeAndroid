package com.gigaedge.android.dialogue

import com.gigaedge.android.settings.ReplyStyle

/** Системные инструкции краткости для local и MCP графов (не добавляются в user message). */
object ReplyStylePrompts {
    fun forStyle(style: ReplyStyle): String = when (style) {
        ReplyStyle.SHORT ->
            "Отвечай кратко, сразу сообщай результат. Для успешного действия достаточно короткого " +
                "подтверждения. Не добавляй приветствий и длинных объяснений. Не опускай важные " +
                "значения, единицы измерения и ошибки."
        ReplyStyle.NORMAL ->
            "Отвечай естественно и лаконично. При необходимости добавляй одно короткое пояснение."
        ReplyStyle.DETAILED ->
            "Давай подробный, но структурированный ответ. Объясняй результат и важные ограничения. " +
                "Не повторяй запрос пользователя."
    }
}
