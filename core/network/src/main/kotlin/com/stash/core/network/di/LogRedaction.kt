package com.stash.core.network.di

/** Convert OkHttp BASIC output to fixed fields before writing to Android's log. */
internal object LogRedaction {
    private val status = Regex("^<-- ([1-5][0-9][0-9])\\b")
    private val elapsed = Regex("\\(([0-9]{1,9})ms(?:,[^\\r\\n]*)?\\)$")

    fun summarize(line: String): String? {
        if (line.startsWith("<-- HTTP FAILED:")) return "outcome=transport_error"
        val code = status.find(line)?.groupValues?.get(1) ?: return null
        val ms = elapsed.find(line)?.groupValues?.get(1)
        return if (ms == null) "http=$code" else "http=$code elapsedMs=$ms"
    }
}
