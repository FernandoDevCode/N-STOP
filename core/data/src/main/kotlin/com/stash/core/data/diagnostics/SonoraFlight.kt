package com.stash.core.data.diagnostics

import android.util.Log

/** Fixed-schema telemetry only. The recorder validates the body again before retaining it. */
object SonoraFlight {
    fun record(event: String) {
        runCatching { Log.i("SonoraFlight", "atMs=${System.currentTimeMillis()} $event") }
    }
}
