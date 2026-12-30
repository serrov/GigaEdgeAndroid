package com.gigaedge.android.models

enum class ModelDownloadStatus {
    IDLE,
    RUNNING,
    VERIFYING,
    INSTALLING,
    SUCCESS,
    CANCELLED,
    ERROR,
}

data class ModelDownloadSnapshot(
    val status: ModelDownloadStatus = ModelDownloadStatus.IDLE,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val speedBytesPerSecond: Long = 0L,
    val currentPart: String? = null,
    val currentFile: String? = null,
    val message: String? = null,
    val errorCode: String? = null,
    val updatedAtMs: Long = 0L,
) {
    val active: Boolean
        get() = status == ModelDownloadStatus.RUNNING ||
            status == ModelDownloadStatus.VERIFYING ||
            status == ModelDownloadStatus.INSTALLING

    val percent: Int
        get() = if (totalBytes > 0L) {
            ((downloadedBytes.coerceIn(0L, totalBytes) * 100L) / totalBytes).toInt().coerceIn(0, 100)
        } else {
            0
        }
}

/** In-process состояние ModelDownloadService для UI (Activity и сервис работают в одном процессе). */
object ModelDownloadState {
    private val lock = Any()
    private var snapshot = ModelDownloadSnapshot()

    fun snapshot(): ModelDownloadSnapshot = synchronized(lock) { snapshot }

    fun set(value: ModelDownloadSnapshot) {
        synchronized(lock) {
            snapshot = value.copy(updatedAtMs = System.currentTimeMillis())
        }
    }

    fun update(transform: (ModelDownloadSnapshot) -> ModelDownloadSnapshot): ModelDownloadSnapshot {
        synchronized(lock) {
            snapshot = transform(snapshot).copy(updatedAtMs = System.currentTimeMillis())
            return snapshot
        }
    }
}
