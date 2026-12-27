package com.voicebubble.openflow.core.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.SystemClock
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.core.speech.CutKind
import com.voicebubble.openflow.core.speech.findStreamingCut
import com.voicebubble.openflow.settings.DictationChunkSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.sqrt

class AudioRecordingController {
    companion object {
        private const val SAMPLE_RATE = 16000
        // 40 ms read blocks (640 samples) keep pcmBuffer fresh without large blocking-read latency
        private const val READ_CHUNK_SHORTS = 640
        // 165 ms post-tap grace window captures both Android AudioFlinger/HAL mic latency (~90–130 ms) and any
        // final syllable still in flight when the user taps Stop mid-word; 95 ms flushes HAL buffers when speech
        // ended within the last 450 ms; 0 ms when the user already paused >= 450 ms before tapping Stop.
        private const val POST_STOP_TAIL_GRACE_MS = 165L
        private const val POST_STOP_HAL_FLUSH_MS = 95L
        private const val TRAILING_SILENCE_CHECK_SAMPLES = 2_560 // 160 ms @ 16 kHz
        private const val TRAILING_SPEECH_RMS_THRESHOLD = 0.0035f
        private const val RECENT_SPEECH_WINDOW_SAMPLES = 7_200 // 450 ms @ 16 kHz
        private const val RECENT_SPEECH_RMS_THRESHOLD = 0.0030f
        // Initial capacity: 15 seconds (240,000 floats = ~960 KB) — avoids repeated small allocations
        private const val INITIAL_CAPACITY_SAMPLES = SAMPLE_RATE * 15
        // Hard safety ceiling: 30 minutes at 16 kHz (28,800,000 floats, dynamically bounded by JVM heap headroom)
        private const val MAX_RECORDING_SAMPLES = SAMPLE_RATE * 1_800

        /**
         * Returns `true` if the trailing [windowSamples] of [samples] (up to [size]) still contain
         * active speech energy (`RMS >= threshold`), indicating we should wait [POST_STOP_TAIL_GRACE_MS]
         * before stopping `AudioRecord`. Returns `false` if the user already paused before tapping Stop.
         */
        internal fun hasTrailingSpeechEnergy(
            samples: FloatArray?,
            size: Int,
            windowSamples: Int = TRAILING_SILENCE_CHECK_SAMPLES,
            threshold: Float = TRAILING_SPEECH_RMS_THRESHOLD
        ): Boolean {
            if (samples == null || size <= 0) return false
            val validSize = min(size, samples.size)
            val start = (validSize - windowSamples).coerceAtLeast(0)
            val count = validSize - start
            if (count <= 0) return false
            var sumSq = 0.0
            for (i in start until validSize) {
                val v = samples[i].toDouble()
                sumSq += v * v
            }
            val rms = sqrt(sumSq / count).toFloat()
            return rms >= threshold
        }

        /**
         * Computes the post-tap flush delay in milliseconds before calling `AudioRecord.stop()`:
         * - `165 ms` when the trailing `160 ms` still contains active speech energy (mid-word Stop tap).
         * - `95 ms` when speech occurred within the last `450 ms` (or clip `< 450 ms`) so final syllables
         *   still traversing Android's AudioFlinger/DSP HAL pipeline reach `AudioRecord.read()` even if the
         *   last `160 ms` sat inside a stop-consonant closure (`/p/`, `/t/`, `/k/`).
         * - `0 ms` when the trailing `450 ms` is already completely silent.
         */
        internal fun computeStopFlushGraceMs(samples: FloatArray?, size: Int): Long {
            if (samples == null || size <= 0) return 0L
            if (hasTrailingSpeechEnergy(samples, size)) {
                return POST_STOP_TAIL_GRACE_MS
            }
            val validSize = min(size, samples.size)
            if (validSize < RECENT_SPEECH_WINDOW_SAMPLES ||
                hasTrailingSpeechEnergy(
                    samples = samples,
                    size = validSize,
                    windowSamples = RECENT_SPEECH_WINDOW_SAMPLES,
                    threshold = RECENT_SPEECH_RMS_THRESHOLD
                )
            ) {
                return POST_STOP_HAL_FLUSH_MS
            }
            return 0L
        }
    }

    private val channelConfig = AudioFormat.CHANNEL_IN_MONO
    private val audioFormat = AudioFormat.ENCODING_PCM_16BIT

    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private var recordingJob: Job? = null

    private val bufferLock = Any()
    private var pcmBuffer: FloatArray? = null
    @Volatile
    private var pcmSize: Int = 0
    private var streamBaseSampleOffset: Long = 0L
    private var lastPendingNominalCutSample: Long? = null
    private var lastPendingCutKind: CutKind? = null
    @Volatile
    private var lastTrailingSpeechElapsedMs: Long = 0L
    @Volatile
    private var lastRecentSpeechElapsedMs: Long = 0L

    /**
     * Lock-free snapshot of the number of unread PCM samples currently buffered in [pcmBuffer].
     * Used by [com.voicebubble.openflow.core.speech.StreamingDictationSession] to sleep until enough
     * audio has accumulated to form a valid chunk without waking a background thread every 150 ms.
     */
    fun bufferedSampleCount(): Int = pcmSize

    /**
     * Atomically drains all currently buffered PCM samples for continuous live ASR streaming
     * while advancing [streamBaseSampleOffset] so [stopRecordingDetailed] returns only the unread tail.
     */
    fun drainLivePcmSamples(): FloatArray? {
        synchronized(bufferLock) {
            val buf = pcmBuffer ?: return null
            val size = pcmSize
            if (size <= 0) return null
            val drained = try {
                buf.copyOf(size)
            } catch (_: OutOfMemoryError) {
                return null
            }
            streamBaseSampleOffset += size.toLong()
            pcmSize = 0
            return drained
        }
    }

    /**
     * Non-destructively copies up to [maxSamples] leading samples from the live capture buffer without
     * advancing or modifying [pcmBuffer]. Used to run early `Ear` spoken-language identification while
     * the user is still speaking their first sentence before any pause cut occurs.
     */
    fun peekLeadingSamples(maxSamples: Int): FloatArray? {
        if (maxSamples <= 0) return null
        synchronized(bufferLock) {
            val buf = pcmBuffer ?: return null
            val copyLen = min(pcmSize, min(maxSamples, buf.size))
            if (copyLen <= 0) return null
            if (jvmFreeHeadroomBytes() < copyLen.toLong() * 4L + (12L * 1024L * 1024L)) {
                return null
            }
            return try {
                buf.copyOfRange(0, copyLen)
            } catch (_: OutOfMemoryError) {
                null
            }
        }
    }

    private val _rmsLevel = MutableStateFlow(0.0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    @Volatile
    var isRecording: Boolean = false
        private set

    private val controllerMutex = Mutex()

    suspend fun release() = withContext(Dispatchers.IO) {
        controllerMutex.withLock {
            releaseNow()
        }
    }

    fun releaseNow() {
        isRecording = false
        recordingJob?.cancel()
        recordingJob = null
        try {
            if (audioRecord?.state == AudioRecord.STATE_INITIALIZED &&
                audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING
            ) {
                audioRecord?.stop()
            }
        } catch (_: Throwable) {
        }
        synchronized(bufferLock) {
            pcmBuffer = null
            pcmSize = 0
            streamBaseSampleOffset = 0L
            lastPendingNominalCutSample = null
            lastPendingCutKind = null
            lastTrailingSpeechElapsedMs = 0L
            lastRecentSpeechElapsedMs = 0L
        }
        releaseInternal()
    }

    @SuppressLint("MissingPermission")
    suspend fun startRecording(
        coroutineScope: CoroutineScope,
        onCaptureError: ((String) -> Unit)? = null
    ): Boolean = withContext(Dispatchers.IO) {
        controllerMutex.withLock {
            isRecording = false
            try {
                if (audioRecord?.state == AudioRecord.STATE_INITIALIZED &&
                    audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING
                ) {
                    audioRecord?.stop()
                }
            } catch (e: IllegalStateException) {
                e.printStackTrace()
            }
            recordingJob?.cancelAndJoin()
            recordingJob = null
            releaseInternal()

            val minBufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, channelConfig, audioFormat)
            val bufferSize = if (minBufferSize > 0) maxOf(minBufferSize * 3, 16384) else 16384

            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    channelConfig,
                    audioFormat,
                    bufferSize
                )
            } catch (t: Throwable) {
                DebugLogManager.logWarning("AudioRecordingController", "Failed to create AudioRecord: ${t.message}", t)
                return@withLock false
            }

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                DebugLogManager.logWarning("AudioRecordingController", "AudioRecord failed to initialize (state=${record.state})")
                try {
                    record.release()
                } catch (_: Throwable) {
                }
                return@withLock false
            }

            audioRecord = record
            val bufferAllocated = synchronized(bufferLock) {
                pcmSize = 0
                streamBaseSampleOffset = 0L
                lastPendingNominalCutSample = null
                lastPendingCutKind = null
                lastTrailingSpeechElapsedMs = 0L
                lastRecentSpeechElapsedMs = 0L
                pcmBuffer = try {
                    FloatArray(INITIAL_CAPACITY_SAMPLES)
                } catch (_: OutOfMemoryError) {
                    System.gc()
                    try {
                        FloatArray(SAMPLE_RATE * 5)
                    } catch (_: OutOfMemoryError) {
                        null
                    }
                }
                pcmBuffer != null
            }
            if (!bufferAllocated) {
                DebugLogManager.logWarning("AudioRecordingController", "Insufficient JVM heap to allocate PCM recording buffer")
                releaseInternal()
                return@withLock false
            }

            try {
                if (NoiseSuppressor.isAvailable()) {
                    noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)
                    noiseSuppressor?.enabled = true
                }
                if (AutomaticGainControl.isAvailable()) {
                    agc = AutomaticGainControl.create(record.audioSessionId)
                    agc?.enabled = true
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            try {
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    DebugLogManager.logWarning("AudioRecordingController", "AudioRecord did not enter RECORDSTATE_RECORDING")
                    synchronized(bufferLock) {
                        pcmBuffer = null
                        pcmSize = 0
                        streamBaseSampleOffset = 0L
                        lastPendingNominalCutSample = null
                        lastPendingCutKind = null
                    }
                    releaseInternal()
                    return@withLock false
                }
            } catch (e: Exception) {
                e.printStackTrace()
                synchronized(bufferLock) {
                    pcmBuffer = null
                    pcmSize = 0
                    streamBaseSampleOffset = 0L
                    lastPendingNominalCutSample = null
                    lastPendingCutKind = null
                }
                releaseInternal()
                return@withLock false
            }

            isRecording = true
            recordingJob = coroutineScope.launch(Dispatchers.IO) {
                val shortBuffer = ShortArray(READ_CHUNK_SHORTS)

                while (isActive && isRecording && audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    val readCount = audioRecord?.read(shortBuffer, 0, shortBuffer.size) ?: 0
                    if (readCount < 0) {
                        // ERROR_DEAD_OBJECT / ERROR_INVALID_OPERATION / ERROR_BAD_VALUE: the record object is no
                        // longer usable (e.g. mic taken over by another app). Bail out instead of busy-spinning
                        // a CPU core on a permanently failing read().
                        val wasActivelyRecording = isRecording
                        isRecording = false
                        _rmsLevel.value = 0f
                        if (wasActivelyRecording && isActive) {
                            val errorMsg = "AudioRecord.read() failed with code $readCount; ending capture loop"
                            DebugLogManager.logWarning("AudioRecordingController", errorMsg)
                            try {
                                onCaptureError?.invoke(errorMsg)
                            } catch (_: Throwable) {
                            }
                        }
                        break
                    }
                    if (readCount > 0) {
                        val sumSquares = appendSamplesToBuffer(shortBuffer, readCount)
                        val rms = sqrt(sumSquares / readCount).toFloat()
                        _rmsLevel.value = (rms * 5.0f).coerceIn(0.0f, 1.0f)
                    }
                }
            }
            true
        }
    }

    private fun jvmFreeHeadroomBytes(): Long {
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        return (rt.maxMemory() - used).coerceAtLeast(0L)
    }

    private fun appendSamplesToBuffer(shortBuffer: ShortArray, readCount: Int): Double {
        var sumSquares = 0.0
        var rmsSampleCount = 0
        synchronized(bufferLock) {
            val currentBuf = pcmBuffer ?: FloatArray(INITIAL_CAPACITY_SAMPLES).also { pcmBuffer = it }
            val availableSpace = MAX_RECORDING_SAMPLES - pcmSize
            val toCopy = min(readCount, availableSpace)
            if (toCopy > 0) {
                val requiredSize = pcmSize + toCopy
                val targetBuf = if (requiredSize > currentBuf.size) {
                    // Grow by +20s initially (+60s past 2 min) up to MAX_RECORDING_SAMPLES, checking JVM heap headroom first to avoid 2x copyOf OOM spikes
                    val growStepSamples = if (currentBuf.size >= SAMPLE_RATE * 120) SAMPLE_RATE * 60 else SAMPLE_RATE * 20
                    val desiredCapacity = min(
                        MAX_RECORDING_SAMPLES,
                        maxOf(requiredSize, currentBuf.size + growStepSamples)
                    )
                    val freeBytes = jvmFreeHeadroomBytes()
                    val neededBytes = desiredCapacity.toLong() * 4L + (20L * 1024L * 1024L)
                    val safeCapacity = if (freeBytes >= neededBytes) {
                        desiredCapacity
                    } else if (freeBytes >= requiredSize.toLong() * 4L + (12L * 1024L * 1024L)) {
                        min(MAX_RECORDING_SAMPLES, maxOf(requiredSize, currentBuf.size + (SAMPLE_RATE * 5)))
                    } else {
                        -1
                    }

                    if (safeCapacity > currentBuf.size) {
                        try {
                            currentBuf.copyOf(safeCapacity).also { pcmBuffer = it }
                        } catch (_: OutOfMemoryError) {
                            DebugLogManager.logWarning(
                                "AudioRecordingController",
                                "JVM heap full while growing audio buffer at $pcmSize samples; capping recording buffer"
                            )
                            currentBuf
                        }
                    } else {
                        DebugLogManager.logWarning(
                            "AudioRecordingController",
                            "Low JVM heap headroom (${freeBytes / (1024L * 1024L)} MB) at $pcmSize samples; capping recording buffer before OOM"
                        )
                        currentBuf
                    }
                } else {
                    currentBuf
                }

                val actualCopy = min(toCopy, targetBuf.size - pcmSize)
                for (i in 0 until actualCopy) {
                    val normalized = shortBuffer[i] / 32768.0f
                    sumSquares += normalized * normalized
                    targetBuf[pcmSize + i] = normalized
                }
                pcmSize += actualCopy
                rmsSampleCount = actualCopy
            } else {
                for (i in 0 until readCount) {
                    val normalized = shortBuffer[i] / 32768.0f
                    sumSquares += normalized * normalized
                }
                rmsSampleCount = readCount
            }
        }
        if (rmsSampleCount > 0) {
            val blockRms = sqrt(sumSquares / rmsSampleCount).toFloat()
            val nowMs = SystemClock.elapsedRealtime()
            if (blockRms >= TRAILING_SPEECH_RMS_THRESHOLD) {
                lastTrailingSpeechElapsedMs = nowMs
            }
            if (blockRms >= RECENT_SPEECH_RMS_THRESHOLD) {
                lastRecentSpeechElapsedMs = nowMs
            }
        }
        return sumSquares
    }

    /**
     * Live "transcribe while recording" support: asks the pause detector whether the audio captured so far
     * contains a finished chunk (see [findStreamingCut]) and returns both the PCM slice and its exact
     * global session sample coordinates (`[startSampleInSession, endSampleInSession)`) for timestamp-aligned
     * overlap merging.
     */
    fun extractStreamingChunkDetailed(config: DictationChunkSettings): ExtractedStreamingChunk? {
        synchronized(bufferLock) {
            val buf = pcmBuffer ?: return null
            val size = pcmSize
            val cut = findStreamingCut(buf, size, config) ?: return null
            val index = cut.index.coerceIn(0, size)
            if (index <= 0) return null
            val resumeAt = cut.resumeIndex.coerceIn(1, index)
            val chunkStartSample = streamBaseSampleOffset
            val chunkEndSample = chunkStartSample + index.toLong()
            val prevNominalCut = lastPendingNominalCutSample
            val prevCutKind = lastPendingCutKind
            val nominalCutAtEnd = chunkStartSample + cut.nominalSplitSample.coerceIn(0, index).toLong()

            val chunk = if (cut.hasSpeech) {
                if (jvmFreeHeadroomBytes() < index.toLong() * 4L + (12L * 1024L * 1024L)) {
                    // Leave audio in the single contiguous live buffer until JVM heap headroom recovers
                    return null
                }
                try {
                    buf.copyOfRange(0, index)
                } catch (_: OutOfMemoryError) {
                    // Leave the audio in the live buffer; the tail/offline chunker still handles it at stop
                    return null
                }
            } else {
                null
            }

            val droppedOffsetStart = streamBaseSampleOffset
            streamBaseSampleOffset += resumeAt.toLong()
            if (chunk != null) {
                lastPendingNominalCutSample = nominalCutAtEnd
                lastPendingCutKind = cut.cutKind
            } else {
                // Prevent stale VALLEY_OVERLAP / nominal-cut metadata from an earlier chunk from
                // bridging across a dead-air SILENCE_DISCARD gap onto the next spoken chunk.
                lastPendingNominalCutSample = null
                lastPendingCutKind = null
                DebugLogManager.logInfo(
                    "AudioRecordingController",
                    "Discarded ${resumeAt * 1000L / SAMPLE_RATE} ms of dead air from live buffer (offset=$droppedOffsetStart)"
                )
            }

            val remaining = size - resumeAt
            // If an earlier long stretch grew pcmBuffer well past INITIAL_CAPACITY_SAMPLES, compact back down once drained
            if (buf.size > INITIAL_CAPACITY_SAMPLES * 2 &&
                remaining <= INITIAL_CAPACITY_SAMPLES / 2 &&
                jvmFreeHeadroomBytes() >= INITIAL_CAPACITY_SAMPLES.toLong() * 4L + (16L * 1024L * 1024L)
            ) {
                try {
                    val compacted = FloatArray(INITIAL_CAPACITY_SAMPLES)
                    if (remaining > 0) {
                        System.arraycopy(buf, resumeAt, compacted, 0, remaining)
                    }
                    pcmBuffer = compacted
                    pcmSize = remaining
                    return chunk?.let {
                        ExtractedStreamingChunk(
                            samples = it,
                            startSampleInSession = chunkStartSample,
                            endSampleInSession = chunkEndSample,
                            nominalCutSampleAfterPrev = prevNominalCut,
                            cutKindAfterPrev = prevCutKind,
                            cutKindAtEnd = cut.cutKind,
                            nominalCutSampleAtEnd = nominalCutAtEnd
                        )
                    }
                } catch (_: OutOfMemoryError) {
                }
            }
            System.arraycopy(buf, resumeAt, buf, 0, remaining)
            pcmSize = remaining
            return chunk?.let {
                ExtractedStreamingChunk(
                    samples = it,
                    startSampleInSession = chunkStartSample,
                    endSampleInSession = chunkEndSample,
                    nominalCutSampleAfterPrev = prevNominalCut,
                    cutKindAfterPrev = prevCutKind,
                    cutKindAtEnd = cut.cutKind,
                    nominalCutSampleAtEnd = nominalCutAtEnd
                )
            }
        }
    }

    fun extractStreamingChunk(config: DictationChunkSettings): FloatArray? =
        extractStreamingChunkDetailed(config)?.samples

    internal fun seedLiveBufferForTesting(
        samples: FloatArray,
        prevNominalCutSample: Long? = null,
        prevCutKind: CutKind? = null
    ) {
        synchronized(bufferLock) {
            pcmBuffer = samples.copyOf()
            pcmSize = samples.size
            streamBaseSampleOffset = 0L
            lastPendingNominalCutSample = prevNominalCutSample
            lastPendingCutKind = prevCutKind
        }
    }

    internal fun pendingCutKindForTesting(): CutKind? =
        synchronized(bufferLock) { lastPendingCutKind }

    internal fun pendingNominalCutSampleForTesting(): Long? =
        synchronized(bufferLock) { lastPendingNominalCutSample }

    suspend fun stopRecording(): FloatArray = stopRecordingDetailed().samples

    suspend fun stopRecordingDetailed(): StoppedRecordingTail = withContext(Dispatchers.IO) {
        controllerMutex.withLock {
            isRecording = false
            val activeRecord = audioRecord
            if (activeRecord?.state == AudioRecord.STATE_INITIALIZED &&
                activeRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING
            ) {
                val graceMs = synchronized(bufferLock) {
                    val bufferGrace = computeStopFlushGraceMs(pcmBuffer, pcmSize)
                    if (streamBaseSampleOffset > 0L) {
                        val nowMs = SystemClock.elapsedRealtime()
                        val totalCaptured = streamBaseSampleOffset + pcmSize.toLong()
                        val trackedGrace = when {
                            lastTrailingSpeechElapsedMs > 0L && nowMs - lastTrailingSpeechElapsedMs <= POST_STOP_TAIL_GRACE_MS ->
                                POST_STOP_TAIL_GRACE_MS
                            totalCaptured < RECENT_SPEECH_WINDOW_SAMPLES ->
                                POST_STOP_HAL_FLUSH_MS
                            lastRecentSpeechElapsedMs > 0L && nowMs - lastRecentSpeechElapsedMs <= 450L ->
                                POST_STOP_HAL_FLUSH_MS
                            else -> 0L
                        }
                        maxOf(bufferGrace, trackedGrace)
                    } else {
                        bufferGrace
                    }
                }
                if (graceMs > 0L) {
                    delay(graceMs)
                }
                try {
                    activeRecord.stop()
                } catch (e: IllegalStateException) {
                    e.printStackTrace()
                }
            }

            recordingJob?.cancelAndJoin()
            recordingJob = null

            // Drain any remaining unread frames still sitting in AudioRecord's hardware buffer after stop()
            if (activeRecord?.state == AudioRecord.STATE_INITIALIZED) {
                try {
                    val drainBuf = ShortArray(READ_CHUNK_SHORTS)
                    var drainLoops = 0
                    while (drainLoops < 32) {
                        val drained = activeRecord.read(drainBuf, 0, drainBuf.size, AudioRecord.READ_NON_BLOCKING)
                        if (drained <= 0) break
                        appendSamplesToBuffer(drainBuf, drained)
                        drainLoops++
                    }
                } catch (_: Throwable) {
                }
            }

            releaseInternal()
            _rmsLevel.value = 0.0f

            synchronized(bufferLock) {
                val buf = pcmBuffer
                val size = pcmSize
                val tailStart = streamBaseSampleOffset
                val prevNominal = lastPendingNominalCutSample
                val prevKind = lastPendingCutKind
                pcmBuffer = null
                pcmSize = 0
                streamBaseSampleOffset = 0L
                lastPendingNominalCutSample = null
                lastPendingCutKind = null
                lastTrailingSpeechElapsedMs = 0L
                lastRecentSpeechElapsedMs = 0L
                val tailSamples = if (buf == null || size <= 0) {
                    FloatArray(0)
                } else if (size == buf.size) {
                    buf
                } else {
                    try {
                        buf.copyOf(size)
                    } catch (_: OutOfMemoryError) {
                        // Under extreme JVM heap pressure, return the existing buffer directly
                        buf
                    }
                }
                StoppedRecordingTail(
                    samples = tailSamples,
                    startSampleInSession = tailStart,
                    endSampleInSession = tailStart + tailSamples.size.toLong(),
                    nominalCutSampleAfterPrev = prevNominal,
                    cutKindAfterPrev = prevKind
                )
            }
        }
    }

    private fun releaseInternal() {
        try {
            audioRecord?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        try {
            noiseSuppressor?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        noiseSuppressor = null
        try {
            agc?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        agc = null
        audioRecord = null
    }
}

/**
 * Live audio chunk extracted while recording, tagged with exact global session sample coordinates
 * (`[startSampleInSession, endSampleInSession)`) and cut metadata so [com.voicebubble.openflow.core.speech.SmartPipeline]
 * and [com.voicebubble.openflow.core.speech.StreamingDictationSession] can project `Voz` word timestamps
 * into global dictation time for zero-drop, zero-duplicate overlap merging.
 */
data class ExtractedStreamingChunk(
    val samples: FloatArray,
    val startSampleInSession: Long,
    val endSampleInSession: Long,
    val nominalCutSampleAfterPrev: Long?,
    val cutKindAfterPrev: CutKind?,
    val cutKindAtEnd: CutKind,
    val nominalCutSampleAtEnd: Long
)

/**
 * Remaining microphone tail drained when recording stops, tagged with its global session sample coordinates
 * and the boundary metadata left by the preceding live cut (if any).
 */
data class StoppedRecordingTail(
    val samples: FloatArray,
    val startSampleInSession: Long,
    val endSampleInSession: Long,
    val nominalCutSampleAfterPrev: Long?,
    val cutKindAfterPrev: CutKind?
)
