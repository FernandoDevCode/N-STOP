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
        val match = LINE.matchEntire(line) ?: return
        val atMs = match.groupValues[1].toLongOrNull() ?: return
        val body = match.groupValues[2]
        if (!EVENT.matches(body)) return
        val now = clock()
        // Drop expired/future entries rather than re-date replayed logcat lines.
        if (atMs < now - 7L * 24 * 60 * 60 * 1000 || atMs > now + 60_000) return
        val today = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate()
        val date = Instant.ofEpochMilli(atMs).atZone(ZoneOffset.UTC).toLocalDate()
        prune(today)
        if (date < today.minusDays(6)) return
        val payload = "$atMs $body\n"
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
        val LINE = Regex("""^\S+ \S+\s+\d+\s+\d+ [VDIWEF] SonoraFlight\s*: atMs=([0-9]{1,19}) (.*)$""")
        val EVENT = Regex(
            """(?:app state=(?:foreground|background)|media3 isPlaying=(?:true|false)|media3 state=[0-9]+ trackId=(?:null|-?[0-9]+) positionMs=-?[0-9]+ bufferedMs=-?[0-9]+ playWhenReady=(?:true|false)|search source=(?:SPOTIFY|YOUTUBE|YOUTUBE_MUSIC) outcome=(?:cancelled|success count=[0-9]+|empty|error retry=(?:true|false)|unknown) elapsedMs=[0-9]+|spotify catalog (?:http=[0-9]+|network=-?[0-9]+|failure=(?:bootstrap|http|network|renderer|bridge|response))|spotify web state=(?:screen_off|screen_on|network_lost|native_takeover|page_started|page_finished|renderer_gone|permission_requested|permission_cancelled|permission_allowed|permission_denied|activity_foreground|activity_background|activity_closed)|spotify web (?:http=[0-9]+|network=-?[0-9]+) scope=(?:main|media)|spotify web media=(?:playing|pause|waiting|stalled|ended|error|seeking|seeked|progress|online|offline|hidden|visible) positionMs=-?[0-9]+ durationMs=-?[0-9]+|spotify service state=(?:watchdog|started|stopped|start_failed)|spotify network validated=(?:true|false) wifi=(?:true|false) cellular=(?:true|false)|spotify requested type=(?:TRACK|ARTIST|ALBUM) id=[A-Za-z0-9]{22})"""
        )
    }
}
