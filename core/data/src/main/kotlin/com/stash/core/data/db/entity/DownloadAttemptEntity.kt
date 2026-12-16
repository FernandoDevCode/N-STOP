package com.stash.core.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.stash.core.model.DownloadFailureType
import com.stash.core.model.DownloadStatus

/** Local audit trail. Deleting the queue record also deletes its attempts. */
@Entity(
    tableName = "download_attempts",
    foreignKeys = [
        ForeignKey(
            entity = DownloadQueueEntity::class,
            parentColumns = ["id"],
            childColumns = ["queue_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["queue_id", "attempt_no"], unique = true)],
)
data class DownloadAttemptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "queue_id") val queueId: Long,
    @ColumnInfo(name = "attempt_no") val attemptNo: Int,
    val status: DownloadStatus,
    @ColumnInfo(name = "failure_type") val failureType: DownloadFailureType,
    @ColumnInfo(name = "retry_count") val retryCount: Int,
    /** Closed set of outcome codes. Never copy provider messages, URLs or track metadata here. */
    val reason: String,
    @ColumnInfo(name = "recorded_at") val recordedAt: Long,
)
