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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure Kotlin/JVM streaming 128-bin log-mel feature extractor matching `kaldi-native-fbank` +
 * NeMo (`normalize_type = ""`, `feature_type = "nemo_mel"`, librosa Slaney mel filterbank).
 *
 * Runs strictly on CPU with zero native dependencies or global state:
 * - Sample rate: `16,000 Hz` (float PCM in `[-1.0, 1.0]`)
 * - Frame length: `400` samples (`25 ms`), Frame shift: `160` samples (`10 ms`)
 * - FFT size: `512` (`257` power-spectrum bins `0..256`), `128` Slaney area-normalized mel filters `[0, 8000] Hz`
 * - Window: periodic Hann, `snipEdges = false` (center-padded with reflection), `removeDcOffset = false`, `dither = 0`
 * - Pre-emphasis: `0.97f` applied prior to windowing
 * - Log compression: `ln(energy + 2^-24)` (`LOG_ZERO_GUARD = Math.ulp(1.0f) * 0.5f = 5.9604645e-8f`)
 */
class NemotronFbankExtractor {

    companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_LENGTH = 400
        const val FRAME_SHIFT = 160
        const val FFT_SIZE = 512
        const val NUM_FFT_BINS = FFT_SIZE / 2 + 1 // 257
        const val NUM_MEL_BINS = 128
        const val LOW_FREQ = 0.0
        const val HIGH_FREQ = 8_000.0
        const val PREEMPH_COEFF = 0.97f

        /** NeMo additive log guard `2^-24` (`FLT_EPSILON / 2`), matching `export_onnx.py` & `kaldi-native-fbank`. */
        val LOG_ZERO_GUARD: Float = Math.ulp(1.0f) * 0.5f

        private const val F_SP = 200.0 / 3.0
        private const val MIN_LOG_HZ = 1_000.0
        private const val MIN_LOG_MEL = MIN_LOG_HZ / F_SP // 15.0
        private val LOGSTEP = ln(6.4) / 27.0
        private const val HALF_WINDOW_OFFSET = (FRAME_LENGTH - FRAME_SHIFT) / 2L // 120L

        private const val INITIAL_PCM_CAPACITY = 8_192
        private const val COMPACT_THRESHOLD_SAMPLES = 4_096
        private const val MIN_TAIL_RETAIN_SAMPLES = 512

        internal fun hzToMel(hz: Double): Double {
            return if (hz >= MIN_LOG_HZ) {
                MIN_LOG_MEL + ln(hz / MIN_LOG_HZ) / LOGSTEP
            } else {
                hz / F_SP
            }
        }

        internal fun melToHz(mel: Double): Double {
            return if (mel >= MIN_LOG_MEL) {
                MIN_LOG_HZ * exp(LOGSTEP * (mel - MIN_LOG_MEL))
            } else {
                F_SP * mel
            }
        }

        internal fun firstSampleOfFrame(frameIndex: Long): Long {
            return FRAME_SHIFT.toLong() * frameIndex - HALF_WINDOW_OFFSET
        }

        internal fun numFrames(totalSamples: Long, flush: Boolean): Long {
            if (totalSamples <= 0L) return 0L
            var n = (totalSamples + (FRAME_SHIFT / 2L)) / FRAME_SHIFT.toLong()
            if (!flush) {
                while (n > 0L && firstSampleOfFrame(n - 1L) + FRAME_LENGTH > totalSamples) {
                    n--
                }
            }
            return n.coerceAtLeast(0L)
        }

        internal fun reflectSampleIndex(index: Long, totalSamples: Long): Long {
            if (totalSamples <= 1L) return 0L
            if (index in 0L until totalSamples) return index
            val period = 2L * totalSamples
            var m = index % period
            if (m < 0L) m += period
            return if (m < totalSamples) m else period - 1L - m
        }

        private class MelBand(
            val startBin: Int,
            val weights: FloatArray
        )

        private val hannWindow: FloatArray = FloatArray(FRAME_LENGTH) { i ->
            (0.5 - 0.5 * cos(2.0 * PI * i.toDouble() / FRAME_LENGTH.toDouble())).toFloat()
        }

        private val melBands: Array<MelBand> = buildSlaneyMelFilterbank()

        private val fftBitRev: IntArray = IntArray(FFT_SIZE).apply {
            val bits = Integer.numberOfTrailingZeros(FFT_SIZE)
            for (i in 0 until FFT_SIZE) {
                var rev = 0
                var x = i
                for (b in 0 until bits) {
                    rev = (rev shl 1) or (x and 1)
                    x = x shr 1
                }
                this[i] = rev
            }
        }

        private val fftCosTable: FloatArray = FloatArray(FFT_SIZE / 2) { k ->
            cos(-2.0 * PI * k.toDouble() / FFT_SIZE.toDouble()).toFloat()
        }

        private val fftSinTable: FloatArray = FloatArray(FFT_SIZE / 2) { k ->
            sin(-2.0 * PI * k.toDouble() / FFT_SIZE.toDouble()).toFloat()
        }

        private fun buildSlaneyMelFilterbank(): Array<MelBand> {
            val lowMel = hzToMel(LOW_FREQ)
            val highMel = hzToMel(HIGH_FREQ)
            val melPoints = DoubleArray(NUM_MEL_BINS + 2) { idx ->
                lowMel + (highMel - lowMel) * (idx.toDouble() / (NUM_MEL_BINS + 1).toDouble())
            }
            val hzPoints = DoubleArray(NUM_MEL_BINS + 2) { idx ->
                melToHz(melPoints[idx])
            }
            val fftFreqStep = SAMPLE_RATE.toDouble() / FFT_SIZE.toDouble()

            return Array(NUM_MEL_BINS) { m ->
                val leftHz = hzPoints[m]
                val centerHz = hzPoints[m + 1]
                val rightHz = hzPoints[m + 2]
                val enorm = 2.0 / max(1e-12, rightHz - leftHz)
                val invLeftWidth = 1.0 / max(1e-12, centerHz - leftHz)
                val invRightWidth = 1.0 / max(1e-12, rightHz - centerHz)

                var firstNonZero = -1
                var lastNonZero = -1
                val rawWeights = FloatArray(NUM_FFT_BINS)
                for (bin in 0 until NUM_FFT_BINS) {
                    val freq = bin * fftFreqStep
                    val lowerSlope = (freq - leftHz) * invLeftWidth
                    val upperSlope = (rightHz - freq) * invRightWidth
                    val w = min(lowerSlope, upperSlope)
                    if (w > 0.0) {
                        val normalized = (w * enorm).toFloat()
                        rawWeights[bin] = normalized
                        if (firstNonZero < 0) firstNonZero = bin
                        lastNonZero = bin
                    }
                }
                if (firstNonZero < 0) {
                    MelBand(startBin = 0, weights = FloatArray(0))
                } else {
                    val compact = FloatArray(lastNonZero - firstNonZero + 1)
                    System.arraycopy(rawWeights, firstNonZero, compact, 0, compact.size)
                    MelBand(startBin = firstNonZero, weights = compact)
                }
            }
        }
    }

    private var pcmBuffer = FloatArray(INITIAL_PCM_CAPACITY)
    private var waveformOffset: Long = 0L
    private var pcmSize: Int = 0
    private var numComputedFrames: Long = 0L

    var isInputFinished: Boolean = false
        private set

    private val readyFrames = ArrayDeque<FloatArray>()

    // Scratch arrays reused across every 10ms frame to eliminate hot-loop allocations
    private val frameScratch = FloatArray(FRAME_LENGTH)
    private val fftRe = FloatArray(FFT_SIZE)
    private val fftIm = FloatArray(FFT_SIZE)
    private val powerSpectrum = FloatArray(NUM_FFT_BINS)

    val numFramesReady: Int
        get() = readyFrames.size

    val totalSamplesAccepted: Long
        get() = waveformOffset + pcmSize.toLong()

    fun reset() {
        waveformOffset = 0L
        pcmSize = 0
        numComputedFrames = 0L
        isInputFinished = false
        readyFrames.clear()
        if (pcmBuffer.size > INITIAL_PCM_CAPACITY * 4) {
            pcmBuffer = FloatArray(INITIAL_PCM_CAPACITY)
        }
    }

    fun acceptWaveform(samples: FloatArray, offset: Int = 0, length: Int = samples.size) {
        if (length <= 0 || offset < 0 || offset + length > samples.size || isInputFinished) {
            return
        }
        val required = pcmSize + length
        if (required > pcmBuffer.size) {
            val newCapacity = maxOf(required, pcmBuffer.size * 2)
            pcmBuffer = pcmBuffer.copyOf(newCapacity)
        }
        System.arraycopy(samples, offset, pcmBuffer, pcmSize, length)
        pcmSize += length

        computeNewlyAvailableFrames()
        compactConsumedPcm()
    }

    fun inputFinished() {
        if (isInputFinished) return
        isInputFinished = true
        computeNewlyAvailableFrames()
    }

    /**
     * Copies the leading [windowSize] frames into [outTransposed] laid out row-major as
     * `[1, 128, windowSize]` (i.e. `outTransposed[mel * windowSize + t]`), matching
     * `encoder.int8.onnx`'s `audio_signal` tensor.
     */
    fun copyWindowTransposed(windowSize: Int, outTransposed: FloatArray) {
        require(readyFrames.size >= windowSize) {
            "Insufficient frames ready: ${readyFrames.size} < $windowSize"
        }
        require(outTransposed.size >= NUM_MEL_BINS * windowSize) {
            "Output buffer too small: ${outTransposed.size} < ${NUM_MEL_BINS * windowSize}"
        }
        for (t in 0 until windowSize) {
            val frame = readyFrames[t]
            var dest = t
            for (mel in 0 until NUM_MEL_BINS) {
                outTransposed[dest] = frame[mel]
                dest += windowSize
            }
        }
    }

    fun popFrames(count: Int) {
        val toPop = min(count, readyFrames.size)
        repeat(toPop) {
            readyFrames.removeFirst()
        }
    }

    private fun computeNewlyAvailableFrames() {
        val total = totalSamplesAccepted
        val targetFrames = numFrames(total, flush = isInputFinished)
        while (numComputedFrames < targetFrames) {
            readyFrames.addLast(computeSingleFrame(numComputedFrames, total))
            numComputedFrames++
        }
    }

    private fun computeSingleFrame(frameIndex: Long, totalSamples: Long): FloatArray {
        val frameStartGlobal = firstSampleOfFrame(frameIndex)
        for (i in 0 until FRAME_LENGTH) {
            val gIdx = reflectSampleIndex(frameStartGlobal + i.toLong(), totalSamples)
            val localIdx = (gIdx - waveformOffset).toInt().coerceIn(0, pcmSize - 1)
            frameScratch[i] = pcmBuffer[localIdx]
        }

        // Pre-emphasis in-place backward before windowing (matches kaldi-native-fbank ProcessWindow)
        for (i in FRAME_LENGTH - 1 downTo 1) {
            frameScratch[i] -= PREEMPH_COEFF * frameScratch[i - 1]
        }
        frameScratch[0] -= PREEMPH_COEFF * frameScratch[0]

        // Apply periodic Hann window + zero-pad to 512 + bit-reversed input permutation
        fftIm.fill(0f)
        for (i in 0 until FFT_SIZE) {
            val v = if (i < FRAME_LENGTH) frameScratch[i] * hannWindow[i] else 0f
            fftRe[fftBitRev[i]] = v
        }

        // Iterative radix-2 Cooley-Tukey 512-point FFT
        var halfSize = 1
        while (halfSize < FFT_SIZE) {
            val step = halfSize shl 1
            val twiddleStep = FFT_SIZE / step
            var base = 0
            while (base < FFT_SIZE) {
                var twIdx = 0
                for (k in 0 until halfSize) {
                    val even = base + k
                    val odd = even + halfSize
                    val c = fftCosTable[twIdx]
                    val s = fftSinTable[twIdx]
                    val oRe = fftRe[odd]
                    val oIm = fftIm[odd]
                    val tRe = oRe * c - oIm * s
                    val tIm = oRe * s + oIm * c
                    val eRe = fftRe[even]
                    val eIm = fftIm[even]
                    fftRe[even] = eRe + tRe
                    fftIm[even] = eIm + tIm
                    fftRe[odd] = eRe - tRe
                    fftIm[odd] = eIm - tIm
                    twIdx += twiddleStep
                }
                base += step
            }
            halfSize = step
        }

        for (bin in 0 until NUM_FFT_BINS) {
            val re = fftRe[bin]
            val im = fftIm[bin]
            powerSpectrum[bin] = re * re + im * im
        }

        val melOut = FloatArray(NUM_MEL_BINS)
        for (m in 0 until NUM_MEL_BINS) {
            val band = melBands[m]
            val weights = band.weights
            val start = band.startBin
            var energy = 0f
            for (k in weights.indices) {
                energy += powerSpectrum[start + k] * weights[k]
            }
            melOut[m] = ln(max(0f, energy) + LOG_ZERO_GUARD)
        }
        return melOut
    }

    private fun compactConsumedPcm() {
        val total = totalSamplesAccepted
        if (total <= MIN_TAIL_RETAIN_SAMPLES.toLong() + COMPACT_THRESHOLD_SAMPLES.toLong()) {
            return
        }
        // Keep enough left history for both next frame start and worst-case trailing reflection
        val nextFrameStart = firstSampleOfFrame(numComputedFrames)
        val safeCutGlobal = min(nextFrameStart, total - MIN_TAIL_RETAIN_SAMPLES.toLong())
        val dropLocal = (safeCutGlobal - waveformOffset).toInt()
        if (dropLocal < COMPACT_THRESHOLD_SAMPLES) {
            return
        }
        val remaining = pcmSize - dropLocal
        if (remaining > 0) {
            System.arraycopy(pcmBuffer, dropLocal, pcmBuffer, 0, remaining)
        }
        pcmSize = remaining
        waveformOffset += dropLocal.toLong()
    }
}
