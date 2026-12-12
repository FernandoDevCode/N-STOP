package com.stash.feature.home

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Explicit negative feedback; no profile uploaded and no credentials stored. */
@Singleton
class SonoraDiscoveryFeedbackStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("sonora_discovery_feedback_v1", Context.MODE_PRIVATE)

    private val _rejected = MutableStateFlow(prefs.getStringSet("rejected", emptySet()).orEmpty().toSet())
    val rejectedIds: StateFlow<Set<String>> = _rejected

    fun rejectedVideoIds(): Set<String> = _rejected.value

    @Synchronized
    fun reject(videoId: String) {
        if (videoId.isBlank()) return
        val updated = (rejectedVideoIds().toList().takeLast(249) + videoId).toSet()
        prefs.edit().putStringSet("rejected", updated).apply()
        _rejected.value = updated
    }
}
