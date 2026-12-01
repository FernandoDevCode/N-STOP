package com.stash.core.data.diagnostics

import java.io.File
import java.io.IOException
import java.util.UUID

/** User-reported events, not inferred advertisement or connectivity detections. */
enum class IncidentKind {
    PLAYBACK_INTERRUPTION, ADVERTISEMENT, WRONG_TRACK, SEARCH, PERFORMANCE, OTHER,
}

/**
 * Private, bounded snapshots of the existing redacted diagnostics report.
 * No network or audio capture. Called from the diagnostics IO dispatcher.
 * Refuse new snapshots at the storage limit rather than silently deleting evidence.
 */
internal class IncidentSnapshotStore(
    private val directory: File,
    private val maxBytes: Long = 20L * 1024 * 1024,
) {
    @Synchronized
    fun record(kind: IncidentKind, atMs: Long, report: String, note: String? = null) {
        // A killed process may have left an unpublished temporary file.
        directory.listFiles().orEmpty().filter { it.name.startsWith("pending-") && it.name.endsWith(".tmp") }.forEach { it.delete() }
        val description = note?.trim()?.take(500)?.takeIf { it.isNotBlank() }
        val payload = DiagnosticsRedactor.redact(buildString {
            appendLine("User-reported incident: ${kind.name}")
            appendLine("Timestamp (epoch ms): $atMs")
            if (description != null) appendLine("User note: $description")
            appendLine()
            append(report)
        }).toByteArray(Charsets.UTF_8)
        if (payload.size.toLong() + files().sumOf { it.length() } > maxBytes) {
            throw IOException("Incident storage limit reached")
        }
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Incident storage unavailable")
        val target = File(directory, "incident-$atMs-${UUID.randomUUID()}.txt")
        val temporary = File.createTempFile("pending-", ".tmp", directory)
        try {
            temporary.writeBytes(payload)
            if (!temporary.renameTo(target)) throw IOException("Incident snapshot could not be saved")
        } finally {
            temporary.delete()
        }
    }

    @Synchronized
    fun files(): List<File> = directory.listFiles()
        .orEmpty()
        .filter { it.isFile && it.name.matches(FILE_NAME) }
        .sortedBy { it.name }

    @Synchronized
    fun clear() {
        var failed = false
        files().forEach { if (!it.delete()) failed = true }
        if (failed) throw IOException("Could not delete all incident snapshots")
    }

    private companion object {
        val FILE_NAME = Regex("incident-[0-9]+-[a-f0-9-]{36}\\.txt")
    }
}
