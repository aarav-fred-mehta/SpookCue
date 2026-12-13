package dev.spookcue.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSerializationTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun testCatalogSerialization() {
        val raw = """
            [
              {
                "tmdb_id": 138843,
                "title": "The Conjuring",
                "release_year": 2013,
                "runtime_minutes": 112,
                "scare_count": 12,
                "poster_path": "/wVYREutTvI2tmxr6ujrHT704wGF.jpg",
                "has_acoustic_sync": true,
                "sync_type": "audio_hash"
              }
            ]
        """.trimIndent()

        val items = json.decodeFromString<List<MovieCatalogItem>>(raw)
        assertEquals(1, items.size)
        assertEquals("The Conjuring", items[0].title)
        assertEquals(138843, items[0].tmdbId)
        assertEquals(12, items[0].scareCount)
        assertTrue(items[0].hasAcousticSync)
        assertEquals("audio_hash", items[0].syncType)
    }

    @Test
    fun testMovieDetailsDecoupledSerialization() {
        val raw = """
            {
              "tmdb_id": 138843,
              "title": "The Conjuring",
              "release_year": 2013,
              "runtime_minutes": 112,
              "sync_type": "audio_hash",
              "audio_offset_ms": 15000,
              "scares": [
                {
                  "id": "scare_01",
                  "resolved_time_ms": 1245000,
                  "type": "major",
                  "description": "Clap clap in the cellar"
                }
              ]
            }
        """.trimIndent()

        val movie = json.decodeFromString<MovieDetails>(raw)
        assertEquals(138843, movie.tmdbId)
        assertEquals(1, movie.scares.size)
        assertEquals("major", movie.scares[0].type)
        assertEquals("audio_hash", movie.syncType)
        assertEquals(15000L, movie.audioOffsetMs)
    }

    @Test
    fun testMovieSyncDataAudioHashesSerialization() {
        val raw = """
            {
              "tmdb_id": 447332,
              "type": "audio_hash",
              "audio_hashes": [
                { "h": 21849182, "t": 12500 },
                { "h": 8392104, "t": 14200 }
              ]
            }
        """.trimIndent()

        val syncData = json.decodeFromString<MovieSyncData>(raw)
        assertEquals(447332, syncData.tmdbId)
        assertEquals("audio_hash", syncData.type)
        assertEquals(2, syncData.audioHashes.size)
        assertEquals(21849182, syncData.audioHashes[0].h)
        assertEquals(12500L, syncData.audioHashes[0].t)
    }

    @Test
    fun testCatalogSerializationWithNullReleaseYear() {
        val raw = """
            [
              {
                "tmdb_id": 1107568,
                "title": "Liar Liar",
                "release_year": null,
                "runtime_minutes": 0,
                "scare_count": 3,
                "poster_path": "",
                "has_acoustic_sync": false
              }
            ]
        """.trimIndent()

        val items = json.decodeFromString<List<MovieCatalogItem>>(raw)
        assertEquals(1, items.size)
        assertEquals("Liar Liar", items[0].title)
        assertEquals(1107568, items[0].tmdbId)
        assertNull(items[0].releaseYear)
        assertEquals(3, items[0].scareCount)
        assertEquals(false, items[0].hasAcousticSync)
    }

    @Test
    fun testMovieDetailsAffineAndSegmentsSerialization() {
        val raw = """
            {
              "tmdb_id": 10072,
              "title": "An American Haunting",
              "release_year": 2005,
              "runtime_minutes": 96,
              "sync_type": "audio_hash",
              "audio_offset_ms": -4750,
              "audio_time_scale": 0.95904,
              "audio_sync_sig": "a1b2c3d4e5f6",
              "audio_sync_segments": [
                { "start_hash_ms": 0, "offset_ms": -4750 },
                { "start_hash_ms": 2500000, "end_hash_ms": 3800000, "offset_ms": -8500, "scale": 1.0 }
              ],
              "scares": []
            }
        """.trimIndent()

        val details = json.decodeFromString<MovieDetails>(raw)
        assertEquals(-4750L, details.audioOffsetMs)
        assertEquals(0.95904, details.audioTimeScale, 1e-5)
        assertEquals("a1b2c3d4e5f6", details.audioSyncSig)
        assertEquals(2, details.audioSyncSegments.size)
        assertEquals(2_500_000L, details.audioSyncSegments[1].startHashMs)
        assertEquals(3_800_000L, details.audioSyncSegments[1].endHashMs)
        assertEquals(-8500L, details.audioSyncSegments[1].offsetMs)
    }
}
