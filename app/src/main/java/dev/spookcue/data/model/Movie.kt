package dev.spookcue.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AudioSyncSegment(
    @SerialName("start_hash_ms") val startHashMs: Long,
    @SerialName("end_hash_ms") val endHashMs: Long? = null,
    @SerialName("offset_ms") val offsetMs: Long = 0L,
    val scale: Double = 1.0
)

@Serializable
data class MovieCatalogItem(
    @SerialName("tmdb_id") val tmdbId: Int,
    val title: String,
    @SerialName("release_year") val releaseYear: Int? = null,
    @SerialName("runtime_minutes") val runtimeMinutes: Int = 0,
    @SerialName("scare_count") val scareCount: Int = 0,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("has_acoustic_sync") val hasAcousticSync: Boolean = false,
    @SerialName("sync_type") val syncType: String = "audio_hash",
    @SerialName("audio_offset_ms") val audioOffsetMs: Long = 0L,
    @SerialName("audio_time_scale") val audioTimeScale: Double = 1.0,
    @SerialName("audio_sync_sig") val audioSyncSig: String = "",
    @SerialName("last_synced_at") val lastSyncedAt: Long? = null,
    val tags: List<String> = emptyList()
)

@Serializable
data class MovieDetails(
    @SerialName("tmdb_id") val tmdbId: Int,
    val title: String,
    @SerialName("release_year") val releaseYear: Int? = null,
    @SerialName("runtime_minutes") val runtimeMinutes: Int = 0,
    @SerialName("sync_type") val syncType: String = "audio_hash",
    @SerialName("audio_offset_ms") val audioOffsetMs: Long = 0L,
    @SerialName("audio_time_scale") val audioTimeScale: Double = 1.0,
    @SerialName("audio_sync_segments") val audioSyncSegments: List<AudioSyncSegment> = emptyList(),
    @SerialName("audio_sync_sig") val audioSyncSig: String = "",
    val scares: List<JumpScare> = emptyList()
)

@Serializable
data class MovieSyncData(
    @SerialName("tmdb_id") val tmdbId: Int,
    val type: String = "audio_hash",
    @SerialName("fp_version") val fpVersion: Int = 1,
    @SerialName("audio_hashes") val audioHashes: List<AudioHashEntry> = emptyList()
)

@Serializable
data class AudioHashEntry(
    val h: Int, // 32-bit landmark peak hash
    val t: Long // Timestamp in milliseconds
)
