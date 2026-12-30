package com.gigaedge.android.enhance

import android.content.Context
import com.gigaedge.enhance.Models
import java.util.Locale

enum class EnhanceModelStatus { INSTALLED, MISSING, ERROR }

/**
 * Этап 8: метаданные pinned-модели GigaEdge Enhance.
 *
 * AAR: gigaedge-enhance-model-quality48-1.0.0-release.aar (официальный release v1.0.0,
 * SHA-256 338198190c7c3c7ae92557b3f78e2e7099063d16a83b22cb1c8fa2b83dd9231c).
 * Asset: enhance/models/quality48.enhance, 9 161 208 байт,
 * SHA-256 59369cd262108604338d4d34af7b5b60d0703c64499e29f728e7cffa2f7e3967
 * (совпадает с LFS-объектом в v1.0.1).
 */
object EnhanceModelInfo {
    const val MODEL_NAME = "quality48"
    const val ASSET_PATH = "enhance/models/quality48.enhance"
    const val ASSET_SIZE_BYTES = 9_161_208L
    const val MODEL_SHA256 = "59369cd262108604338d4d34af7b5b60d0703c64499e29f728e7cffa2f7e3967"

    const val SDK_RELEASE_TAG = "v1.0.0"
    const val SDK_RELEASE_COMMIT = "d55d693be6c73df4804f296687e4e4bbb5783938"
    const val SDK_AAR_SHA256 = "4a16b94e361a90d095476208afd026791aec747bfcc9324461d98168160e8a72"
    const val MODEL_AAR_SHA256 = "338198190c7c3c7ae92557b3f78e2e7099063d16a83b22cb1c8fa2b83dd9231c"
    const val RELEASE_ZIP_SHA256 = "4a47d62193731b300549772b701145abe1978cc73a5d0ae6a3138b73fe7ecf35"

    /** Список моделей, реально доступных через официальный API Models.available(context). */
    fun availableModelNames(context: Context): List<String> = try {
        Models.available(context.applicationContext)
    } catch (_: Throwable) {
        emptyList()
    }

    /**
     * Статус модели: установлена (asset найден), отсутствует (asset не найден) или ошибка
     * (официальный API/загрузка asset бросили исключение).
     */
    fun detect(context: Context): EnhanceModelStatus = try {
        if (Models.available(context.applicationContext).contains(MODEL_NAME)) {
            EnhanceModelStatus.INSTALLED
        } else {
            EnhanceModelStatus.MISSING
        }
    } catch (_: Throwable) {
        EnhanceModelStatus.ERROR
    }

    fun sizeLabel(): String = String.format(Locale.US, "%.1f МБ", ASSET_SIZE_BYTES / 1_048_576.0)
}
