package com.stash.core.data.diagnostics

import com.stash.core.model.MusicEngineTrace

/**
 * Scrubs secrets from a diagnostics bundle. Backstop only — the bundle reports
 * auth as booleans, never raw tokens — but error strings and log lines can embed
 * cookies/headers/emails from upstream API failures. High-precision named patterns
 * to avoid nuking stack traces.
 */
object DiagnosticsRedactor {
    private val patterns: List<Pair<Regex, String>> = listOf(

        Regex("""(?i)\b(set-cookie|cookie|authorization):[^\r\n]*""") to "$1: [REDACTED]",
        Regex("""(?i)\b(sp_dc|SAPISID|APISID|HSID|SSID|SIDCC|SID|__Secure-[\w-]+|LOGIN_INFO)=[^;\s"']+""")
            to "$1=[REDACTED]",
        Regex("""(?i)\bbearer\s+\S+""") to "Bearer [REDACTED]",
        Regex("""(?i)\b(access_token|refresh_token|id_token|api_key|apikey|client_secret|key|q|sig|signature|po_token)["']?\s*[:=]\s*["']?[^'";&\s]+["']?""")
            to "$1=[REDACTED]",
        // Email addresses — account PII that can surface in errors/logs/source rows.
        Regex("""(?i)\b[\w.%+-]+@[\w.-]+\.[A-Za-z]{2,}\b""") to "[REDACTED_EMAIL]",
        // Google Cast media server URLs (http://<phone's LAN IP>:<port>/<token>/m/<n>): the phone's
        // address and the URL token, should a log line or a Cast SDK message carry one. Address
        // first, then any token left on its own (a path logged without the host).
        Regex("""(?i)\bhttp://(?:\d{1,3}\.){3}\d{1,3}:\d{1,5}/[0-9a-f]{32}/""") to "http://[REDACTED_LAN]/[REDACTED]/",
        Regex("""(?i)/[0-9a-f]{32}/([ma])/(\d+)""") to "/[REDACTED]/$1/$2",
    )


    private val threadtime = Regex("""^\d\d-\d\d \d\d:\d\d:\d\d\.\d+\s+\d+\s+\d+\s+[VDIWEF]\s+""")
    private val trace = Regex(
        "attempt=[0-9a-f]{32} source=(${MusicEngineTrace.Source.entries.joinToString("|")}) " +
            "(stage=(${MusicEngineTrace.Stage.entries.joinToString("|")}) elapsedMs=\\d{1,12}( count=\\d{1,9})?|" +
            "outcome=(${MusicEngineTrace.Outcome.entries.joinToString("|")}) elapsedMs=\\d{1,12})",
    )
    private val http = Regex("""(?:http=[1-5]\d\d(?: elapsedMs=\d{1,9})?|outcome=transport_error)""")
    private val loudness = Regex("""processed=\d{1,9} skipped=\d{1,9} pending=\d{1,9}""")
    private val lookup = Regex(
        """stage=(?:music|album_detail|music_combined|combined) """ +
            """(?:candidates=\d{1,5} compatible=\d{1,5} selected=(true|false)|""" +
            """reason=(invalid_id|missing_identity|audio_conflict|audio_unconfirmed|isrc_conflict|missing_duration|title_or_version|artist|explicit_conflict|edition_album|edition_year|web_explicit_unknown|explicit_unknown|duration|weak_cross_release|weak_web_duration|same_release|same_isrc|cross_release|web_audio) count=\d{1,5})""",
    )

    /** Recheck on export as older capture files can contain arbitrary app logs. */
    internal fun safeLogLine(line: String): String? {
        if (line.length > 512) return null
        val body = line.replaceFirst(threadtime, "")
        val colon = body.indexOf(':')
        if (colon < 1) return null
        val tag = body.substring(0, colon).trim()
        val value = body.substring(colon + 1).trim()
        val accepted = when (tag) {
            MusicEngineTrace.TAG -> trace.matches(value)
            "SonoraHttp" -> http.matches(value)
            "RecordingResolver" -> lookup.matches(value)
            "LoudnessBackfill" -> loudness.matches(value)
            else -> false
        }
        return if (accepted) "$tag: $value" else null
    }

    internal fun safeLogs(text: String) = text.lineSequence().mapNotNull(::safeLogLine).joinToString("\n")

    private val exceptionClass = Regex("""(?:Caused by: |Suppressed: )?([A-Za-z0-9_.$]+(?:Exception|Error|Throwable))(?::.*)?""")
    private val stackFrame = Regex("""at [A-Za-z0-9_.$<>]+\((?:[A-Za-z0-9_.$:-]+|line -?\d+|Unknown Source|Native Method)\)""")
    private val memory = Regex("""(?:heap: used=\d+MB committed=\d+MB max=\d+MB|pss\(KB\): java=\d+ native=\d+ graphics=\d+ total=\d+)""")

    /** Keep crash classes, frames and memory details. Legacy messages may contain song or account data. */
    internal fun safeCrash(text: String) = text.lineSequence().take(750).mapNotNull { raw ->
        val line = raw.trim()
        when {
            stackFrame.matches(line) || memory.matches(line) -> line
            else -> exceptionClass.matchEntire(line)?.let { match ->
                if (line.startsWith("Caused by: ")) "Caused by: " + match.groupValues[1] else match.groupValues[1]
            }
        }
    }.joinToString("\n")

    fun redact(text: String): String =
        patterns.fold(text) { acc, (re, repl) -> re.replace(acc, repl) }
}
