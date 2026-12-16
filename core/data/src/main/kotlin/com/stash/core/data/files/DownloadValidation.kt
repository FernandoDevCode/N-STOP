package com.stash.core.data.files

import com.stash.core.common.constants.StashConstants
import com.stash.core.data.audio.AudioMetadata
import kotlin.math.abs

/** A successful transfer alone cannot prove a file is a complete, playable recording. */
fun LocalFileOps.validDownload(
    path: String?,
    metadata: AudioMetadata?,
    expectedDurationMs: Long,
    expectedBytes: Long? = null,
): Boolean {
    if (path.isNullOrBlank() || metadata == null || metadata.durationMs <= 0L ||
        metadata.format.isBlank() || metadata.format == "unknown"
    ) return false
    val size = sizeBytes(path)
    if (size < StashConstants.MIN_PLAYABLE_LOCAL_BYTES || (expectedBytes != null && expectedBytes != size)) return false
    if (expectedDurationMs <= 0L) return true
    val tolerance = maxOf(8_000L, expectedDurationMs / 20)
    return abs(metadata.durationMs - expectedDurationMs) <= tolerance
}
