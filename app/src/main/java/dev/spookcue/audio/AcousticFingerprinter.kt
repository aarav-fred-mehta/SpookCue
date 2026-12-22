package dev.spookcue.audio

import dev.spookcue.data.model.AudioHashEntry
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Acoustic Landmark / Peak Constellation Fingerprinter (v2).
 *
 * Converts 16 kHz audio waveforms into compact 32-bit peak-pair landmark hashes.
 * Design decisions from pocket-mode testing:
 * - Per-band Rayleigh-calibrated SNR gating suppresses stationary noise/hums without crushing quiet speech.
 * - No hard temporal NMS: room reverb smears peaks slightly across adjacent frames, so keeping
 *   per-frame band maxima preserves recall inside a pocket.
 * - Forward pairing starts at `dt >= 3` frames to skip redundant echo pairs produced by room reflections.
 *
 * Must stay mathematically identical to the offline hash generator used to build `sync/<tmdb_id>.json`.
 */
@Singleton
class AcousticFingerprinter @Inject constructor() {

    companion object {
        const val CURRENT_FP_VERSION = 2
        const val SAMPLE_RATE = 16000
        const val FFT_SIZE = 1024
        const val HOP_SIZE = 512 // 32ms hop @ 16kHz
        const val MIN_DELTA_FRAMES = 3 // Skip redundant dt=2 echo pairs
        const val MAX_DELTA_FRAMES = 35 // Up to ~1.12s ahead
        const val FAN_VALUE = 4 // Max forward peak pairs per anchor peak

        // Frequency ranges (bins) for 4 log bands (15.625 Hz per bin)
        val FREQ_BANDS = listOf(
            16..31,   // 250 Hz - 500 Hz
            32..63,   // 500 Hz - 1000 Hz
            64..127,  // 1000 Hz - 2000 Hz
            128..255  // 2000 Hz - 4000 Hz
        )

        // Per-band peak-to-mean SNR thresholds calibrated to each band's Rayleigh noise floor
        // (16, 32, 64, 128 bins respectively): ~11x white-noise suppression while preserving quiet dialogue
        val BAND_MIN_SNR_RATIOS = floatArrayOf(2.4f, 2.6f, 2.8f, 3.0f)

        const val MIN_PEAK_MAGNITUDE = 6.0f
        const val SILENCE_GATE_SAMPLE = 60
        const val P95_SILENCE_GATE_SAMPLE = 20
        const val P95_TARGET_AMPLITUDE = 0.40f
        const val MAX_PEAK_GAIN = 120.0f // Covers quiet pocket mic audio (comparable to legacy 5x AGC * 24x cap)
    }

    private val hannWindow = FloatArray(FFT_SIZE) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
    }

    data class Peak(val frameIdx: Int, val freqBin: Int, val magnitude: Float)

    /**
     * Extracts v2 landmark hashes from PCM FloatArray audio samples (normalized -1.0..1.0).
     */
    fun extractFingerprints(samples: FloatArray, startTimestampOffsetMs: Long = 0L): List<AudioHashEntry> {
        if (samples.size < FFT_SIZE) return emptyList()

        val numFrames = (samples.size - FFT_SIZE) / HOP_SIZE + 1
        val peaks = mutableListOf<Peak>()

        val real = FloatArray(FFT_SIZE)
        val imag = FloatArray(FFT_SIZE)
        val magnitudes = FloatArray(FFT_SIZE / 2)

        // Per-frame FFT + band-max extraction with per-band Rayleigh-calibrated SNR gate
        for (frame in 0 until numFrames) {
            val offset = frame * HOP_SIZE
            for (i in 0 until FFT_SIZE) {
                real[i] = samples[offset + i] * hannWindow[i]
                imag[i] = 0f
            }

            fftRadix2(real, imag)

            for (k in 0 until FFT_SIZE / 2) {
                magnitudes[k] = sqrt(real[k] * real[k] + imag[k] * imag[k])
            }

            for (bandIdx in FREQ_BANDS.indices) {
                val band = FREQ_BANDS[bandIdx]
                var maxMag = 0f
                var bestBin = -1
                var sumMag = 0f
                var count = 0
                for (b in band) {
                    val m = magnitudes[b]
                    sumMag += m
                    count++
                    if (m > maxMag) {
                        maxMag = m
                        bestBin = b
                    }
                }
                val bandMean = if (count > 0) sumMag / count else 0f
                val snr = if (bandMean > 1e-6f) maxMag / bandMean else 0f
                if (bestBin != -1 &&
                    maxMag > MIN_PEAK_MAGNITUDE &&
                    snr >= BAND_MIN_SNR_RATIOS[bandIdx]
                ) {
                    peaks.add(Peak(frameIdx = frame, freqBin = bestBin, magnitude = snr))
                }
            }
        }

        // Forward peak pairing across [MIN_DELTA_FRAMES..MAX_DELTA_FRAMES] sorted by (frame, -SNR)
        val hashes = mutableListOf<AudioHashEntry>()
        peaks.sortWith(compareBy<Peak> { it.frameIdx }.thenByDescending { it.magnitude })

        for (i in peaks.indices) {
            val anchor = peaks[i]
            val timestampMs = startTimestampOffsetMs + (anchor.frameIdx.toLong() * HOP_SIZE * 1000L / SAMPLE_RATE)
            var pairsFound = 0

            for (j in (i + 1) until peaks.size) {
                val target = peaks[j]
                val deltaFrames = target.frameIdx - anchor.frameIdx
                if (deltaFrames > MAX_DELTA_FRAMES) break
                if (deltaFrames < MIN_DELTA_FRAMES) continue
                if (kotlin.math.abs(anchor.freqBin - target.freqBin) < 2) continue

                val hash = encodeHash(anchor.freqBin, target.freqBin, deltaFrames)
                hashes.add(AudioHashEntry(h = hash, t = timestampMs))
                pairsFound++
                if (pairsFound >= FAN_VALUE) break
            }
        }

        return hashes
    }

    /**
     * Extracts fingerprints directly from 16-bit ShortArray audio frames (raw pre-AGC PCM).
     *
     * Uses unclipped 95th-percentile amplitude normalization so transient coughs/bumps/rustles
     * (<~175 ms in a 3.5 s window) do not crush quiet movie audio, and allows up to 120x gain
     * for distant pocket microphones. Because per-band SNR is scale-invariant, this stays
     * compatible with v2 offline reference hashes.
     */
    fun extractFingerprintsFromShorts(samples: ShortArray, startTimestampOffsetMs: Long = 0L): List<AudioHashEntry> {
        if (samples.isEmpty()) return emptyList()

        val hist = IntArray(32768)
        var maxSample = 0
        for (s in samples) {
            val a = kotlin.math.abs(s.toInt()).coerceAtMost(32767)
            hist[a]++
            if (a > maxSample) maxSample = a
        }

        // Gate out resting microphone silence while preserving normal room dialogue
        if (maxSample < SILENCE_GATE_SAMPLE) return emptyList()

        val targetRank = ((samples.size - 1) * 95L / 100L).toInt()
        var cumulative = 0
        var p95 = maxSample
        for (amp in 0..32767) {
            cumulative += hist[amp]
            if (cumulative > targetRank) {
                p95 = amp
                break
            }
        }
        if (p95 < P95_SILENCE_GATE_SAMPLE) return emptyList()

        // Scale p95 amplitude to target range without hard-clipping (avoiding harmonic distortion)
        val scale = (P95_TARGET_AMPLITUDE / (p95.toFloat() / 32768.0f)).coerceAtMost(MAX_PEAK_GAIN)
        val floats = FloatArray(samples.size) { (samples[it] / 32768.0f) * scale }
        return extractFingerprints(floats, startTimestampOffsetMs)
    }

    /**
     * Combines f1 (9 bits), f2 (9 bits), deltaFrames (6 bits) into a 32-bit integer.
     */
    fun encodeHash(f1: Int, f2: Int, deltaFrames: Int): Int {
        val b1 = f1 and 0x1FF
        val b2 = f2 and 0x1FF
        val dt = deltaFrames and 0x3F
        return (b1) or (b2 shl 9) or (dt shl 18)
    }

    /**
     * In-place Cooley-Tukey Radix-2 FFT.
     */
    private fun fftRadix2(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 0 until n - 1) {
            if (i < j) {
                val tr = real[i]
                real[i] = real[j]
                real[j] = tr
                val ti = imag[i]
                imag[i] = imag[j]
                imag[j] = ti
            }
            var k = n shr 1
            while (k <= j) {
                j -= k
                k = k shr 1
            }
            j += k
        }

        var len = 2
        while (len <= n) {
            val half = len shr 1
            val angle = -2.0 * PI / len
            val wStepR = cos(angle).toFloat()
            val wStepI = sin(angle).toFloat()

            var i = 0
            while (i < n) {
                var wR = 1.0f
                var wI = 0.0f
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR

                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI

                    val nextWR = wR * wStepR - wI * wStepI
                    val nextWI = wR * wStepI + wI * wStepR
                    wR = nextWR
                    wI = nextWI
                }
                i += len
            }
            len = len shl 1
        }
    }
}
