package com.stash.feature.sync

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.stash.core.model.DownloadFailureType

data class FailureReasonDisplay(
    val icon: ImageVector,
    val tint: Color,
    val groupTitle: String,
    val shortLabel: String,
)

/**
 * Display ordering: high-leverage groups (one fix repairs many rows) first.
 * Groups with zero count are filtered out of the UI.
 */
val FailureReasonDisplayOrder: List<DownloadFailureType> = listOf(
    DownloadFailureType.AUTH_EXPIRED,
    DownloadFailureType.STORAGE_ERROR,
    DownloadFailureType.NETWORK,
    DownloadFailureType.PROVIDER_UNAVAILABLE,
    DownloadFailureType.FFMPEG_ERROR,
    DownloadFailureType.LOOKUP_INCOMPLETE,
    DownloadFailureType.RESTRICTED,
    DownloadFailureType.INVALID_FILE,
    DownloadFailureType.TARGET_CHANGED,
    DownloadFailureType.PERSISTENCE_ERROR,
    DownloadFailureType.UNKNOWN,
)

@Composable
fun DownloadFailureType.display(): FailureReasonDisplay {
    val label = stringResource(
        when (this) {
            DownloadFailureType.AUTH_EXPIRED -> R.string.download_failure_auth
            DownloadFailureType.STORAGE_ERROR -> R.string.download_failure_storage
            DownloadFailureType.NETWORK -> R.string.download_failure_network
            DownloadFailureType.PROVIDER_UNAVAILABLE -> R.string.download_failure_unavailable
            DownloadFailureType.FFMPEG_ERROR -> R.string.download_failure_encoding
            DownloadFailureType.LOOKUP_INCOMPLETE -> R.string.download_failure_lookup
            DownloadFailureType.RESTRICTED -> R.string.download_failure_restricted
            DownloadFailureType.INVALID_FILE -> R.string.download_failure_file
            DownloadFailureType.TARGET_CHANGED -> R.string.download_failure_target
            DownloadFailureType.PERSISTENCE_ERROR -> R.string.download_failure_persistence
            DownloadFailureType.UNKNOWN -> R.string.download_failure_unknown
            DownloadFailureType.AMBIGUOUS, DownloadFailureType.INSUFFICIENT_EVIDENCE,
            DownloadFailureType.NONE, DownloadFailureType.NO_MATCH -> error("Not a technical download failure")
        },
    )
    val (icon, tint) = when (this) {
        DownloadFailureType.AUTH_EXPIRED, DownloadFailureType.RESTRICTED -> Icons.Default.Key to Color(0xFFFFAA00)
        DownloadFailureType.STORAGE_ERROR, DownloadFailureType.PERSISTENCE_ERROR -> Icons.Default.Folder to Color(0xFF888888)
        DownloadFailureType.NETWORK -> Icons.Default.WifiOff to Color(0xFF508CFF)
        DownloadFailureType.PROVIDER_UNAVAILABLE -> Icons.Default.CloudOff to Color(0xFFAA66CC)
        DownloadFailureType.FFMPEG_ERROR, DownloadFailureType.INVALID_FILE -> Icons.Default.Settings to Color(0xFFFF5A5A)
        else -> Icons.Default.Help to Color(0xFFAAAAAA)
    }
    return FailureReasonDisplay(icon, tint, label, label)
}
