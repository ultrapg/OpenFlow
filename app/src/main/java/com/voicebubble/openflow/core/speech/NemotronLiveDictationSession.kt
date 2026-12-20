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

import android.os.SystemClock
import com.voicebubble.openflow.core.audio.AudioRecordingController
import com.voicebubble.openflow.core.debug.DebugLogManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates continuous live PCM streaming into [NemotronStreamingRecognizer] while the microphone
 * is active, publishing live incremental partial text without injecting prematurely, and flushing
 * all remaining speech + silence tail once recording stops so the full text can be pasted at the end.
 */
class NemotronLiveDictationSession(
    private val scope: CoroutineScope,
    private val audio: AudioRecordingController,
    private val pipeline: SmartPipeline,
    private val onPartialTranscript: (String) -> Unit,
    private val onStageProgress: (String) -> Unit,
    private val onProgress: (ProcessingProgress) -> Unit
) {
    companion object {
        private const val TAG = "NemotronLiveSession"
        private const val POLL_DELAY_MS = 40L
    }

    private val stopRequested = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val sessionSamples = AtomicLong(0L)
    private val inferenceMs = AtomicLong(0L)

    private val sessionLock = Any()
    private var liveSession: NemotronStreamingRecognizer.NemotronLiveSession? = null
    private var sessionReleased: Boolean = false
    private var lastEmittedPartial: String = ""

    private var workerJob: Job? = null

    val totalSamples: Long
        get() = sessionSamples.get()

    val totalInferenceMs: Long
        get() = inferenceMs.get()

    fun start() {
        workerJob = scope.launch(Dispatchers.Default) {
            try {
                if (!pipeline.isNemotronReady) {
                    onStageProgress("Loading Nemotron")
                    onProgress(
                        ProcessingProgress(
                            label = "Loading Nemotron",
                            stage = ProcessingStageKind.LOADING_MODEL
                        )
                    )
                }

                val acquired = pipeline.acquireNemotronLiveSession(
                    onStageProgress = onStageProgress,
                    onProgress = onProgress
                )
                val shouldCloseImmediately = synchronized(sessionLock) {
                    if (cancelled.get()) {
                        true
                    } else {
                        liveSession = acquired
                        false
                    }
                }
                if (shouldCloseImmediately) {
                    withContext(NonCancellable) {
                        pipeline.releaseNemotronLiveSession(acquired, 0L, 0L)
                    }
                    return@launch
                }

                onStageProgress("Live")
                onProgress(
                    ProcessingProgress(
                        label = "Streaming",
                        detail = "Nemotron 3.5",
                        stage = ProcessingStageKind.TRANSCRIBING
                    )
                )

                while (isActive && !stopRequested.get() && !cancelled.get()) {
                    val pcm = audio.drainLivePcmSamples()
                    if (pcm != null && pcm.isNotEmpty()) {
                        sessionSamples.addAndGet(pcm.size.toLong())
                        val stepStart = SystemClock.elapsedRealtime()
                        acquired.acceptAudio(pcm)
                        val partial = acquired.decodeAvailableChunks()
                        inferenceMs.addAndGet((SystemClock.elapsedRealtime() - stepStart).coerceAtLeast(0L))
                        if (partial != lastEmittedPartial) {
                            lastEmittedPartial = partial
                            onPartialTranscript(partial)
                        }
                    } else {
                        delay(POLL_DELAY_MS)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                DebugLogManager.logError(TAG, "Nemotron live worker failed", t)
            }
        }
    }

    /**
     * Signals the live loop to stop polling new audio and waits for any active ONNX frame
     * decode to settle so the final tail from [AudioRecordingController.stopRecordingDetailed]
     * seamlessly continues the same stream without gaps or duplicates.
     */
    suspend fun stopLiveLoop() {
        stopRequested.set(true)
        workerJob?.join()
    }

    /**
     * Feeds [tailSamples] recorded after the last live drain, appends Nemotron's lookahead flush
     * tail, and returns the complete unformatted transcript to be pasted once at the end.
     */
    suspend fun finish(
        tailSamples: FloatArray,
        deferImmediateUnload: Boolean = false
    ): String = withContext(Dispatchers.Default) {
        stopRequested.set(true)
        workerJob?.join()
        if (cancelled.get()) {
            releaseOwnedSessionIfNeeded(0L, 0L, deferImmediateUnload = false)
            return@withContext ""
        }

        val session = synchronized(sessionLock) { liveSession }
            ?: pipeline.acquireNemotronLiveSession(
                onStageProgress = onStageProgress,
                onProgress = onProgress
            ).also { acquired ->
                synchronized(sessionLock) {
                    liveSession = acquired
                }
            }

        try {
            val totalAfterTail = sessionSamples.addAndGet(tailSamples.size.toLong())
            if (totalAfterTail <= 0L) {
                return@withContext ""
            }
            onStageProgress("Finalizing")
            onProgress(
                ProcessingProgress(
                    label = "Finalizing",
                    detail = "Nemotron 3.5",
                    stage = ProcessingStageKind.TRANSCRIBING
                )
            )
            val flushStart = SystemClock.elapsedRealtime()
            if (tailSamples.isNotEmpty()) {
                session.acceptAudio(tailSamples)
            }
            val finalText = session.finishAndFlush().trim()
            inferenceMs.addAndGet((SystemClock.elapsedRealtime() - flushStart).coerceAtLeast(0L))
            if (finalText != lastEmittedPartial) {
                lastEmittedPartial = finalText
                onPartialTranscript(finalText)
            }
            DebugLogManager.logInfo(
                TAG,
                "Finished Nemotron live session • audio=${totalAfterTail / 16L}ms • " +
                    "compute=${inferenceMs.get()}ms • chars=${finalText.length}",
                includeMemory = true
            )
            finalText
        } finally {
            val audioDurationMs = sessionSamples.get() / 16L
            val computeMs = inferenceMs.get()
            withContext(NonCancellable) {
                releaseOwnedSessionIfNeeded(
                    audioDurationMs = audioDurationMs,
                    inferenceDurationMs = computeMs,
                    deferImmediateUnload = deferImmediateUnload && sessionSamples.get() > 0L
                )
            }
        }
    }

    fun cancel() {
        cancelled.set(true)
        stopRequested.set(true)
        val job = workerJob
        workerJob = null
        job?.cancel()
        CoroutineScope(Dispatchers.Default + NonCancellable).launch {
            try {
                job?.cancelAndJoin()
            } catch (_: CancellationException) {
            }
            releaseOwnedSessionIfNeeded(0L, 0L, deferImmediateUnload = false)
        }
    }

    private suspend fun releaseOwnedSessionIfNeeded(
        audioDurationMs: Long,
        inferenceDurationMs: Long,
        deferImmediateUnload: Boolean
    ) {
        val toRelease = synchronized(sessionLock) {
            if (sessionReleased) {
                null
            } else {
                sessionReleased = true
                val s = liveSession
                liveSession = null
                s
            }
        }
        pipeline.releaseNemotronLiveSession(
            session = toRelease,
            audioDurationMs = audioDurationMs,
            inferenceDurationMs = inferenceDurationMs,
            deferImmediateUnload = deferImmediateUnload
        )
    }
}
