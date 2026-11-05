package com.cussou.autotiq.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "proximity_states")
data class ProximityStateEntity(
    @PrimaryKey
    val pointId: Long,
    val isInside: Boolean,
    val lastChecked: Long,
    @ColumnInfo(defaultValue = "0")
    val lastAlertAt: Long = 0L,
)
