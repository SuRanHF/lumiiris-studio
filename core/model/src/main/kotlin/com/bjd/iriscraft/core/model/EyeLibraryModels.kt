package com.bjd.iriscraft.core.model

import kotlinx.serialization.Serializable

/**
 * Persistent reusable eye group stored in the independent Eye Library (`filesDir/eye_library`).
 * Completely isolated from workspace drafts and temporary caches.
 */
@Serializable
data class EyeLibraryGroup(
    val id: String,
    val name: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val items: List<EyeAsset> = emptyList()
)

@Serializable
data class EyeLibraryIndex(
    val groups: List<EyeLibraryGroup> = emptyList()
)
