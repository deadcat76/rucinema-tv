package com.dlna.rucinema.torrent

internal const val OPENING_HASH_FAILURE_LIMIT = 4

internal data class SessionErrorSnapshot(
    val isActive: Boolean,
    val fatalFileError: String? = null,
    val openingHashFailures: Int = 0,
    val openingHashLimitExceeded: Boolean = false
) {
    companion object {
        val INACTIVE = SessionErrorSnapshot(isActive = false)
    }
}

/**
 * Isolates libtorrent FileErrorAlert and HashFailedAlert callbacks to the currently active
 * torrent handle and cache generation so delayed alerts from stopped, switched, or rotated
 * sessions can never abort a newer playback session.
 */
internal class TorrentSessionErrorTracker<H : Any>(
    private val openingHashFailureLimit: Int = OPENING_HASH_FAILURE_LIMIT,
    private val sameHandle: (expected: H, actual: H) -> Boolean = { a, b -> a == b }
) {
    private data class ActiveTarget<H : Any>(
        val generationId: Long,
        val handle: H,
        val openingPieces: IntRange,
        val saveDirName: String?
    )

    private var nextGenerationId: Long = 0L
    private var activeTarget: ActiveTarget<H>? = null
    private var fatalFileError: String? = null
    private var openingHashFailures: Int = 0

    @Synchronized
    fun activate(handle: H, openingPieces: IntRange, saveDirName: String? = null): Long {
        val generationId = ++nextGenerationId
        activeTarget = ActiveTarget(
            generationId = generationId,
            handle = handle,
            openingPieces = openingPieces,
            saveDirName = saveDirName?.takeIf { it.isNotBlank() }
        )
        fatalFileError = null
        openingHashFailures = 0
        return generationId
    }

    @Synchronized
    fun deactivate() {
        activeTarget = null
        fatalFileError = null
        openingHashFailures = 0
    }

    @Synchronized
    fun onFileError(
        alertHandle: H?,
        isAlertHandleValid: Boolean,
        errorMessage: String?,
        filename: String? = null
    ): Boolean {
        val target = activeTarget ?: return false
        if (alertHandle == null || !isAlertHandleValid || !sameHandle(target.handle, alertHandle)) {
            return false
        }
        if (conflictsWithSaveDir(target.saveDirName, filename)) {
            return false
        }
        val detail = errorMessage?.takeIf { it.isNotBlank() } ?: "проверьте свободную память устройства"
        fatalFileError = "Ошибка записи кэша на диск: $detail."
        return true
    }

    @Synchronized
    fun onHashFailed(
        alertHandle: H?,
        isAlertHandleValid: Boolean,
        pieceIndex: Int
    ): Boolean {
        val target = activeTarget ?: return false
        if (alertHandle == null || !isAlertHandleValid || !sameHandle(target.handle, alertHandle)) {
            return false
        }
        if (pieceIndex !in target.openingPieces) {
            return false
        }
        openingHashFailures++
        return true
    }

    @Synchronized
    fun resetOpeningHashFailures(generationId: Long): Boolean {
        val target = activeTarget ?: return false
        if (target.generationId != generationId) return false
        openingHashFailures = 0
        return true
    }

    @Synchronized
    fun snapshot(generationId: Long): SessionErrorSnapshot {
        val target = activeTarget ?: return SessionErrorSnapshot.INACTIVE
        if (target.generationId != generationId) return SessionErrorSnapshot.INACTIVE
        return SessionErrorSnapshot(
            isActive = true,
            fatalFileError = fatalFileError,
            openingHashFailures = openingHashFailures,
            openingHashLimitExceeded = openingHashFailures >= openingHashFailureLimit
        )
    }

    private fun conflictsWithSaveDir(targetDirName: String?, filename: String?): Boolean {
        if (targetDirName.isNullOrBlank() || !targetDirName.startsWith("stream_")) return false
        if (filename.isNullOrBlank()) return false
        val alertStreamDir = filename
            .replace('\\', '/')
            .split('/')
            .lastOrNull { it.startsWith("stream_") }
            ?: return false
        return alertStreamDir != targetDirName
    }
}
