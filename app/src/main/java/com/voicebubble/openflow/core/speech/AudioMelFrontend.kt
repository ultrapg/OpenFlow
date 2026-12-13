/*
 * Copyright 2026 OpenFlow Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.voicebubble.openflow.core.speech

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin DSP front-end providing:
 * 1. Exact OpenAI Whisper 80-mel / 128-mel log10 spectrograms (`n_fft = 400`, Bluestein 400-pt FFT,
 *    periodic Hann window, `hop = 160`, reflect padding, Slaney mel filterbank, `3000` frames).
 * 2. NVIDIA NeMo / Parakeet 128-mel ln-spectrograms (`n_fft = 512`, Radix-2 FFT, `win = 400`,
 *    `hop = 160`, `preemph = 0.97`, per-feature CMVN normalization).
 */
object AudioMelFrontend {

    const val SAMPLE_RATE = 16_000
    const val HOP_LENGTH = 160

    const val WHISPER_N_FFT = 400
    const val WHISPER_CHUNK_SAMPLES = 480_000 // 30s
    const val WHISPER_N_FRAMES = 3_000
    private const val WHISPER_PAD = WHISPER_N_FFT / 2 // 200
    private const val WHISPER_BLUESTEIN_M = 1_024

    const val NEMO_N_FFT = 512
    const val NEMO_WIN_LENGTH = 400
    const val NEMO_MEL_BINS = 128
    const val NEMO_PREEMPH = 0.97f
    private const val NEMO_LOG_ZERO_GUARD = 5.9604645e-8f // 2^-24

    /**
     * In-place forward Radix-2 Cooley-Tukey complex FFT for power-of-two [n].
     */
    internal fun fftRadix2(re: FloatArray, im: FloatArray, n: Int = re.size, inverse: Boolean = false) {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]
                re[i] = re[j]
                re[j] = tr
                val ti = im[i]
                im[i] = im[j]
                im[j] = ti
            }
        }
        val sign = if (inverse) 1.0 else -1.0
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val ang = sign * (2.0 * PI / len)
            val wStepRe = cos(ang).toFloat()
            val wStepIm = sin(ang).toFloat()
            var base = 0
            while (base < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until half) {
                    val evenIdx = base + k
                    val oddIdx = evenIdx + half
                    val tRe = re[oddIdx] * wRe - im[oddIdx] * wIm
                    val tIm = re[oddIdx] * wIm + im[oddIdx] * wRe
                    re[oddIdx] = re[evenIdx] - tRe
                    im[oddIdx] = im[evenIdx] - tIm
                    re[evenIdx] += tRe
                    im[evenIdx] += tIm
                    val nextWRe = wRe * wStepRe - wIm * wStepIm
                    wIm = wRe * wStepIm + wIm * wStepRe
                    wRe = nextWRe
                }
                base += len
            }
            len = len shl 1
        }
        if (inverse) {
            val invN = 1f / n.toFloat()
            for (i in 0 until n) {
                re[i] *= invN
                im[i] *= invN
            }
        }
    }

    /**
     * Exact arbitrary-length complex FFT via Bluestein's chirp-z transform using radix-2 size [m] >= `2*n - 1`.
     */
    internal fun fftBluestein(
        inputRe: FloatArray,
        outRe: FloatArray,
        outIm: FloatArray,
        n: Int
    ) {
        var m = 1
        while (m < 2 * n - 1) m = m shl 1
        val chirpRe = FloatArray(n)
        val chirpIm = FloatArray(n)
        for (k in 0 until n) {
            val angle = PI * ((k.toLong() * k.toLong()) % (2L * n)) / n.toDouble()
            chirpRe[k] = cos(angle).toFloat()
            chirpIm[k] = (-sin(angle)).toFloat()
        }

        val aRe = FloatArray(m)
        val aIm = FloatArray(m)
        for (k in 0 until n) {
            aRe[k] = inputRe[k] * chirpRe[k]
            aIm[k] = inputRe[k] * chirpIm[k]
        }

        val bRe = FloatArray(m)
        val bIm = FloatArray(m)
        bRe[0] = chirpRe[0]
        bIm[0] = -chirpIm[0]
        for (k in 1 until n) {
            bRe[k] = chirpRe[k]
            bIm[k] = -chirpIm[k]
            bRe[m - k] = chirpRe[k]
            bIm[m - k] = -chirpIm[k]
        }

        fftRadix2(aRe, aIm, m, inverse = false)
        fftRadix2(bRe, bIm, m, inverse = false)
        for (i in 0 until m) {
            val xr = aRe[i] * bRe[i] - aIm[i] * bIm[i]
            val xi = aRe[i] * bIm[i] + aIm[i] * bRe[i]
            aRe[i] = xr
            aIm[i] = xi
        }
        fftRadix2(aRe, aIm, m, inverse = true)

        for (k in 0 until n) {
            outRe[k] = aRe[k] * chirpRe[k] - aIm[k] * chirpIm[k]
            outIm[k] = aRe[k] * chirpIm[k] + aIm[k] * chirpRe[k]
        }
    }

    private object WhisperBluestein400 {
        const val N = WHISPER_N_FFT
        const val M = WHISPER_BLUESTEIN_M
        val chirpRe = FloatArray(N)
        val chirpIm = FloatArray(N)
        val bFftRe = FloatArray(M)
        val bFftIm = FloatArray(M)
        val hannWindow = FloatArray(N)

        init {
            for (k in 0 until N) {
                val angle = PI * ((k.toLong() * k.toLong()) % (2L * N)) / N.toDouble()
                chirpRe[k] = cos(angle).toFloat()
                chirpIm[k] = (-sin(angle)).toFloat()
                // Periodic Hann window matching torch.hann_window(400)
                hannWindow[k] = (0.5 * (1.0 - cos(2.0 * PI * k / N.toDouble()))).toFloat()
            }
            bFftRe[0] = chirpRe[0]
            bFftIm[0] = -chirpIm[0]
            for (k in 1 until N) {
                bFftRe[k] = chirpRe[k]
                bFftIm[k] = -chirpIm[k]
                bFftRe[M - k] = chirpRe[k]
                bFftIm[M - k] = -chirpIm[k]
            }
            fftRadix2(bFftRe, bFftIm, M, inverse = false)
        }
    }

    private val slaneyFilterCache = HashMap<Long, FloatArray>()

    @Synchronized
    internal fun getSlaneyMelFilterbank(nFft: Int, nMels: Int): FloatArray {
        val key = (nFft.toLong() shl 16) or nMels.toLong()
        slaneyFilterCache[key]?.let { return it }
        val built = buildSlaneyMelFilterbank(SAMPLE_RATE, nFft, nMels, 0.0, SAMPLE_RATE / 2.0)
        slaneyFilterCache[key] = built
        return built
    }

    private fun hzToMelSlaney(hz: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp // 15.0
        val logStep = ln(6.4) / 27.0
        return if (hz >= minLogHz) {
            minLogMel + ln(hz / minLogHz) / logStep
        } else {
            hz / fSp
        }
    }

    private fun melToHzSlaney(mel: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = 15.0
        val logStep = ln(6.4) / 27.0
        return if (mel >= minLogMel) {
            minLogHz * exp(logStep * (mel - minLogMel))
        } else {
            fSp * mel
        }
    }

    /**
     * Exact `librosa.filters.mel(sr, n_fft, n_mels, fmin, fmax, htk=False, norm='slaney')`
     * packed as `[nMels, nFft/2 + 1]` row-major float weights.
     */
    internal fun buildSlaneyMelFilterbank(
        sampleRate: Int,
        nFft: Int,
        nMels: Int,
        fMin: Double,
        fMax: Double
    ): FloatArray {
        val nFreqs = nFft / 2 + 1
        val weights = FloatArray(nMels * nFreqs)
        val melMin = hzToMelSlaney(fMin)
        val melMax = hzToMelSlaney(fMax)
        val mels = DoubleArray(nMels + 2) { i ->
            melMin + (melMax - melMin) * i.toDouble() / (nMels + 1).toDouble()
        }
        val melFreqs = DoubleArray(mels.size) { melToHzSlaney(mels[it]) }
        val fftFreqs = DoubleArray(nFreqs) { k ->
            k.toDouble() * (sampleRate.toDouble() / 2.0) / (nFreqs - 1).toDouble()
        }
        for (m in 0 until nMels) {
            val fLeft = melFreqs[m]
            val fCenter = melFreqs[m + 1]
            val fRight = melFreqs[m + 2]
            val lowerDenom = (fCenter - fLeft).coerceAtLeast(1e-12)
            val upperDenom = (fRight - fCenter).coerceAtLeast(1e-12)
            val enorm = 2.0 / (fRight - fLeft).coerceAtLeast(1e-12)
            val rowOffset = m * nFreqs
            for (k in 0 until nFreqs) {
                val freq = fftFreqs[k]
                val lower = (freq - fLeft) / lowerDenom
                val upper = (fRight - freq) / upperDenom
                val valW = max(0.0, min(lower, upper)) * enorm
                weights[rowOffset + k] = valW.toFloat()
            }
        }
        return weights
    }

    /**
     * Computes a `[1, melBins, 3000]` OpenAI Whisper log-mel spectrogram flattened in row-major `[mel, frame]` order.
     */
    fun computeWhisperLogMel(samples: FloatArray, melBins: Int = 128): FloatArray {
        val nFreqs = WHISPER_N_FFT / 2 + 1 // 201
        val filters = getSlaneyMelFilterbank(WHISPER_N_FFT, melBins)
        val pre = WhisperBluestein400
        val out = FloatArray(melBins * WHISPER_N_FRAMES)

        fun paddedSample(paddedIdx: Int): Float {
            val rawIdx = paddedIdx - WHISPER_PAD
            val clamped = when {
                rawIdx < 0 -> -rawIdx
                rawIdx >= WHISPER_CHUNK_SAMPLES -> 2 * (WHISPER_CHUNK_SAMPLES - 1) - rawIdx
                else -> rawIdx
            }.coerceIn(0, WHISPER_CHUNK_SAMPLES - 1)
            return if (clamped < samples.size) samples[clamped] else 0f
        }

        val aRe = FloatArray(pre.M)
        val aIm = FloatArray(pre.M)
        val mag2 = FloatArray(nFreqs)

        for (t in 0 until WHISPER_N_FRAMES) {
            val baseSample = t * HOP_LENGTH
            aRe.fill(0f)
            aIm.fill(0f)
            for (k in 0 until pre.N) {
                val wSample = paddedSample(baseSample + k) * pre.hannWindow[k]
                aRe[k] = wSample * pre.chirpRe[k]
                aIm[k] = wSample * pre.chirpIm[k]
            }
            fftRadix2(aRe, aIm, pre.M, inverse = false)
            for (i in 0 until pre.M) {
                val xr = aRe[i] * pre.bFftRe[i] - aIm[i] * pre.bFftIm[i]
                val xi = aRe[i] * pre.bFftIm[i] + aIm[i] * pre.bFftRe[i]
                aRe[i] = xr
                aIm[i] = xi
            }
            fftRadix2(aRe, aIm, pre.M, inverse = true)
            for (k in 0 until nFreqs) {
                val specRe = aRe[k] * pre.chirpRe[k] - aIm[k] * pre.chirpIm[k]
                val specIm = aRe[k] * pre.chirpIm[k] + aIm[k] * pre.chirpRe[k]
                mag2[k] = specRe * specRe + specIm * specIm
            }
            for (m in 0 until melBins) {
                val rowOff = m * nFreqs
                var energy = 0f
                for (k in 0 until nFreqs) {
                    energy += filters[rowOff + k] * mag2[k]
                }
                val clampedEnergy = if (energy < 1e-10f) 1e-10f else energy
                out[m * WHISPER_N_FRAMES + t] = log10(clampedEnergy)
            }
        }

        var maxLog = Float.NEGATIVE_INFINITY
        for (v in out) {
            if (v > maxLog) maxLog = v
        }
        val floor = maxLog - 8.0f
        for (i in out.indices) {
            val clamped = if (out[i] < floor) floor else out[i]
            out[i] = (clamped + 4.0f) / 4.0f
        }
        return out
    }

    /**
     * Computes NeMo / Parakeet V3 128-bin log-mel spectrogram for a window up to [targetFrames] frames
     * (e.g., 500 frames for 5s @ 16 kHz).
     * Returns `(features, validFrames)` with `[melBins, targetFrames]` (if `!channelsLast`) or
     * `[targetFrames, melBins]` (if `channelsLast`).
     */
    fun computeNemoLogMel(
        samples: FloatArray,
        targetFrames: Int = 500,
        channelsLast: Boolean = false
    ): Pair<FloatArray, Int> {
        val nFreqs = NEMO_N_FFT / 2 + 1 // 257
        val filters = getSlaneyMelFilterbank(NEMO_N_FFT, NEMO_MEL_BINS)
        val winPadLeft = (NEMO_N_FFT - NEMO_WIN_LENGTH) / 2 // 56
        val stftPad = NEMO_N_FFT / 2 // 256

        // Symmetric Hann window of length 400
        val hann = FloatArray(NEMO_WIN_LENGTH) { n ->
            (0.5 * (1.0 - cos(2.0 * PI * n / (NEMO_WIN_LENGTH - 1).toDouble()))).toFloat()
        }

        val validLen = samples.size.coerceAtLeast(1)
        val validFrames = ((validLen - 1) / HOP_LENGTH + 1).coerceIn(1, targetFrames)
        val preemph = FloatArray(validLen)
        if (samples.isNotEmpty()) {
            preemph[0] = samples[0]
            for (i in 1 until samples.size) {
                preemph[i] = samples[i] - NEMO_PREEMPH * samples[i - 1]
            }
        }

        val re = FloatArray(NEMO_N_FFT)
        val im = FloatArray(NEMO_N_FFT)
        val mag2 = FloatArray(nFreqs)
        val melMajor = FloatArray(NEMO_MEL_BINS * targetFrames)

        for (t in 0 until validFrames) {
            val centerOffset = t * HOP_LENGTH - stftPad
            re.fill(0f)
            im.fill(0f)
            for (n in 0 until NEMO_WIN_LENGTH) {
                val sigIdx = centerOffset + winPadLeft + n
                if (sigIdx in 0 until validLen) {
                    re[winPadLeft + n] = preemph[sigIdx] * hann[n]
                }
            }
            fftRadix2(re, im, NEMO_N_FFT, inverse = false)
            for (k in 0 until nFreqs) {
                mag2[k] = re[k] * re[k] + im[k] * im[k]
            }
            for (m in 0 until NEMO_MEL_BINS) {
                val rowOff = m * nFreqs
                var energy = 0f
                for (k in 0 until nFreqs) {
                    energy += filters[rowOff + k] * mag2[k]
                }
                melMajor[m * targetFrames + t] = ln((energy + NEMO_LOG_ZERO_GUARD).toDouble()).toFloat()
            }
        }

        // Per-feature mean/std CMVN across validFrames
        for (m in 0 until NEMO_MEL_BINS) {
            val base = m * targetFrames
            var sum = 0.0
            for (t in 0 until validFrames) {
                sum += melMajor[base + t]
            }
            val mean = sum / validFrames.toDouble()
            var varSum = 0.0
            for (t in 0 until validFrames) {
                val d = melMajor[base + t] - mean
                varSum += d * d
            }
            val denom = if (validFrames > 1) (validFrames - 1).toDouble() else 1.0
            val invStd = (1.0 / (sqrt(varSum / denom) + 1e-5)).toFloat()
            for (t in 0 until validFrames) {
                melMajor[base + t] = (melMajor[base + t] - mean.toFloat()) * invStd
            }
        }

        if (!channelsLast) {
            return melMajor to validFrames
        }

        val transposed = FloatArray(targetFrames * NEMO_MEL_BINS)
        for (t in 0 until validFrames) {
            val dstBase = t * NEMO_MEL_BINS
            for (m in 0 until NEMO_MEL_BINS) {
                transposed[dstBase + m] = melMajor[m * targetFrames + t]
            }
        }
        return transposed to validFrames
    }
}
