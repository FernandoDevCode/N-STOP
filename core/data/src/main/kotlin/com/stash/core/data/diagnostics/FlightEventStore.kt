package com.stash.core.data.diagnostics

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.LocalDate

/**
 * Retains only the explicitly structured SonoraFlight events from the existing logcat tail.
 * Never copies arbitrary URLs, query strings, titles, headers or exception messages.
 * App-private, low-frequency writes on the existing capture thread.
 */
internal class FlightEventStore(
    private val directory: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxBytes: Long = 20L * 1024 * 1024,
) {
    @Synchronized
    fun appendLogcat(line: String) {
        val body = LINE.matchEntire(line)?.groupValues?.get(1) ?: return
        if (!EVENT.matches(body)) return
        val now = clock()
        val date = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate()
        prune(date)
        val payload = "$now $body\n"
        if (!directory.isDirectory && !directory.mkdirs()) return
        val target = File(directory, "flight-$date.txt")
        val bytes = payload.toByteArray(Charsets.UTF_8)
        if (bytes.size.toLong() > maxBytes) return
        var used = filesUnsafe().sumOf { it.length() }
        // Remove oldest days only; if the active day alone fills the quota,
        // drop new events rather than truncate an event already recorded.
        for (old in filesUnsafe()) {
            if (used + bytes.size <= maxBytes) break
            if (old == target) break
            val size = old.length()
            if (old.delete()) used -= size
        }
        if (used + bytes.size <= maxBytes) target.appendBytes(bytes)
    }

    @Synchronized
    fun files(): List<File> {
        prune(Instant.ofEpochMilli(clock()).atZone(ZoneOffset.UTC).toLocalDate())
        return filesUnsafe()
    }

    @Synchronized
    fun recent(limit: Int = 100): String {
        val result = ArrayDeque<String>()
        for (file in files()) {
            file.useLines { lines ->
                lines.forEach {
                    result.addLast(it)
                    while (result.size > limit) result.removeFirst()
                }
            }
        }
        return result.joinToString("\n")
    }

    private fun filesUnsafe(): List<File> = directory.listFiles().orEmpty()
        .filter { it.isFile && FILE.matches(it.name) }.sortedBy { it.name }

    private fun prune(today: LocalDate) {
        val earliest = today.minusDays(6)
        filesUnsafe().forEach { file ->
            val date = runCatching { LocalDate.parse(file.name.removePrefix("flight-").removeSuffix(".txt")) }.getOrNull()
            if (date == null || date < earliest) file.delete()
        }
    }

    private companion object {
        val FILE = Regex("""flight-\d{4}-\d{2}-\d{2}\.txt""")
        val LINE = Regex("""^\S+ \S+\s+\d+\s+\d+ [VDIWEF] SonoraFlight\s*: (.*)$""")
        val EVENT = Regex(
            """(?:app state=(?:foreground|background)|media3 isPlaying=(?:true|false)|media3 state=[0-9]+ trackId=(?:null|-?[0-9]+) positionMs=-?[0-9]+ bufferedMs=-?[0-9]+ playWhenReady=(?:true|false)|search source=(?:SPOTIFY|YOUTUBE|YOUTUBE_MUSIC) outcome=(?:cancelled|success count=[0-9]+|empty|error retry=(?:true|false)|unknown) elapsedMs=[0-9]+)"""
        )
    }
}
