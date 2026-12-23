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

import java.util.Locale

data class EarCandidateScore(
    val language: String,
    val probability: Double
)

data class EarLanguageResolution(
    val language: String,
    val detectedByEar: Boolean,
    val confidence: Double,
    val reason: String
)

/**
 * Pure JVM-testable language selection and memory-gating helper for `Ear` (103-language Whisper-tiny LID).
 *
 * Filters and renormalizes `Detection.candidates` over the active recognizer's supported language set
 * instead of discarding predictions whenever `Ear`'s strict global `isReliable` flag is false
 * (short utterances, Nordic languages `no`/`sv`/`da`, or top-1 outside the recognizer's 25 languages).
 */
object EarLanguageSelector {

    private const val MIN_SUPPORTED_MASS = 0.03
    private const val MIN_FALLBACK_CONFIRM_RAW = 0.08
    private const val MIN_FALLBACK_CONFIRM_RENORM = 0.25
    private const val MIN_LEADER_RAW = 0.08
    private const val MIN_LEADER_RENORM = 0.35
    private const val MIN_LEADER_MARGIN = 0.08
    private const val MIN_LEADER_RATIO_OVER_FALLBACK = 1.35
    private const val MIN_BEATS_FALLBACK_RAW = 0.12
    private const val MIN_BEATS_FALLBACK_RENORM = 0.30
    private const val MAX_NEGLIGIBLE_FALLBACK_RAW = 0.05
    private const val MIN_DOMINANCE_RATIO_OVER_FALLBACK = 3.0
    private const val MIN_JVM_HEADROOM_MB_TO_LOAD_EAR = 16L

    private fun normalizeLang(raw: String?): String =
        raw?.trim()
            ?.lowercase(Locale.ROOT)
            ?.substringBefore('-')
            ?.substringBefore('_')
            .orEmpty()

    fun select(
        candidates: List<EarCandidateScore>,
        isReliable: Boolean,
        allowedLanguages: Set<String>,
        fallbackLanguage: String
    ): EarLanguageResolution {
        val allowedNormalized = allowedLanguages
            .map { normalizeLang(it) }
            .filter { it.isNotEmpty() }
            .toSet()
        val normFallback = normalizeLang(fallbackLanguage)
        val safeFallback = if (normFallback in allowedNormalized) normFallback else "en"

        val merged = LinkedHashMap<String, Double>(candidates.size)
        for (candidate in candidates) {
            val code = normalizeLang(candidate.language)
            val prob = candidate.probability
            if (code.isEmpty() || !prob.isFinite() || prob <= 0.0) continue
            merged[code] = (merged[code] ?: 0.0) + prob
        }
        val normalized = merged.entries
            .map { EarCandidateScore(it.key, it.value) }
            .sortedByDescending { it.probability }

        val topRaw = normalized.firstOrNull()
        if (isReliable && topRaw != null && topRaw.language in allowedNormalized) {
            return EarLanguageResolution(
                language = topRaw.language,
                detectedByEar = true,
                confidence = topRaw.probability,
                reason = "ear_reliable"
            )
        }

        val supported = normalized.filter { it.language in allowedNormalized }
        if (supported.isEmpty()) {
            return EarLanguageResolution(
                language = safeFallback,
                detectedByEar = false,
                confidence = 0.0,
                reason = "no_supported_candidate"
            )
        }

        val supportedMass = supported.sumOf { it.probability }
        if (!supportedMass.isFinite() || supportedMass < MIN_SUPPORTED_MASS) {
            return EarLanguageResolution(
                language = safeFallback,
                detectedByEar = false,
                confidence = supportedMass.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0,
                reason = "low_supported_mass"
            )
        }

        val best = supported[0]
        val second = supported.getOrNull(1)
        val p1 = best.probability / supportedMass
        val p2 = (second?.probability ?: 0.0) / supportedMass
        val margin = p1 - p2
        val pFallback = supported.firstOrNull { it.language == safeFallback }?.probability ?: 0.0

        if (best.language == safeFallback) {
            val confirmed = best.probability >= MIN_FALLBACK_CONFIRM_RAW && p1 >= MIN_FALLBACK_CONFIRM_RENORM
            return EarLanguageResolution(
                language = safeFallback,
                detectedByEar = confirmed,
                confidence = p1,
                reason = if (confirmed) "ear_agrees_with_fallback" else "ear_low_confidence_fallback"
            )
        }

        val isSupportedLeader = best.probability >= MIN_LEADER_RAW &&
            p1 >= MIN_LEADER_RENORM &&
            margin >= MIN_LEADER_MARGIN &&
            (pFallback <= 0.0 || best.probability >= pFallback * MIN_LEADER_RATIO_OVER_FALLBACK)
        if (isSupportedLeader) {
            return EarLanguageResolution(
                language = best.language,
                detectedByEar = true,
                confidence = p1,
                reason = "ear_supported_leader"
            )
        }

        val beatsFallback = best.probability >= MIN_BEATS_FALLBACK_RAW &&
            p1 >= MIN_BEATS_FALLBACK_RENORM &&
            (pFallback < MAX_NEGLIGIBLE_FALLBACK_RAW || best.probability >= pFallback * MIN_DOMINANCE_RATIO_OVER_FALLBACK)
        if (beatsFallback) {
            return EarLanguageResolution(
                language = best.language,
                detectedByEar = true,
                confidence = p1,
                reason = "ear_beats_fallback"
            )
        }

        return EarLanguageResolution(
            language = safeFallback,
            detectedByEar = false,
            confidence = p1,
            reason = "ear_ambiguous_fallback"
        )
    }

    fun shouldSkipEarForMemory(
        systemLowMemoryFlag: Boolean,
        jvmFreeHeadroomMb: Long,
        earAlreadyLoaded: Boolean
    ): Boolean {
        if (earAlreadyLoaded) return false
        return systemLowMemoryFlag || jvmFreeHeadroomMb < MIN_JVM_HEADROOM_MB_TO_LOAD_EAR
    }

    fun formatTopCandidatesForLog(
        candidates: List<EarCandidateScore>,
        limit: Int = 5
    ): String {
        if (candidates.isEmpty() || limit <= 0) return ""
        return candidates
            .asSequence()
            .filter { it.language.isNotBlank() && it.probability.isFinite() && it.probability > 0.0 }
            .sortedByDescending { it.probability }
            .take(limit)
            .joinToString(", ") { "${it.language}=${String.format(Locale.US, "%.2f", it.probability)}" }
    }
}
