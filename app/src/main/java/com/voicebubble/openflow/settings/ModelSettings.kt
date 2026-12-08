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

package com.voicebubble.openflow.settings

import ai.desertant.ear.Ear
import ai.desertant.voz.Voz
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.voicebubble.openflow.core.speech.NpuHardwareManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.Locale

/**
 * The 25 European languages supported by Desert Ant Labs `Voz` (Parakeet TDT 0.6B v3).
 */
private val VOZ_SUPPORTED_LANGUAGES: Set<String> = linkedSetOf(
    "bg", "cs", "da", "de", "el",
    "en", "es", "et", "fi", "fr",
    "hr", "hu", "it", "lt", "lv",
    "mt", "nl", "pl", "pt", "ro",
    "ru", "sk", "sl", "sv", "uk"
)

/**
 * Exposes `Voz.supportedLanguages` on `Voz.Companion` to match the Desert Ant SDK specification.
 */
val Voz.Companion.supportedLanguages: Set<String>
    get() = VOZ_SUPPORTED_LANGUAGES

enum class DesertAntModel(
    val id: String,
    val shortLabel: String,
    val displayName: String,
    val roleSummary: String,
    val sizeMb: Int,
    val expectedBytes: Long,
    val isRequired: Boolean,
    val isExperimental: Boolean = false,
    val isLlmModel: Boolean = false,
    val isPunctuationModel: Boolean = false
) {
    VOZ(
        id = "voz",
        shortLabel = "Voz",
        displayName = "Voz — Speech Recognition",
        roleSummary = "Offline speech · 25 langs",
        sizeMb = 1187,
        expectedBytes = 1_244_258_225L,
        isRequired = true
    ),
    EAR(
        id = "ear",
        shortLabel = "Ear",
        displayName = "Ear — Language Detection",
        roleSummary = "Auto language detection",
        sizeMb = 10,
        expectedBytes = 10_738_698L,
        isRequired = false
    ),
    PUNCT(
        id = "punct",
        shortLabel = "Punct",
        displayName = "Punct — Punctuation & Casing",
        roleSummary = "Punctuation & casing",
        sizeMb = 282,
        expectedBytes = 295_740_930L,
        isRequired = false,
        isPunctuationModel = true
    ),
    MINILM_V2(
        id = "minilm_v2",
        shortLabel = "MiniLM V2",
        displayName = "MiniLM V2 — Punctuation & Casing",
        roleSummary = "Compact punctuation & casing",
        sizeMb = 35,
        expectedBytes = 36_764_638L,
        isRequired = false,
        isPunctuationModel = true
    ),
    S1_MINI(
        id = "s1_mini",
        shortLabel = "S1-mini",
        displayName = "S1-mini by Superwhisper",
        roleSummary = "0.64 GB · English cleanup by Superwhisper",
        sizeMb = 656,
        expectedBytes = 688_157_792L,
        isRequired = false,
        isExperimental = false,
        isLlmModel = true
    ),
    CLEANUP_1(
        id = "cleanup_1",
        shortLabel = "Cleanup 1",
        displayName = "Spokenly Cleanup 1 by Spokenly",
        roleSummary = "0.60 GB · 7-lang cleanup by Spokenly",
        sizeMb = 610,
        expectedBytes = 639_442_784L,
        isRequired = false,
        isExperimental = false,
        isLlmModel = true
    ),
    GEMMA_4_E2B(
        id = "gemma4_e2b",
        shortLabel = "Gemma 4 E2B",
        displayName = "Gemma 4 E2B",
        roleSummary = "2.41 GB · Multilingual AI",
        sizeMb = 2468,
        expectedBytes = 2_588_147_712L,
        isRequired = false,
        isExperimental = true,
        isLlmModel = true
    ),
    NEMOTRON_3_5_INT8(
        id = "nemotron3_5_int8",
        shortLabel = "Nemotron 3.5",
        displayName = "Nemotron 3.5 Live (INT8)",
        roleSummary = "Live streaming · 40 locales",
        sizeMb = 651,
        expectedBytes = 682_215_356L,
        isRequired = false,
        isExperimental = true,
        isLlmModel = false
    ),
    PARAKEET_ULTRA(
        id = "parakeet_ultra",
        shortLabel = "Parakeet Ultra",
        displayName = "Parakeet Ultra 0.6B",
        roleSummary = "25 langs · NPU & ONNX",
        sizeMb = 1207,
        expectedBytes = 1_265_755_508L,
        isRequired = false,
        isExperimental = false,
        isLlmModel = false
    ),
    COHERE_TRANSCRIBE_2_NANO(
        id = "cohere_transcribe_2_nano",
        shortLabel = "Transcribe 2 Nano",
        displayName = "Cohere Transcribe 2 Nano",
        roleSummary = "14 langs · Verbatim & Clean",
        sizeMb = 613,
        expectedBytes = 642_905_858L,
        isRequired = false,
        isExperimental = false,
        isLlmModel = false
    ),
    PARAKEET_REDUX(
        id = "parakeet_redux",
        shortLabel = "Parakeet Redux",
        displayName = "Parakeet Redux 0.6B (Low RAM)",
        roleSummary = "199 MB · 25 langs · Low RAM",
        sizeMb = 199,
        expectedBytes = 208_330_200L,
        isRequired = false,
        isExperimental = false,
        isLlmModel = false
    );

    val sizeGbLabel: String
        get() = String.format(Locale.US, "%.2f GB", expectedBytes.toDouble() / (1024.0 * 1024.0 * 1024.0))
}

/**
 * Selectable non-generative neural punctuation & casing restoration backbones.
 */
enum class PunctuationModelChoice(
    val id: String,
    val desertAntModel: DesertAntModel,
    val shortLabel: String,
    val title: String,
    val summary: String,
    val estimatedIncrementalRamMb: Int
) {
    PUNCT(
        id = "punct",
        desertAntModel = DesertAntModel.PUNCT,
        shortLabel = "Punct",
        title = "Punct (XLM-R · 282 MB)",
        summary = "XLM-R · punctuation & casing",
        estimatedIncrementalRamMb = 120
    ),
    MINILM_V2(
        id = "minilm_v2",
        desertAntModel = DesertAntModel.MINILM_V2,
        shortLabel = "MiniLM V2",
        title = "MiniLM V2 (35 MB)",
        summary = "13 langs · punctuation & casing",
        estimatedIncrementalRamMb = 45
    );

    companion object {
        fun fromId(id: String?): PunctuationModelChoice {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: PUNCT
        }

        fun fromDesertAntModel(model: DesertAntModel): PunctuationModelChoice? {
            return entries.firstOrNull { it.desertAntModel == model }
        }
    }
}

enum class ParakeetUltraRuntime {
    LITERT,
    ONNX
}

/**
 * Ahead-of-time compiled float16 LiteRT encoders from `timmyboy26/parakeet-ultra-LiteRT-NPU`
 * targeting flagship Qualcomm Snapdragon, MediaTek Dimensity, and Google Tensor NPUs.
 */
enum class ParakeetUltraAotSoc(
    val socTag: String,
    val chipDisplayName: String,
    val encoderSizeBytes: Long,
    val encoderSha256: String
) {
    QUALCOMM_SM8550(
        socTag = "Qualcomm_SM8550",
        chipDisplayName = "Snapdragon 8 Gen 2",
        encoderSizeBytes = 1_246_028_096L,
        encoderSha256 = "b5db5b4e5ff014c9d6227ec21bb742421e04733259809cb2c8a351e46c12da37"
    ),
    QUALCOMM_SM8650(
        socTag = "Qualcomm_SM8650",
        chipDisplayName = "Snapdragon 8 Gen 3",
        encoderSizeBytes = 1_246_269_760L,
        encoderSha256 = "d0dcbd9196bb9a677b48816ef7d29ad7bb3470c7785a3391e60b0e89416fc1be"
    ),
    QUALCOMM_SM8750(
        socTag = "Qualcomm_SM8750",
        chipDisplayName = "Snapdragon 8 Elite",
        encoderSizeBytes = 1_246_540_096L,
        encoderSha256 = "d78068bd6f530bf0f090fa88e24d66e8f0c1e4564ebe18bbee922a4e55f7dc87"
    ),
    QUALCOMM_SM8850(
        socTag = "Qualcomm_SM8850",
        chipDisplayName = "Snapdragon 8 Elite Gen 5",
        encoderSizeBytes = 1_243_877_696L,
        encoderSha256 = "0f78fbfd8471b12bb19dafb82e2320107d853067befba86e941f3908a453454c"
    ),
    MEDIATEK_MT6991(
        socTag = "MediaTek_MT6991",
        chipDisplayName = "Dimensity 9400",
        encoderSizeBytes = 1_210_382_796L,
        encoderSha256 = "4b822e33160aa3a2faf06cc187100760c2c2c2b6ba1a789856adc247564438e4"
    ),
    MEDIATEK_MT6993(
        socTag = "MediaTek_MT6993",
        chipDisplayName = "Dimensity 9500",
        encoderSizeBytes = 1_211_953_168L,
        encoderSha256 = "7acd52d8a80358cc9f58a25289d815c8c05e1e185d474f11a2fc196c141b0bdf"
    ),
    GOOGLE_TENSOR_G5(
        socTag = "Google_Tensor_G5",
        chipDisplayName = "Google Tensor G5",
        encoderSizeBytes = 1_212_718_176L,
        encoderSha256 = "d49e05b0b6d2f695a2ef4bd401c81c2e8e0377419569a2c79fdd5522ef1aa326"
    ),
    GOOGLE_TENSOR_G6(
        socTag = "Google_Tensor_G6",
        chipDisplayName = "Google Tensor G6",
        encoderSizeBytes = 1_213_787_936L,
        encoderSha256 = "2037e32893654fb29c388eb3cced3689cdcc95da3ab8241d3c19fa8919a409ea"
    );

    val encoderFileName: String
        get() = "parakeet_ultra_encoder_30s_f16_${socTag}.tflite"

    val encoderDownloadUrl: String
        get() = "https://huggingface.co/timmyboy26/parakeet-ultra-LiteRT-NPU/resolve/main/$encoderFileName"

    companion object {
        fun detect(socSignature: String, sdkInt: Int): ParakeetUltraAotSoc? {
            val norm = socSignature.lowercase(Locale.ROOT)
            return when {
                norm.contains("sm8850") || Regex("\\bcanoe\\b").containsMatchIn(norm) || norm.contains("8 elite gen 5") ->
                    QUALCOMM_SM8850
                norm.contains("sm8750") || Regex("\\bsun\\b").containsMatchIn(norm) || norm.contains("8 elite") ->
                    QUALCOMM_SM8750
                norm.contains("sm8650") || Regex("\\bpineapple\\b").containsMatchIn(norm) || norm.contains("8 gen 3") ->
                    QUALCOMM_SM8650
                norm.contains("sm8550") || Regex("\\bkalama\\b").containsMatchIn(norm) || norm.contains("8 gen 2") ->
                    QUALCOMM_SM8550
                norm.contains("mt6993") || Regex("\\b9500\\b").containsMatchIn(norm) ->
                    MEDIATEK_MT6993
                norm.contains("mt6991") || Regex("\\b9400\\b").containsMatchIn(norm) ->
                    MEDIATEK_MT6991
                Regex("\\bmalibu\\b").containsMatchIn(norm) || norm.contains("tensor g6") || Regex("\\bg6\\b").containsMatchIn(norm) ->
                    GOOGLE_TENSOR_G6
                Regex("\\blaguna\\b").containsMatchIn(norm) || norm.contains("tensor g5") || Regex("\\bg5\\b").containsMatchIn(norm) ->
                    if (sdkInt >= 37) GOOGLE_TENSOR_G5 else null
                else -> null
            }
        }

        fun detectCurrentDevice(): ParakeetUltraAotSoc? {
            return runCatching {
                val profile = NpuHardwareManager.detectHardwareProfile()
                detect(profile.socModel, Build.VERSION.SDK_INT)
            }.getOrNull()
        }
    }
}

/**
 * Selectable runtimes and quantizations for `moondream/parakeet-ultra`:
 * - LiteRT (`NPU` AOT/JIT FP16, portable `GPU/F16`, and CPU `LRT I8`)
 * - ONNX Runtime (`W4A8` 4-bit MatMulNBits, `INT8`, `Q4F16`, `FP16`, `FP32`)
 */
enum class ParakeetUltraVariant(
    val id: String,
    val shortLabel: String,
    val displayLabel: String,
    val runtime: ParakeetUltraRuntime,
    val estimatedSizeMb: Int,
    val approxSizeLabel: String,
    val summary: String
) {
    LITERT_NPU(
        id = "litert_npu",
        shortLabel = "NPU",
        displayLabel = "LiteRT NPU (FP16)",
        runtime = ParakeetUltraRuntime.LITERT,
        estimatedSizeMb = 1207,
        approxSizeLabel = "~1.18 GB",
        summary = "AOT / JIT NPU FP16"
    ),
    LITERT_FP16(
        id = "litert_fp16",
        shortLabel = "GPU/F16",
        displayLabel = "LiteRT FP16 (GPU/CPU)",
        runtime = ParakeetUltraRuntime.LITERT,
        estimatedSizeMb = 1207,
        approxSizeLabel = "~1.18 GB",
        summary = "GPU or CPU FP16"
    ),
    LITERT_INT8(
        id = "litert_int8",
        shortLabel = "LRT I8",
        displayLabel = "LiteRT INT8 (CPU)",
        runtime = ParakeetUltraRuntime.LITERT,
        estimatedSizeMb = 656,
        approxSizeLabel = "~656 MB",
        summary = "LiteRT CPU INT8"
    ),
    ONNX_W4A8(
        id = "onnx_w4a8",
        shortLabel = "W4A8",
        displayLabel = "ONNX W4A8 (4-bit)",
        runtime = ParakeetUltraRuntime.ONNX,
        estimatedSizeMb = 384,
        approxSizeLabel = "~384 MB",
        summary = "4-bit · smallest"
    ),
    ONNX_INT8(
        id = "onnx_int8",
        shortLabel = "INT8",
        displayLabel = "ONNX INT8",
        runtime = ParakeetUltraRuntime.ONNX,
        estimatedSizeMb = 640,
        approxSizeLabel = "~640 MB",
        summary = "CPU INT8"
    ),
    ONNX_Q4F16(
        id = "onnx_q4f16",
        shortLabel = "Q4F16",
        displayLabel = "ONNX Q4F16",
        runtime = ParakeetUltraRuntime.ONNX,
        estimatedSizeMb = 644,
        approxSizeLabel = "~644 MB",
        summary = "4-bit + FP16"
    ),
    ONNX_FP16(
        id = "onnx_fp16",
        shortLabel = "FP16",
        displayLabel = "ONNX FP16",
        runtime = ParakeetUltraRuntime.ONNX,
        estimatedSizeMb = 1217,
        approxSizeLabel = "~1.19 GB",
        summary = "FP16 weights"
    ),
    ONNX_FP32(
        id = "onnx_fp32",
        shortLabel = "FP32",
        displayLabel = "ONNX FP32",
        runtime = ParakeetUltraRuntime.ONNX,
        estimatedSizeMb = 2432,
        approxSizeLabel = "~2.38 GB",
        summary = "FP32 reference"
    );

    companion object {
        val litertEntries: List<ParakeetUltraVariant>
            get() = entries.filter { it.runtime == ParakeetUltraRuntime.LITERT }

        val onnxEntries: List<ParakeetUltraVariant>
            get() = entries.filter { it.runtime == ParakeetUltraRuntime.ONNX }

        fun fromId(id: String?): ParakeetUltraVariant {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: LITERT_NPU
        }
    }
}

/**
 * Selectable official ONNX INT8 streaming chunk sizes for NVIDIA Nemotron 3.5 ASR Streaming 0.6B.
 * All 5 variants share the exact same `decoder.int8.onnx`, `joiner.int8.onnx`, and `tokens.txt` files;
 * only the conformer `encoder` graph swaps per chunk size (preserving `encoder.int8.onnx` for 560ms).
 */
enum class NemotronChunkSize(
    val id: String,
    val ms: Int,
    val windowSize: Int,
    val chunkShift: Int,
    val encoderFileName: String,
    val encoderSizeBytes: Long,
    val encoderSha256: String,
    val shortLabel: String,
    val summary: String
) {
    MS_80(
        id = "80ms",
        ms = 80,
        windowSize = 17,
        chunkShift = 8,
        encoderFileName = "encoder_80ms.int8.onnx",
        encoderSizeBytes = 657_601_516L,
        encoderSha256 = "411e1222810f4a4cf0a3704c7609597a12def5b4ad2c7347a24ccd40d895484d",
        shortLabel = "80ms",
        summary = "Lowest latency"
    ),
    MS_160(
        id = "160ms",
        ms = 160,
        windowSize = 25,
        chunkShift = 16,
        encoderFileName = "encoder_160ms.int8.onnx",
        encoderSizeBytes = 657_601_518L,
        encoderSha256 = "e1b39e5e16bef578a54ed2fba5f031438e000cc36c3ea2ca49d55699d5baebd4",
        shortLabel = "160ms",
        summary = "Fast streaming"
    ),
    MS_320(
        id = "320ms",
        ms = 320,
        windowSize = 41,
        chunkShift = 32,
        encoderFileName = "encoder_320ms.int8.onnx",
        encoderSizeBytes = 657_601_518L,
        encoderSha256 = "f79c3fcc149f268b54b7d5754bdc2ba5c47c16b1fc70d15728a56f6efbf60ca5",
        shortLabel = "320ms",
        summary = "Fast & accurate"
    ),
    MS_560(
        id = "560ms",
        ms = 560,
        windowSize = 65,
        chunkShift = 56,
        encoderFileName = "encoder.int8.onnx",
        encoderSizeBytes = 657_601_403L,
        encoderSha256 = "012e9321373af99021415e0b0eb3ec827b4be3153be6f30d9b448fe65e896e68",
        shortLabel = "560ms",
        summary = "Balanced (default)"
    ),
    MS_1120(
        id = "1120ms",
        ms = 1120,
        windowSize = 121,
        chunkShift = 112,
        encoderFileName = "encoder_1120ms.int8.onnx",
        encoderSizeBytes = 657_601_521L,
        encoderSha256 = "2fff2166acaa535bd969fb223c1f0783d71029f143cb298bc54c2afe85abf772",
        shortLabel = "1120ms",
        summary = "Highest accuracy"
    );

    val encoderDownloadUrl: String
        get() = "https://huggingface.co/csukuangfj2/sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-${ms}ms-int8-2026-06-11/resolve/main/encoder.int8.onnx"

    companion object {
        fun fromId(id: String?): NemotronChunkSize {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: MS_560
        }
    }
}

/**
 * Selectable ONNX quantizations for `CohereLabs/cohere-transcribe-2.0-nano` (450M FastConformer
 * encoder-decoder across 14 languages with Clean / Verbatim modes).
 */
enum class CohereTranscribeVariant(
    val id: String,
    val shortLabel: String,
    val displayLabel: String,
    val estimatedSizeMb: Int,
    val approxSizeLabel: String,
    val summary: String
) {
    ONNX_INT8(
        id = "onnx_int8",
        shortLabel = "INT8",
        displayLabel = "ONNX INT8",
        estimatedSizeMb = 613,
        approxSizeLabel = "~613 MB",
        summary = "Balanced · default"
    ),
    ONNX_W4A8(
        id = "onnx_w4a8",
        shortLabel = "W4A8",
        displayLabel = "ONNX W4A8 (4-bit)",
        estimatedSizeMb = 459,
        approxSizeLabel = "~459 MB",
        summary = "4-bit · smallest"
    ),
    ONNX_FP16(
        id = "onnx_fp16",
        shortLabel = "FP16",
        displayLabel = "ONNX FP16",
        estimatedSizeMb = 1055,
        approxSizeLabel = "~1.03 GB",
        summary = "FP16 encoder"
    );

    companion object {
        fun fromId(id: String?): CohereTranscribeVariant {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: ONNX_INT8
        }
    }
}

/**
 * Output transcript style control for `CohereLabs/cohere-transcribe-2.0-nano`.
 */
enum class CohereTranscriptMode(
    val id: String,
    val label: String,
    val summary: String,
    val controlToken: String
) {
    VERBATIM(id = "verbatim", label = "Verbatim", summary = "Exact words", controlToken = "<|verbatim|>"),
    CLEAN(id = "clean", label = "Clean", summary = "Polished", controlToken = "<|clean|>");

    val shortLabel: String
        get() = label

    companion object {
        fun fromId(id: String?): CohereTranscriptMode {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: VERBATIM
        }
    }
}

val COHERE_SUPPORTED_LANGUAGES: List<String> = listOf(
    "en", "de", "es", "fr", "it", "pt", "nl", "pl", "el", "ar", "zh", "ja", "ko", "vi"
)

fun defaultCohereLanguage(): String {
    val sys = Locale.getDefault().language.lowercase(Locale.ROOT)
    return if (sys in COHERE_SUPPORTED_LANGUAGES) sys else "en"
}

/**
 * Styling control option for **S1-mini** by **Superwhisper** (`[Styling: ...]`).
 */
enum class S1MiniStyling(
    val id: String,
    val controlValue: String,
    val label: String
) {
    CASUAL("casual", "casual", "Casual"),
    SEMI_CASUAL("semi_casual", "semi-casual", "Semi-Casual"),
    SEMI_FORMAL("semi_formal", "semi-formal", "Semi-Formal"),
    FORMAL("formal", "formal", "Formal");

    companion object {
        fun fromId(id: String?): S1MiniStyling {
            if (id.isNullOrBlank()) return SEMI_FORMAL
            return entries.firstOrNull {
                it.id.equals(id, ignoreCase = true) || it.controlValue.equals(id, ignoreCase = true)
            } ?: SEMI_FORMAL
        }
    }
}

/**
 * Structure control option for **S1-mini** by **Superwhisper** (`[Structure: ...]`).
 */
enum class S1MiniStructure(
    val id: String,
    val controlValue: String,
    val label: String
) {
    PROSE("prose", "prose", "Prose"),
    LISTS("lists", "lists", "Lists");

    companion object {
        fun fromId(id: String?): S1MiniStructure {
            if (id.isNullOrBlank()) return PROSE
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: PROSE
        }
    }
}

/**
 * Context selector for **S1-mini** by **Superwhisper** (`[Context: general|email]`).
 * `AUTO` resolves to `email` inside detected email composers and `general` elsewhere.
 */
enum class S1MiniContextMode(
    val id: String,
    val label: String
) {
    AUTO("auto", "Auto"),
    GENERAL("general", "General"),
    EMAIL("email", "Email");

    companion object {
        fun fromId(id: String?): S1MiniContextMode {
            if (id.isNullOrBlank()) return AUTO
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO
        }
    }
}

/**
 * Inference runtime backing each selectable local AI model.
 */
enum class LlmRuntimeBackend {
    LITERT_LM,
    LLAMA_CPP
}

/**
 * Tone control option for **Spokenly Cleanup 1 by Spokenly** (`tone: formal|casual|very casual`).
 * `AUTO` omits the `tone:` line so the model matches the tone of text preceding the cursor.
 */
enum class Cleanup1Tone(
    val id: String,
    val controlValue: String?,
    val label: String
) {
    AUTO("auto", null, "Auto"),
    FORMAL("formal", "formal", "Formal"),
    CASUAL("casual", "casual", "Casual"),
    VERY_CASUAL("very_casual", "very casual", "Very Casual");

    companion object {
        fun fromId(id: String?): Cleanup1Tone {
            if (id.isNullOrBlank()) return AUTO
            return entries.firstOrNull {
                it.id.equals(id, ignoreCase = true) ||
                    (it.controlValue != null && it.controlValue.equals(id, ignoreCase = true))
            } ?: AUTO
        }
    }
}

/**
 * Prompt optimization tier matched to each on-device LLM's parameter scale, context limit,
 * instruction-following behavior, and reasoning architecture.
 */
enum class LlmPromptTier {
    /** Control-line English dictation normalizer (`S1-mini` by Superwhisper, baked-in system prompt). */
    SUPERWHISPER_S1_MINI,
    /** Plain-text `key: value` / `out:` multilingual dictation cleaner (`Spokenly Cleanup 1 by Spokenly`). */
    SPOKENLY_CLEANUP_1,
    /** Full Wispr Flow multi-clause, nuance-preserving prompt + multilingual examples for flagship Gemma 4 E2B. */
    FLAGSHIP_GEMMA_4
}

/**
 * Selectable downloadable on-device models for AI post-processing & dictation cleanup.
 * [S1_MINI] (`S1-mini` by `Superwhisper`) is the default local AI option when enabled;
 * [CLEANUP_1] (`Spokenly Cleanup 1 by Spokenly`) and [GEMMA_4_E2B] remain selectable via the Local AI dropdown.
 */
enum class LlmModelChoice(
    val id: String,
    val desertAntModel: DesertAntModel,
    val modelFileName: String,
    val title: String,
    val badgeLabel: String,
    val speedAndRamSummary: String,
    val description: String,
    val estimatedStandaloneRamMb: Int,
    val estimatedIncrementalRamMb: Int,
    val supportsThinking: Boolean,
    val supportsNpuBackend: Boolean,
    val promptTier: LlmPromptTier,
    val preferredMaxContextTokens: Int,
    val thinkingTokenBudgetCap: Int,
    val samplerTopK: Int,
    val samplerTopP: Double,
    val samplerTemperature: Double,
    val defaultDisableThinking: Boolean = false,
    val hasDynamicKvCache: Boolean = false,
    val supportsPrefaceKvPrefill: Boolean = true,
    val needsSamplingWhileThinking: Boolean = false,
    val runtimeBackend: LlmRuntimeBackend = LlmRuntimeBackend.LITERT_LM
) {
    S1_MINI(
        id = "s1_mini",
        desertAntModel = DesertAntModel.S1_MINI,
        modelFileName = "S1-mini_int8.litertlm",
        title = "S1-mini",
        badgeLabel = "DEFAULT",
        speedAndRamSummary = "0.64 GB",
        description = "by Superwhisper · English cleanup",
        estimatedStandaloneRamMb = 1_100,
        estimatedIncrementalRamMb = 450,
        supportsThinking = false,
        supportsNpuBackend = false,
        promptTier = LlmPromptTier.SUPERWHISPER_S1_MINI,
        preferredMaxContextTokens = 4_096,
        thinkingTokenBudgetCap = 0,
        samplerTopK = 1,
        samplerTopP = 1.0,
        samplerTemperature = 0.0,
        defaultDisableThinking = true,
        hasDynamicKvCache = false,
        supportsPrefaceKvPrefill = true,
        needsSamplingWhileThinking = false,
        runtimeBackend = LlmRuntimeBackend.LITERT_LM
    ),
    CLEANUP_1(
        id = "cleanup_1",
        desertAntModel = DesertAntModel.CLEANUP_1,
        modelFileName = "cleanup-1-q8_0.gguf",
        title = "Cleanup 1",
        badgeLabel = "7 LANGS",
        speedAndRamSummary = "0.60 GB",
        description = "by Spokenly · 7-lang cleanup",
        estimatedStandaloneRamMb = 950,
        estimatedIncrementalRamMb = 420,
        supportsThinking = false,
        supportsNpuBackend = true,
        promptTier = LlmPromptTier.SPOKENLY_CLEANUP_1,
        preferredMaxContextTokens = 4_096,
        thinkingTokenBudgetCap = 0,
        samplerTopK = 1,
        samplerTopP = 1.0,
        samplerTemperature = 0.0,
        defaultDisableThinking = true,
        hasDynamicKvCache = false,
        supportsPrefaceKvPrefill = false,
        needsSamplingWhileThinking = false,
        runtimeBackend = LlmRuntimeBackend.LLAMA_CPP
    ),
    GEMMA_4_E2B(
        id = "gemma4_e2b",
        desertAntModel = DesertAntModel.GEMMA_4_E2B,
        modelFileName = "gemma-4-E2B-it.litertlm",
        title = "Gemma 4 E2B",
        badgeLabel = "MULTILINGUAL",
        speedAndRamSummary = "2.41 GB",
        description = "Flagship reasoning & formatting",
        estimatedStandaloneRamMb = 1_900,
        estimatedIncrementalRamMb = 850,
        supportsThinking = true,
        supportsNpuBackend = true,
        promptTier = LlmPromptTier.FLAGSHIP_GEMMA_4,
        preferredMaxContextTokens = 2_048,
        thinkingTokenBudgetCap = 256,
        samplerTopK = 20,
        samplerTopP = 0.90,
        samplerTemperature = 0.10,
        defaultDisableThinking = false,
        hasDynamicKvCache = true
    );

    val sizeGbLabel: String
        get() = desertAntModel.sizeGbLabel

    val shortLabel: String
        get() = desertAntModel.shortLabel

    companion object {
        fun isSupportedId(id: String?): Boolean {
            if (id.isNullOrBlank()) return false
            return entries.any { it.id.equals(id, ignoreCase = true) }
        }

        fun fromId(id: String?): LlmModelChoice {
            if (id.isNullOrBlank()) return S1_MINI
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: S1_MINI
        }

        fun fromDesertAntModel(model: DesertAntModel): LlmModelChoice? {
            return entries.firstOrNull { it.desertAntModel == model }
        }
    }
}

/**
 * Selectable system prompt presets (plus [CUSTOM]) for on-device LLM post-processing.
 *
 * Each preset dynamically adapts its prompt structure via [promptForModel] to match the active
 * LLM's capacity, instruction-following profile, and prefill token sweet spot.
 */
enum class GemmaPromptPreset(
    val id: String,
    val title: String,
    val shortLabel: String,
    val subtitle: String,
    val defaultSystemPrompt: String,
    val cloudSystemPrompt: String
) {
    CLEAN_AND_POLISH(
        id = "clean_polish",
        title = "Auto-Edit",
        shortLabel = "Auto-Edit",
        subtitle = "Fixes fillers, backtracks & layout",
        defaultSystemPrompt = """Edit raw spoken dictation into clean, natural, ready-to-send text in the speaker's exact voice, tone, and language:
1. Self-corrections & backtracks: When the speaker retracts or revises words mid-thought ('wait', 'no wait', 'wait no', 'actually', 'actually sorry', 'sorry', 'I mean', 'scratch that', 'make that', 'nein warte', 'oder nein', 'ich meine', 'besser gesagt'), delete BOTH the abandoned phrase and the repair cue, keeping ONLY the final intended wording. Keep genuine contrasts ('not X, but Y').
2. Fillers, stutters & sentence flow: Strip vocal fillers ('um', 'uh', 'er', 'ah', 'hmm', 'äh', 'ähm'), word stutters ('the the', 'I I'), false starts, and hesitation 'like' / 'you know' / 'sort of' (never remove literal uses like 'I like this' or 'looks like'). Repair false mid-sentence pause periods, capitalization, and punctuation; keep spoken questions as questions.
3. Vertical numbered & bulleted lists: Format spoken enumerations ('number one... number two... number three...', 'first... second... third...', 'one... two... three...', 'point one... point two...', 'item one... item two...', 'erstens... zweitens...', 'punkt eins... punkt zwei...') with a colon ':' on any lead-in clause (replacing spoken 'colon' / 'doppelpunkt') and put EVERY item on its OWN NEW LINE starting with '1. ', '2. ', '3. ' (stripping the spoken cue). Format 'bullet point' / 'dash item' cues as separate '- ' lines; keep casual inline triples ('milk, eggs, and bread') inline.
4. Numbers, dates & units: ALWAYS use digits (including 0–9) when paired with any unit, time, date, percent, money, version, or spec/model name — percentages ('98%', '25%'), currencies ('$4,250.75', '49,99 €'), clock times ('4:45 PM', '15:30'), dates ('October 30'), version numbers ('version 2.10', '2.8.0'), units ('0 MB', '6 GB', '1.9 GB', '380 ms', '42.5 tokens/s', '5 minutes'), and product/model names ('Pixel 10', 'GPT-4o'). Spell out standalone prose counts one through nine ONLY when not paired with a unit, and use digits for standalone 10+.
5. Paragraphs, emails & tech casing: Apply explicit layout cues ('new paragraph' / 'neuer Absatz' -> blank line, 'new line' / 'neue Zeile' -> line break, 'em dash' -> ' — ') removing the cue, format spoken emails & domains ('elena dot kovacs at openflow dot dev' -> 'elena.kovacs@openflow.dev'), capitalize technical terms ('NPU', 'GPU', 'CPU', 'RAM', 'LLM', 'KV', 'API', 'JSON', 'SQL', 'GitHub', 'OpenFlow', 'camelCase', 'snake_case'), and separate spoken greetings/sign-offs without inventing unspoken ones.""",
        cloudSystemPrompt = """Transform raw spoken dictation into clean, natural, ready-to-send written text preserving the speaker's exact voice, tone, meaning, and language:
1. Self-corrections & pivots: Resolve both short repairs and clause-level backtracks ('wait', 'no wait', 'wait no', 'actually', 'sorry', 'I mean', 'scratch that', 'make that', 'nein warte', 'oder nein', 'ich meine', 'besser gesagt') by deleting the retracted attempt and repair cue, keeping only what the speaker finally meant. Keep genuine contrasts ('not X, but Y').
2. Disfluencies & faithful flow: Remove vocal fillers ('um', 'uh', 'er', 'ah', 'hmm', 'äh', 'ähm'), stutters, false starts, and hesitation 'like' / 'you know' / 'sort of' (keep literal uses such as 'I like this'). Repair false pause periods, punctuation, capitalization, and unmistakable context-implied speech-recognition slips without altering names, slang, or intentional wording; keep questions as questions.
3. Paragraphs, lists & layout cues: On longer monologues, insert paragraph breaks naturally at clear topic shifts without over-splitting short notes. Apply explicit layout cues ('new paragraph' / 'neuer Absatz' -> blank line, 'new line' / 'neue Zeile' -> line break, 'em dash' -> ' — ') and drop the cue words. Format spoken enumerations ('first... second...', 'number one... number two...', 'one... two... three...', 'erstens... zweitens...', 'bullet point...') with ':' after any lead-in clause and each item on its own '1. ' or '- ' line; keep brief inline series ('milk, eggs, and bread') inline.
4. Numbers, entities & plain text: Format numbers paired with any unit (0+), standalone 10+, percentages, currencies, clock times, dates, version numbers, dictated emails ('name@domain.com'), URLs, technical acronyms, file paths, and code casing ('camelCase', 'snake_case') cleanly; spell out standalone prose counts one through nine. Separate spoken greetings and sign-offs onto their own lines without inventing unspoken ones, and emit plain text only (no unsolicited bold '**' or Markdown headings '#')."""
    ),
    STRICT_CLEANUP(
        id = "strict_cleanup",
        title = "Light Cleanup",
        shortLabel = "Light Cleanup",
        subtitle = "Fillers & punctuation only",
        defaultSystemPrompt = "Perform light, verbatim dictation cleanup: remove vocal fillers ('um', 'uh', 'äh', 'ähm', 'er', 'hm'), stutters, and obvious mid-phrase self-corrections (keeping only the intended correction), convert spoken decimals, percentages, currencies, dates, times, version numbers, measurements/units ('0 MB', '6 GB', '380 ms'), and 10+ counts into digits, capitalize standard acronyms ('NPU', 'GPU', 'RAM', 'LLM', 'KV', 'API'), and repair broken punctuation, mid-sentence pause periods, and capitalization. Never rephrase, reorder, summarize, or alter the speaker's vocabulary.",
        cloudSystemPrompt = "Perform light, faithful verbatim cleanup in the speaker's exact language and wording: remove vocal fillers ('um', 'uh', 'er', 'ah', 'hmm', 'äh', 'ähm'), stutters, and clear mid-sentence self-corrections (keeping only the intended repair), convert spoken decimals, percentages, currencies, clock times, dates, version numbers, numbers paired with units, and standalone 10+ into clean digits, format dictated emails/URLs and standard acronyms, apply explicit 'new line'/'new paragraph' breaks, and fix punctuation and capitalization without rephrasing, reordering, or summarizing."
    ),
    CONCISE_DIRECT(
        id = "concise_direct",
        title = "Crisp & Direct",
        shortLabel = "Crisp",
        subtitle = "Tighter wording, same facts",
        defaultSystemPrompt = "Edit the spoken dictation into crisp, concise, scannable text. Resolve all mid-sentence backtracks and self-corrections, strip vocal fillers, hedging, and redundant phrasing, place multi-item enumerations on separate '1. ' or '- ' lines after a ':', and format spoken numbers, decimals, percentages, currencies, dates, times, versions, and units accurately as digits while preserving every fact, name, and the speaker's original language.",
        cloudSystemPrompt = "Distill the spoken dictation into crisp, high-signal written text in the speaker's exact language: resolve all self-corrections, strip vocal fillers, throat-clearing, and hedging, tighten wordy repetition into direct sentences while preserving 100% of facts, names, constraints, and intent, break distinct topics into clean paragraphs, place multi-item enumerations on separate '1. ' or '- ' lines after ':', and format numbers, times, dates, currencies, percentages, versions, units, and emails cleanly."
    ),
    PROFESSIONAL_MESSAGE(
        id = "professional_message",
        title = "Email & Work",
        shortLabel = "Email / Work",
        subtitle = "Greetings, paragraphs & lists",
        defaultSystemPrompt = "Format the spoken dictation into a natural, well-structured email or work message. Resolve all mid-sentence self-corrections and remove vocal hesitations, place spoken greetings (e.g., 'Hi Sarah,') and sign-offs (e.g., 'Best,\\nAlex') on separate lines with clean paragraph breaks, place multi-step action items on separate '1. ' or '- ' lines, and convert spoken numbers, dates, times, currencies, versions, and units into clean written digits in the speaker's original language without inventing placeholders or greetings that were not spoken.",
        cloudSystemPrompt = "Format the spoken dictation into a polished, natural email or workplace message in the speaker's exact language: resolve self-corrections and strip vocal fillers while keeping a genuine human voice (never add stiff corporate clichés). Place any spoken greeting (e.g., 'Hi Sarah,') on its own line followed by a blank line, structure distinct topics into paragraphs, put multi-step action items on separate '1. ' or '- ' lines after ':', place any spoken sign-off at the end on separate lines without inventing unspoken ones, and format numbers, dates, times, currencies, versions, units, and dictated emails cleanly."
    ),
    STRUCTURED_NOTES(
        id = "structured_notes",
        title = "Lists & Notes",
        shortLabel = "Lists & Notes",
        subtitle = "Bulleted or numbered notes",
        defaultSystemPrompt = "Transform the spoken dictation into a clean, scannable set of structured notes with each point on its own '- ' bullet line (or '1. ' numbered line when sequential). Resolve mid-sentence self-corrections, remove all vocal fillers and repetitions, format spoken numbers, dates, times, versions, currencies, and units cleanly as digits, group related action items logically, and preserve the speaker's original language.",
        cloudSystemPrompt = "Organize the spoken dictation into crisp, scannable structured notes in the speaker's exact language: place any brief spoken topic heading above a list ending with ':', put each distinct point or action item on its own '- ' bullet line (or '1. ' numbered line when sequential), resolve all self-corrections and remove fillers while retaining every concrete detail, name, and caveat, and format numbers, dates, times, versions, currencies, units, and emails accurately."
    ),
    CUSTOM(
        id = "custom",
        title = "Custom",
        shortLabel = "Custom",
        subtitle = "Your own instructions",
        defaultSystemPrompt = "Resolve mid-sentence self-corrections, remove vocal fillers ('um', 'uh', 'like') and stutters, convert spoken numbers, dates, versions, and units into proper digits, and format the text cleanly while keeping the original meaning.",
        cloudSystemPrompt = "Apply the user's custom instruction cleanly to the dictated speech inside <transcript>...</transcript>: resolve obvious vocal fillers and mid-sentence self-corrections unless literal output is requested, format numbers, dates, and entities cleanly, and return only the transformed text without commentary."
    );

    /**
     * Returns the task instruction specifically optimized for [tier].
     */
    fun promptForTier(tier: LlmPromptTier): String = when (tier) {
        LlmPromptTier.SUPERWHISPER_S1_MINI ->
            com.voicebubble.openflow.core.speech.GemmaTextProcessor.S1_MINI_SYSTEM_PROMPT
        LlmPromptTier.SPOKENLY_CLEANUP_1 ->
            com.voicebubble.openflow.core.speech.GemmaTextProcessor.CLEANUP_1_FORMAT_SUMMARY
        LlmPromptTier.FLAGSHIP_GEMMA_4 -> when (this) {
            CLEAN_AND_POLISH -> """Edit raw spoken dictation into clean, natural, ready-to-send text in the speaker's exact voice, tone, and language:
1. Course-correction & backtracks:
   - Delete BOTH retracted phrases and spoken repair cues ('wait', 'no wait', 'wait no', 'actually', 'actually sorry', 'sorry', 'I mean', 'scratch that', 'make that', 'nein warte', 'oder nein', 'ich meine', 'besser gesagt'), keeping ONLY the final intended wording (e.g., 'eight gigabytes wait no make that six gigabytes' -> '6 GB'; 'two point one gigabytes actually sorry one point nine gigabytes' -> '1.9 GB').
   - Keep genuine contrasts ('not Monday morning', 'not X, but Y').
2. Fillers, stutters & sentence flow:
   - Remove vocal fillers ('um', 'uh', 'er', 'ah', 'hmm', 'äh', 'ähm'), word stutters ('the the', 'I I'), false starts, and filler 'like' / 'you know' / 'sort of' ONLY when used as hesitation (keep literal 'I like this' or 'looks like').
   - Fix false mid-sentence pause periods, run-on clauses, capitalization, and punctuation; keep spoken questions as questions ('?').
3. Smart list detection (vertical numbered & bulleted lists):
   - Detect spoken sequences ('number one... number two... number three...', 'first... second... third...', 'one... two... three...', 'point one... point two...', 'item one... item two...', 'erstens... zweitens...', 'punkt eins... punkt zwei...').
   - End any lead-in clause with ':' (replacing spoken 'colon' / 'doppelpunkt'), strip the spoken cue ('number one', 'first'), and place EVERY item on its OWN NEW LINE starting with '1. ', '2. ', '3. ' — NEVER write '1. ... 2. ... 3. ...' inline on one paragraph line.
   - Format 'bullet point' / 'dash item' cues as separate '- ' lines; keep casual inline triples ('milk, eggs, and bread') inline.
4. Numbers, dates & units:
   - ALWAYS use digits (including 0–9) when paired with ANY unit, time, date, percent, currency, version, or model/spec name: percentages ('98%', '25%'), currencies ('\$4,250.75', '49,99 €'), clock times ('4:45 PM', '15:30'), dates ('October 30', 'November 24, 2026'), version numbers ('version 2.10', '2.8.0'), units ('0 MB', '6 GB', '1.9 GB', '1,500 MB', '380 ms', '42.5 tokens/s', '5 minutes', '30 seconds', '2,048 tokens'), and model names ('Gemma 4 E2B').
   - Spell out standalone prose counts one through nine ONLY when not paired with a unit ('three local models', 'four things'), and use digits for standalone 10+.
5. Paragraphs, emails & technical terms:
   - Apply explicit layout cues ('new paragraph' / 'neuer Absatz' -> blank line, 'new line' / 'neue Zeile' -> line break, 'em dash' -> ' — ') and delete the cue words.
   - Format spoken emails & domains ('elena dot kovacs at openflow dot dev' -> 'elena.kovacs@openflow.dev', 'acme dash corp dot com' -> 'acme-corp.com').
   - Capitalize acronyms, products & code identifiers ('NPU', 'GPU', 'CPU', 'RAM', 'LLM', 'KV', 'API', 'JSON', 'SQL', 'GitHub', 'OpenFlow', 'LiteRT-LM', 'Voz', 'camelCase', 'snake_case') and separate spoken greetings/sign-offs cleanly without inventing unspoken ones."""
            STRICT_CLEANUP -> """Perform strict verbatim dictation cleanup in the speaker's exact language and wording:
1. Remove vocal fillers ('um', 'uh', 'er', 'ah', 'hmm', 'äh', 'ähm'), stutters ('the the'), and mid-sentence self-corrections ('wait no', 'scratch that', 'actually make that'), keeping only the intended repair.
2. Convert spoken decimals, percentages, currencies, clock times, dates, version numbers, 10+ counts, and ALL numbers paired with units or model names ('0 MB', '6 GB', '380 ms', '5 minutes', 'Gemma 4 E2B') into clean digits.
3. Format spoken emails ('name@domain.com'), capitalize standard acronyms ('NPU', 'GPU', 'CPU', 'RAM', 'LLM', 'KV', 'API', 'JSON', 'GitHub'), apply explicit 'new line' / 'new paragraph' cues, and fix punctuation and capitalization without rephrasing or reordering words."""
            CONCISE_DIRECT -> """Edit spoken dictation into crisp, high-signal, scannable text in the speaker's exact language:
1. Resolve all mid-sentence self-corrections and strip fillers, hedging, throat-clearing, and wordy repetition while keeping 100% of facts, names, constraints, and numbers.
2. Put multi-item enumerations ('number one... number two...', 'first... second...') onto separate vertical '1. ', '2. ' or '- ' lines after a ':' — never cram multiple numbered items onto one line.
3. Write all units, specs, percentages, currencies, times, dates, version numbers, model names ('0 MB', '6 GB', '380 ms', '98%', '4:45 PM', 'v2.10'), and 10+ counts as clean digits, format spoken emails, and capitalize technical acronyms ('NPU', 'GPU', 'RAM', 'LLM', 'KV', 'API')."""
            PROFESSIONAL_MESSAGE -> """Format spoken dictation into a polished, natural email or work message in the speaker's exact language:
1. Resolve all mid-sentence self-corrections and strip vocal fillers while keeping a warm, authentic human voice (zero stiff corporate clichés).
2. Place spoken greetings ('Hi Sarah,') on their own opening line followed by a blank line, organize distinct topics into clear paragraphs, put multi-step action items on separate vertical '1. ' or '- ' lines after ':', and place spoken sign-offs ('Thanks,\nAlex') at the end without inventing unspoken greetings or sign-offs.
3. Format all numbers with units, times, dates, percentages, currencies, version numbers, spoken emails ('name@company.com'), and technical acronyms ('NPU', 'GPU', 'RAM', 'LLM', 'API') cleanly."""
            STRUCTURED_NOTES -> """Transform spoken dictation into clean, scannable structured notes in the speaker's exact language:
1. Place EVERY distinct point or action item on its own vertical '- ' bullet line (or '1. ', '2. ', '3. ' numbered lines when sequential), keeping any brief spoken topic header above the list ending with ':'.
2. Resolve all mid-sentence self-corrections, remove fillers and stutters, and tighten phrasing into crisp note items without losing any detail.
3. Format all numbers with units ('0 MB', '6 GB', '380 ms', '5 minutes'), percentages, currencies, dates, times, version numbers, model names, spoken emails, and technical acronyms ('NPU', 'GPU', 'RAM', 'LLM', 'KV', 'API') accurately."""
            CUSTOM -> defaultSystemPrompt
        }
    }

    /**
     * Returns the task instruction specifically optimized for [llmChoice]'s parameter scale,
     * prefill bucket efficiency, and instruction-following behavior.
     */
    fun promptForModel(llmChoice: LlmModelChoice): String = promptForTier(llmChoice.promptTier)

    /**
     * Returns the task instruction appropriate for [provider]: cloud-optimized
     * high-capacity instructions ([cloudSystemPrompt]) for [LlmProviderMode.OPENAI_API],
     * or LiteRT-LM instructions for [LlmProviderMode.LOCAL].
     */
    fun promptForProvider(
        provider: LlmProviderMode,
        llmChoice: LlmModelChoice = LlmModelChoice.S1_MINI
    ): String = when (provider) {
        LlmProviderMode.OPENAI_API -> cloudSystemPrompt
        LlmProviderMode.LOCAL -> promptForModel(llmChoice)
    }

    companion object {
        fun fromId(id: String?): GemmaPromptPreset {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CLEAN_AND_POLISH
        }
    }
}

/**
 * Hardware acceleration preference for LiteRT on-device audio inference.
 */
enum class HardwareAccelerator(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val description: String
) {
    AUTO(
        id = "auto",
        displayName = "Auto",
        shortLabel = "Auto",
        description = "Best available (NPU / GPU / CPU)"
    ),
    NPU(
        id = "npu",
        displayName = "NPU",
        shortLabel = "NPU",
        description = "Device AI accelerator"
    ),
    GPU(
        id = "gpu",
        displayName = "GPU",
        shortLabel = "GPU",
        description = "OpenCL / GLES with CPU fallback"
    ),
    CPU(
        id = "cpu",
        displayName = "CPU",
        shortLabel = "CPU",
        description = "ARM CPU · lowest RAM"
    );

    companion object {
        fun fromId(id: String?): HardwareAccelerator {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO
        }
    }
}

/**
 * Execution provider backend for AI Post-Processing.
 */
enum class LlmProviderMode(val id: String, val title: String) {
    LOCAL("local", "Local Offline Model"),
    OPENAI_API("openai_api", "OpenAI-Compatible API");

    companion object {
        fun fromId(id: String?): LlmProviderMode {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: LOCAL
        }
    }
}

/**
 * Reasoning depth preference for thinking-capable LLMs.
 * - [DEFAULT]: Uses the remote server / model default without forcing a `reasoning_effort` override.
 * - [OFF]: Requests zero reasoning tokens (`reasoning_effort = "none"` when supported).
 * - [MINIMAL], [LOW], [MEDIUM], [HIGH], [XHIGH], [MAX]: Scales reasoning depth proportionally.
 * - [CUSTOM]: Sends an arbitrary user-entered `reasoning_effort` value for endpoints with custom levels.
 */
enum class LlmThinkingEffort(
    val id: String,
    val title: String,
    val description: String,
    val apiValue: String?,
    val localBudgetScale: Float
) {
    DEFAULT(
        id = "default",
        title = "Auto",
        description = "Endpoint default",
        apiValue = null,
        localBudgetScale = 1.0f
    ),
    OFF(
        id = "off",
        title = "Off",
        description = "Disable reasoning",
        apiValue = "none",
        localBudgetScale = 0.0f
    ),
    MINIMAL(
        id = "minimal",
        title = "Minimal",
        description = "Lightest check",
        apiValue = "minimal",
        localBudgetScale = 0.35f
    ),
    LOW(
        id = "low",
        title = "Low",
        description = "Fast check",
        apiValue = "low",
        localBudgetScale = 0.55f
    ),
    MEDIUM(
        id = "medium",
        title = "Medium",
        description = "Balanced",
        apiValue = "medium",
        localBudgetScale = 1.0f
    ),
    HIGH(
        id = "high",
        title = "High",
        description = "Deeper edits",
        apiValue = "high",
        localBudgetScale = 1.6f
    ),
    XHIGH(
        id = "xhigh",
        title = "Very High",
        description = "Extended reasoning",
        apiValue = "xhigh",
        localBudgetScale = 1.85f
    ),
    MAX(
        id = "max",
        title = "Max",
        description = "Maximum depth",
        apiValue = "max",
        localBudgetScale = 2.0f
    ),
    CUSTOM(
        id = "custom",
        title = "Custom…",
        description = "Custom value",
        apiValue = null,
        localBudgetScale = 1.5f
    );

    companion object {
        val API_OPTIONS: List<LlmThinkingEffort> = listOf(
            DEFAULT, OFF, MINIMAL, LOW, MEDIUM, HIGH, XHIGH, MAX, CUSTOM
        )
        val LOCAL_OPTIONS: List<LlmThinkingEffort> = listOf(LOW, MEDIUM, HIGH, MAX)

        private val DISABLED_API_VALUES = setOf("none", "off", "disable", "disabled", "0", "false")

        fun fromId(id: String?): LlmThinkingEffort {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DEFAULT
        }

        fun fromLocalId(id: String?): LlmThinkingEffort {
            val parsed = fromId(id)
            return if (parsed in LOCAL_OPTIONS) parsed else MEDIUM
        }

        /**
         * Resolves the raw string value sent in JSON `"reasoning_effort"`, or `null` when omitted.
         */
        fun resolveApiValue(effort: LlmThinkingEffort, customValue: String = ""): String? {
            return when (effort) {
                CUSTOM -> customValue.trim().takeIf { it.isNotEmpty() }
                else -> effort.apiValue
            }
        }

        /**
         * `true` when the resolved effort explicitly asks the model not to think (`"none"`, `"off"`, etc.).
         */
        fun isDisabledApiValue(apiValue: String?): Boolean {
            return apiValue != null && apiValue.trim().lowercase(Locale.ROOT) in DISABLED_API_VALUES
        }
    }
}

/**
 * Immutable snapshot of user-configurable Desert Ant model settings persisted in SharedPreferences.
 */
data class ModelSettings(
    val earEnabled: Boolean = true,
    val punctEnabled: Boolean = false,
    val selectedPunctModel: PunctuationModelChoice = PunctuationModelChoice.PUNCT,
    val gemmaEnabled: Boolean = false,
    val selectedLlmModel: LlmModelChoice = LlmModelChoice.S1_MINI,
    val s1MiniStyling: S1MiniStyling = S1MiniStyling.SEMI_FORMAL,
    val s1MiniStructure: S1MiniStructure = S1MiniStructure.PROSE,
    val s1MiniContextMode: S1MiniContextMode = S1MiniContextMode.AUTO,
    val cleanup1Tone: Cleanup1Tone = Cleanup1Tone.AUTO,
    val gemmaDisableThinking: Boolean = selectedLlmModel.defaultDisableThinking,
    val gemmaAdaptiveThinking: Boolean = true,
    val localThinkingEffort: LlmThinkingEffort = LlmThinkingEffort.MEDIUM,
    val localLlmChunkingEnabled: Boolean = true,
    val gemmaPromptPreset: GemmaPromptPreset = GemmaPromptPreset.CLEAN_AND_POLISH,
    val gemmaCustomPrompt: String = "",
    val llmProvider: LlmProviderMode = LlmProviderMode.LOCAL,
    val openAiBaseUrl: String = com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_BASE_URL,
    val openAiApiKey: String = "",
    val openAiModel: String = com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_MODEL,
    val openAiTimeoutSeconds: Int = com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_TIMEOUT_SECONDS,
    val openAiThinkingEffort: LlmThinkingEffort = LlmThinkingEffort.DEFAULT,
    val openAiCustomReasoningEffort: String = "",
    val openAiChunkingEnabled: Boolean = false,
    val remoteVozEnabled: Boolean = false,
    val remoteVozBaseUrl: String = "",
    val remoteVozApiKey: String = "",
    val remoteVozModel: String = com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_REMOTE_VOZ_MODEL,
    val remoteVozTimeoutSeconds: Int = com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_AUDIO_TIMEOUT_SECONDS,
    val remoteEarEnabled: Boolean = false,
    val remoteEarUseSameEndpoint: Boolean = true,
    val remoteEarBaseUrl: String = "",
    val remoteEarApiKey: String = "",
    val remoteEarModel: String = com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_REMOTE_EAR_MODEL,
    val remoteEarTimeoutSeconds: Int = com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_AUDIO_TIMEOUT_SECONDS,
    val preferredLanguage: String = defaultPreferredLanguage(),
    val customVocabulary: List<String> = emptyList(),
    val hardwareAccelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
    val modelAutoUnloadMinutes: Int = DEFAULT_MODEL_AUTO_UNLOAD_MINUTES,
    val nemotronLiveModeEnabled: Boolean = false,
    val nemotronChunkSize: NemotronChunkSize = NemotronChunkSize.MS_560,
    val nemotronAutoLanguage: Boolean = true,
    val nemotronLivePreviewInBubble: Boolean = false,
    val parakeetUltraModeEnabled: Boolean = false,
    val parakeetUltraVariant: ParakeetUltraVariant = ParakeetUltraVariant.LITERT_NPU,
    val cohereTranscribeModeEnabled: Boolean = false,
    val cohereTranscribeVariant: CohereTranscribeVariant = CohereTranscribeVariant.ONNX_INT8,
    val cohereTranscriptMode: CohereTranscriptMode = CohereTranscriptMode.VERBATIM,
    val cohereAutoLanguage: Boolean = true,
    val cohereLanguage: String = defaultCohereLanguage(),
    val parakeetReduxModeEnabled: Boolean = false,
    val experimentalOnDeviceNpuCompilerEnabled: Boolean = false
) {
    /**
     * `Voz` is the core STT engine (on-device unless [isRemoteVozActive] is true) and cannot be disabled.
     */
    val vozEnabled: Boolean = true

    /** `true` when [remoteVozBaseUrl] and [remoteVozModel] form a valid remote STT configuration. */
    val isRemoteVozConfigured: Boolean
        get() = com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.isValidHttpUrl(remoteVozBaseUrl) &&
            remoteVozModel.isNotBlank()

    /** `true` when speech-to-text (`Voz`) runs on a configured remote OpenAI-compatible transcription endpoint. */
    val isRemoteVozActive: Boolean
        get() = remoteVozEnabled && isRemoteVozConfigured

    /** Effective base URL used for Remote `Ear` (reuses [remoteVozBaseUrl] when [remoteEarUseSameEndpoint] is true). */
    val effectiveRemoteEarBaseUrl: String
        get() = if (remoteEarUseSameEndpoint && remoteVozEnabled) remoteVozBaseUrl else remoteEarBaseUrl

    /** Effective API key used for Remote `Ear` (reuses [remoteVozApiKey] when [remoteEarUseSameEndpoint] is true). */
    val effectiveRemoteEarApiKey: String
        get() = if (remoteEarUseSameEndpoint && remoteVozEnabled) remoteVozApiKey else remoteEarApiKey

    /** Effective request timeout in seconds for Remote `Ear`. */
    val effectiveRemoteEarTimeoutSeconds: Int
        get() = if (remoteEarUseSameEndpoint && remoteVozEnabled) remoteVozTimeoutSeconds else remoteEarTimeoutSeconds

    /** `true` when Remote `Ear` has a valid effective endpoint URL and non-blank model ID. */
    val isRemoteEarConfigured: Boolean
        get() = com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.isValidHttpUrl(effectiveRemoteEarBaseUrl) &&
            remoteEarModel.isNotBlank()

    /** `true` when language ID (`Ear`) is enabled and configured to call a remote transcription endpoint. */
    val isRemoteEarActive: Boolean
        get() = earEnabled && remoteEarEnabled && isRemoteEarConfigured

    /** Concise status badge text for the collapsible Remote Voz & Ear section in Audio Models settings. */
    val remoteAudioSummaryLabel: String
        get() = when {
            isRemoteVozActive && isRemoteEarActive ->
                if (remoteEarUseSameEndpoint && remoteVozEnabled) "Voz + Ear · Shared API" else "Voz + Ear · 2 Endpoints"
            isRemoteVozActive -> "Voz · API"
            isRemoteEarActive -> "Ear · API"
            remoteVozEnabled || (earEnabled && remoteEarEnabled) -> "Setup needed"
            else -> "Local"
        }

    /** `true` when AI post-processing is enabled in local LiteRT-LM mode (`Gemma 4 E2B`). */
    val isLocalLlmEnabled: Boolean
        get() = gemmaEnabled && llmProvider == LlmProviderMode.LOCAL

    /** `true` when AI post-processing is enabled and configured to call a remote/LAN OpenAI-compatible API. */
    val isOpenAiApiEnabled: Boolean
        get() = gemmaEnabled &&
            llmProvider == LlmProviderMode.OPENAI_API &&
            openAiBaseUrl.isNotBlank() &&
            openAiModel.isNotBlank()

    /** `true` when a local AI model (`Gemma 4 E2B`) or an OpenAI-compatible API handles post-processing. */
    val isAiPostProcessingActive: Boolean
        get() = isLocalLlmEnabled || isOpenAiApiEnabled

    /**
     * Effective `reasoning_effort` string sent in OpenAI-compatible API requests, or `null` when
     * omitted (`DEFAULT`, or `CUSTOM` while blank).
     */
    val effectiveOpenAiReasoningEffortValue: String?
        get() = LlmThinkingEffort.resolveApiValue(openAiThinkingEffort, openAiCustomReasoningEffort)

    /** `true` when at least one remote/cloud OpenAI-compatible API stage (`Voz`, `Ear`, or LLM) is active. */
    val hasAnyRemoteApiActive: Boolean
        get() = isRemoteVozActive || isRemoteEarActive || isOpenAiApiEnabled

    /** `true` when local `Punct` is enabled and not bypassed by an active AI post-processor or Nemotron/Cohere mode. */
    val isPunctEffectivelyActive: Boolean
        get() = !nemotronLiveModeEnabled && !cohereTranscribeModeEnabled && punctEnabled && !isAiPostProcessingActive

    val aiSectionSummaryLabel: String
        get() = when {
            isOpenAiApiEnabled -> "API · ${openAiModel.trim()}"
            isLocalLlmEnabled -> "Local · ${selectedLlmModel.title}"
            gemmaEnabled && llmProvider == LlmProviderMode.OPENAI_API -> "API · Setup needed"
            else -> "Off"
        }

    /**
     * Resolves the active provider/model task instruction based on [llmProvider],
     * [selectedLlmModel], [gemmaPromptPreset], and [gemmaCustomPrompt].
     */
    fun resolvedGemmaTaskInstruction(): String {
        return if (gemmaPromptPreset == GemmaPromptPreset.CUSTOM) {
            gemmaCustomPrompt.trim().ifEmpty {
                GemmaPromptPreset.CUSTOM.promptForProvider(llmProvider, selectedLlmModel)
            }
        } else {
            gemmaPromptPreset.promptForProvider(llmProvider, selectedLlmModel)
        }
    }

    /**
     * Active disk footprint in MB based on currently enabled OpenFlow-downloaded models
     * (`0 MB` extra for cloud APIs).
     */
    val activeDiskFootprintMb: Int
        get() = when {
            nemotronLiveModeEnabled ->
                DesertAntModel.NEMOTRON_3_5_INT8.sizeMb +
                    (if (isLocalLlmEnabled) selectedLlmModel.desertAntModel.sizeMb else 0)
            parakeetUltraModeEnabled ->
                parakeetUltraVariant.estimatedSizeMb +
                    (if (punctEnabled) selectedPunctModel.desertAntModel.sizeMb else 0) +
                    (if (isLocalLlmEnabled) selectedLlmModel.desertAntModel.sizeMb else 0)
            cohereTranscribeModeEnabled ->
                cohereTranscribeVariant.estimatedSizeMb +
                    (if (isLocalLlmEnabled) selectedLlmModel.desertAntModel.sizeMb else 0)
            parakeetReduxModeEnabled ->
                DesertAntModel.PARAKEET_REDUX.sizeMb +
                    (if (punctEnabled) selectedPunctModel.desertAntModel.sizeMb else 0) +
                    (if (isLocalLlmEnabled) selectedLlmModel.desertAntModel.sizeMb else 0)
            else ->
                (if (isRemoteVozActive) 0 else DesertAntModel.VOZ.sizeMb) +
                    (if (earEnabled && !isRemoteEarActive) DesertAntModel.EAR.sizeMb else 0) +
                    (if (punctEnabled) selectedPunctModel.desertAntModel.sizeMb else 0) +
                    (if (isLocalLlmEnabled) selectedLlmModel.desertAntModel.sizeMb else 0)
        }

    /**
     * Estimated peak app RAM in MB based on models that can ever co-reside in RAM:
     * - Nemotron Live Mode (CPU-only ONNX INT8, solo): 850 MB (+ local LLM when co-resident/staged)
     * - Parakeet Ultra (0.6B NPU / LiteRT / ONNX): scaled by quantization + optional `Punct`/`MiniLM V2` or local LLM
     * - Cohere Transcribe 2 Nano (450M ONNX CPU): scaled by quantization + optional local LLM
     * - Local `Voz` (1,187 MB weights + runtime buffers): 1,400 MB (0 MB when [isRemoteVozActive])
     * - Local `Ear` (10 MB weights + runtime buffers): +50 MB (0 MB when [isRemoteEarActive])
     * - Text cleanup stage (strictly mutually exclusive in RAM — punctuation restorers never load alongside an active LLM):
     *   - Active Local `Gemma 4 E2B` (+850 MB), OR
     *   - OpenAI API (+0 MB app RAM), OR
     *   - `Punct` (+120 MB) / `MiniLM V2` (+45 MB) when AI post-processing is disabled.
     */
    val estimatedPeakRamMb: Int
        get() = when {
            nemotronLiveModeEnabled ->
                850 + (if (isLocalLlmEnabled) selectedLlmModel.estimatedIncrementalRamMb else 0)
            parakeetUltraModeEnabled ->
                parakeetUltraVariant.estimatedSizeMb + 200 +
                    when {
                        isLocalLlmEnabled -> selectedLlmModel.estimatedIncrementalRamMb
                        isOpenAiApiEnabled -> 0
                        punctEnabled -> selectedPunctModel.estimatedIncrementalRamMb
                        else -> 0
                    }
            cohereTranscribeModeEnabled ->
                cohereTranscribeVariant.estimatedSizeMb + 200 +
                    (if (isLocalLlmEnabled) selectedLlmModel.estimatedIncrementalRamMb else 0)
            parakeetReduxModeEnabled ->
                290 +
                    when {
                        isLocalLlmEnabled -> selectedLlmModel.estimatedIncrementalRamMb
                        isOpenAiApiEnabled -> 0
                        punctEnabled -> selectedPunctModel.estimatedIncrementalRamMb
                        else -> 0
                    }
            else ->
                (if (isRemoteVozActive) 0 else 1400) +
                    (if (earEnabled && !isRemoteEarActive) 50 else 0) +
                    when {
                        isLocalLlmEnabled -> selectedLlmModel.estimatedIncrementalRamMb
                        isOpenAiApiEnabled -> 0
                        punctEnabled -> selectedPunctModel.estimatedIncrementalRamMb
                        else -> 0
                    }
        }

    fun isModelEnabled(model: DesertAntModel): Boolean = when {
        nemotronLiveModeEnabled ->
            model == DesertAntModel.NEMOTRON_3_5_INT8 ||
                (isLocalLlmEnabled && model == selectedLlmModel.desertAntModel)
        parakeetUltraModeEnabled ->
            model == DesertAntModel.PARAKEET_ULTRA ||
                (model.isPunctuationModel && punctEnabled && model == selectedPunctModel.desertAntModel) ||
                (isLocalLlmEnabled && model == selectedLlmModel.desertAntModel)
        cohereTranscribeModeEnabled ->
            model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO ||
                (isLocalLlmEnabled && model == selectedLlmModel.desertAntModel)
        parakeetReduxModeEnabled ->
            model == DesertAntModel.PARAKEET_REDUX ||
                (model.isPunctuationModel && punctEnabled && model == selectedPunctModel.desertAntModel) ||
                (isLocalLlmEnabled && model == selectedLlmModel.desertAntModel)
        else -> when (model) {
            DesertAntModel.VOZ -> !isRemoteVozActive
            DesertAntModel.EAR -> earEnabled && !isRemoteEarActive
            DesertAntModel.PUNCT,
            DesertAntModel.MINILM_V2 -> punctEnabled && model == selectedPunctModel.desertAntModel
            DesertAntModel.S1_MINI,
            DesertAntModel.CLEANUP_1,
            DesertAntModel.GEMMA_4_E2B -> isLocalLlmEnabled && model == selectedLlmModel.desertAntModel
            DesertAntModel.NEMOTRON_3_5_INT8,
            DesertAntModel.PARAKEET_ULTRA,
            DesertAntModel.COHERE_TRANSCRIBE_2_NANO,
            DesertAntModel.PARAKEET_REDUX -> false
        }
    }

    /**
     * `true` when [model] is currently required locally (`Voz` when Remote Voz API, Nemotron Live Mode,
     * Parakeet Ultra Mode, Cohere Transcribe Mode, and Parakeet Redux Mode are not active). When another STT backend
     * is active, local `Voz` is no longer required and can be deleted cleanly to reclaim 1.18 GB.
     */
    fun isModelLocallyRequired(model: DesertAntModel): Boolean =
        model == DesertAntModel.VOZ &&
            !isRemoteVozActive &&
            !nemotronLiveModeEnabled &&
            !parakeetUltraModeEnabled &&
            !cohereTranscribeModeEnabled &&
            !parakeetReduxModeEnabled

    /**
     * `true` when any cached files for [model] can safely be deleted without breaking the active
     * configuration (including local `Voz` when Remote Voz API, Nemotron Live Mode, or Parakeet Ultra is active,
     * bypassed `Punct`/`MiniLM V2` when AI post-processing handles formatting, or any disabled/inactive model).
     */
    fun canDeleteModel(model: DesertAntModel): Boolean = when {
        isModelLocallyRequired(model) -> false
        model.isPunctuationModel -> !isModelEnabled(model) || isAiPostProcessingActive
        else -> !isModelEnabled(model)
    }

    /**
     * `true` when the individual Nemotron streaming encoder for [chunkSize] can be deleted cleanly
     * without removing the active streaming window when Nemotron Live Mode is enabled.
     */
    fun canDeleteNemotronChunk(chunkSize: NemotronChunkSize): Boolean =
        !nemotronLiveModeEnabled || nemotronChunkSize != chunkSize

    /**
     * `true` when the individual Parakeet Ultra runtime/quantization [variant] can be deleted cleanly
     * without removing the currently active Parakeet Ultra variant (including protecting generic FP16
     * when `LITERT_NPU` runs via JIT fallback without a precompiled AOT binary).
     */
    fun canDeleteParakeetVariant(
        variant: ParakeetUltraVariant,
        aotSoc: ParakeetUltraAotSoc? = ParakeetUltraAotSoc.detectCurrentDevice()
    ): Boolean {
        if (!parakeetUltraModeEnabled) return true
        if (parakeetUltraVariant == variant) return false
        if (aotSoc == null &&
            setOf(variant, parakeetUltraVariant) == setOf(
                ParakeetUltraVariant.LITERT_NPU,
                ParakeetUltraVariant.LITERT_FP16
            )
        ) {
            return false
        }
        return true
    }

    /**
     * `true` when the individual Cohere Transcribe 2 Nano ONNX quantization [variant] can be deleted cleanly
     * without removing the currently active variant when Cohere Transcribe Mode is enabled.
     */
    fun canDeleteCohereVariant(variant: CohereTranscribeVariant): Boolean =
        !cohereTranscribeModeEnabled || cohereTranscribeVariant != variant

    val autoUnloadSummary: String
        get() = autoUnloadSummary(modelAutoUnloadMinutes)

    fun enabledModels(): List<DesertAntModel> = when {
        nemotronLiveModeEnabled -> buildList {
            add(DesertAntModel.NEMOTRON_3_5_INT8)
            if (isLocalLlmEnabled) add(selectedLlmModel.desertAntModel)
        }
        parakeetUltraModeEnabled -> buildList {
            add(DesertAntModel.PARAKEET_ULTRA)
            if (punctEnabled) add(selectedPunctModel.desertAntModel)
            if (isLocalLlmEnabled) add(selectedLlmModel.desertAntModel)
        }
        cohereTranscribeModeEnabled -> buildList {
            add(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
            if (isLocalLlmEnabled) add(selectedLlmModel.desertAntModel)
        }
        parakeetReduxModeEnabled -> buildList {
            add(DesertAntModel.PARAKEET_REDUX)
            if (punctEnabled) add(selectedPunctModel.desertAntModel)
            if (isLocalLlmEnabled) add(selectedLlmModel.desertAntModel)
        }
        else -> buildList {
            if (!isRemoteVozActive) add(DesertAntModel.VOZ)
            if (earEnabled && !isRemoteEarActive) add(DesertAntModel.EAR)
            if (punctEnabled) add(selectedPunctModel.desertAntModel)
            if (isLocalLlmEnabled) add(selectedLlmModel.desertAntModel)
        }
    }

    /**
     * Local models required by the user's selected mode flags during startup/onboarding, even
     * before remote API URLs and keys are filled in, so API-mode selections require zero
     * downloadable local LLM weights.
     */
    fun plannedLocalModels(): List<DesertAntModel> = when {
        nemotronLiveModeEnabled -> buildList {
            add(DesertAntModel.NEMOTRON_3_5_INT8)
            if (gemmaEnabled && llmProvider == LlmProviderMode.LOCAL) {
                add(selectedLlmModel.desertAntModel)
            }
        }
        parakeetUltraModeEnabled -> buildList {
            add(DesertAntModel.PARAKEET_ULTRA)
            if (punctEnabled) add(selectedPunctModel.desertAntModel)
            if (gemmaEnabled && llmProvider == LlmProviderMode.LOCAL) {
                add(selectedLlmModel.desertAntModel)
            }
        }
        cohereTranscribeModeEnabled -> buildList {
            add(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
            if (gemmaEnabled && llmProvider == LlmProviderMode.LOCAL) {
                add(selectedLlmModel.desertAntModel)
            }
        }
        parakeetReduxModeEnabled -> buildList {
            add(DesertAntModel.PARAKEET_REDUX)
            if (punctEnabled) add(selectedPunctModel.desertAntModel)
            if (gemmaEnabled && llmProvider == LlmProviderMode.LOCAL) {
                add(selectedLlmModel.desertAntModel)
            }
        }
        else -> buildList {
            if (!remoteVozEnabled) add(DesertAntModel.VOZ)
            if (earEnabled && !remoteEarEnabled) add(DesertAntModel.EAR)
            if (punctEnabled) add(selectedPunctModel.desertAntModel)
            if (gemmaEnabled && llmProvider == LlmProviderMode.LOCAL) {
                add(selectedLlmModel.desertAntModel)
            }
        }
    }

    /**
     * Estimated peak local RAM (MB) matching [plannedLocalModels] before API credentials are entered.
     */
    fun plannedPeakRamMb(): Int = when {
        nemotronLiveModeEnabled ->
            850 + if (gemmaEnabled && llmProvider == LlmProviderMode.LOCAL) {
                selectedLlmModel.estimatedIncrementalRamMb
            } else {
                0
            }
        parakeetUltraModeEnabled ->
            parakeetUltraVariant.estimatedSizeMb + 200 +
                when {
                    gemmaEnabled && llmProvider == LlmProviderMode.LOCAL ->
                        selectedLlmModel.estimatedIncrementalRamMb
                    punctEnabled && !gemmaEnabled -> selectedPunctModel.estimatedIncrementalRamMb
                    else -> 0
                }
        cohereTranscribeModeEnabled ->
            cohereTranscribeVariant.estimatedSizeMb + 200 +
                if (gemmaEnabled && llmProvider == LlmProviderMode.LOCAL) {
                    selectedLlmModel.estimatedIncrementalRamMb
                } else {
                    0
                }
        parakeetReduxModeEnabled ->
            290 +
                when {
                    gemmaEnabled && llmProvider == LlmProviderMode.LOCAL ->
                        selectedLlmModel.estimatedIncrementalRamMb
                    punctEnabled && !gemmaEnabled -> selectedPunctModel.estimatedIncrementalRamMb
                    else -> 0
                }
        else ->
            (if (!remoteVozEnabled) 1400 else 0) +
                (if (earEnabled && !remoteEarEnabled) 50 else 0) +
                when {
                    gemmaEnabled && llmProvider == LlmProviderMode.LOCAL ->
                        selectedLlmModel.estimatedIncrementalRamMb
                    punctEnabled && !gemmaEnabled -> selectedPunctModel.estimatedIncrementalRamMb
                    else -> 0
                }
    }

    companion object {
        const val PREFS_NAME = "openflow_model_settings"
        const val KEY_EAR_ENABLED = "ear_enabled"
        const val KEY_PUNCT_ENABLED = "punct_enabled"
        const val KEY_SELECTED_PUNCT_MODEL = "selected_punct_model"
        const val KEY_GEMMA_ENABLED = "gemma_enabled"
        const val KEY_SELECTED_LLM_MODEL = "selected_llm_model"
        const val KEY_S1_MINI_STYLING = "s1_mini_styling"
        const val KEY_S1_MINI_STRUCTURE = "s1_mini_structure"
        const val KEY_S1_MINI_CONTEXT_MODE = "s1_mini_context_mode"
        const val KEY_CLEANUP_1_TONE = "cleanup_1_tone"
        const val KEY_S1_MINI_DEFAULT_MIGRATED = "s1_mini_default_migrated_v1"
        const val KEY_GEMMA_DISABLE_THINKING = "gemma_disable_thinking"
        const val KEY_GEMMA_ADAPTIVE_THINKING = "gemma_adaptive_thinking"
        const val KEY_LOCAL_THINKING_EFFORT = "local_thinking_effort"
        const val KEY_LOCAL_LLM_CHUNKING_ENABLED = "local_llm_chunking_enabled"
        const val KEY_GEMMA_PROMPT_PRESET = "gemma_prompt_preset"
        const val KEY_GEMMA_CUSTOM_PROMPT = "gemma_custom_prompt"
        const val KEY_LLM_PROVIDER = "llm_provider"
        const val KEY_OPENAI_BASE_URL = "openai_base_url"
        const val KEY_OPENAI_API_KEY = "openai_api_key"
        const val KEY_OPENAI_MODEL = "openai_model"
        const val KEY_OPENAI_TIMEOUT_SECONDS = "openai_timeout_seconds"
        const val KEY_OPENAI_THINKING_EFFORT = "openai_thinking_effort"
        const val KEY_OPENAI_CUSTOM_REASONING_EFFORT = "openai_custom_reasoning_effort"
        const val KEY_OPENAI_CHUNKING_ENABLED = "openai_chunking_enabled"
        const val KEY_REMOTE_VOZ_ENABLED = "remote_voz_enabled"
        const val KEY_REMOTE_VOZ_BASE_URL = "remote_voz_base_url"
        const val KEY_REMOTE_VOZ_API_KEY = "remote_voz_api_key"
        const val KEY_REMOTE_VOZ_MODEL = "remote_voz_model"
        const val KEY_REMOTE_VOZ_TIMEOUT_SECONDS = "remote_voz_timeout_seconds"
        const val KEY_REMOTE_EAR_ENABLED = "remote_ear_enabled"
        const val KEY_REMOTE_EAR_USE_SAME_ENDPOINT = "remote_ear_use_same_endpoint"
        const val KEY_REMOTE_EAR_BASE_URL = "remote_ear_base_url"
        const val KEY_REMOTE_EAR_API_KEY = "remote_ear_api_key"
        const val KEY_REMOTE_EAR_MODEL = "remote_ear_model"
        const val KEY_REMOTE_EAR_TIMEOUT_SECONDS = "remote_ear_timeout_seconds"
        const val KEY_PREFERRED_LANGUAGE = "preferred_language"
        const val KEY_CUSTOM_VOCABULARY = "custom_vocabulary"
        const val KEY_HARDWARE_ACCELERATOR = "hardware_accelerator"
        const val KEY_MODEL_AUTO_UNLOAD_MINUTES = "model_auto_unload_minutes"
        const val KEY_NEMOTRON_LIVE_MODE_ENABLED = "nemotron_live_mode_enabled"
        const val KEY_NEMOTRON_CHUNK_SIZE = "nemotron_chunk_size"
        const val KEY_NEMOTRON_AUTO_LANGUAGE = "nemotron_auto_language"
        const val KEY_NEMOTRON_LIVE_PREVIEW_IN_BUBBLE = "nemotron_live_preview_in_bubble"
        const val KEY_PARAKEET_ULTRA_MODE_ENABLED = "parakeet_ultra_mode_enabled"
        const val KEY_PARAKEET_ULTRA_VARIANT = "parakeet_ultra_variant"
        const val KEY_COHERE_TRANSCRIBE_MODE_ENABLED = "cohere_transcribe_mode_enabled"
        const val KEY_COHERE_TRANSCRIBE_VARIANT = "cohere_transcribe_variant"
        const val KEY_COHERE_TRANSCRIPT_MODE = "cohere_transcript_mode"
        const val KEY_COHERE_VERBATIM_DEFAULT_MIGRATED = "cohere_verbatim_default_migrated"
        const val KEY_COHERE_AUTO_LANGUAGE = "cohere_auto_language"
        const val KEY_COHERE_LANGUAGE = "cohere_language"
        const val KEY_PARAKEET_REDUX_MODE_ENABLED = "parakeet_redux_mode_enabled"
        const val KEY_EXPERIMENTAL_ON_DEVICE_NPU_COMPILER = "experimental_on_device_npu_compiler"
        const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"

        const val DEFAULT_MODEL_AUTO_UNLOAD_MINUTES = 5
        const val AUTO_UNLOAD_IMMEDIATELY = 0
        const val AUTO_UNLOAD_NEVER = -1

        /**
         * Selectable idle auto-unload presets in minutes (`0` = unload immediately after dictation,
         * `-1` = keep loaded until Android OS requests memory).
         */
        val AUTO_UNLOAD_OPTIONS_MINUTES: List<Int> = listOf(0, 1, 2, 5, 10, 15, 30, -1)

        fun sanitizeAutoUnloadMinutes(raw: Int): Int {
            return when {
                raw == AUTO_UNLOAD_NEVER -> AUTO_UNLOAD_NEVER
                raw in 0..120 -> raw
                else -> DEFAULT_MODEL_AUTO_UNLOAD_MINUTES
            }
        }

        fun autoUnloadChipLabel(minutes: Int): String = when (minutes) {
            AUTO_UNLOAD_IMMEDIATELY -> "Immediately"
            AUTO_UNLOAD_NEVER -> "Never"
            else -> "${minutes}m"
        }

        fun autoUnloadSummary(minutes: Int): String = when (minutes) {
            AUTO_UNLOAD_IMMEDIATELY ->
                "Unloads immediately after dictation."
            AUTO_UNLOAD_NEVER ->
                "Stays in RAM until Unload is tapped."
            1 ->
                "Unloads after 1 min idle."
            else ->
                "Unloads after $minutes min idle."
        }

        fun defaultPreferredLanguage(): String {
            val systemLang = Locale.getDefault().language.lowercase(Locale.ROOT)
            return if (systemLang in Voz.supportedLanguages) systemLang else "en"
        }

        fun getPreferences(context: Context): SharedPreferences {
            return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }

        internal fun shouldMigrateDefaultLlmToS1Mini(
            alreadyMigrated: Boolean,
            rawSelectedId: String?,
            gemmaEnabled: Boolean,
            gemmaDownloaded: Boolean
        ): Boolean {
            if (alreadyMigrated) return false
            if (rawSelectedId.isNullOrBlank()) return true
            return rawSelectedId.equals(LlmModelChoice.GEMMA_4_E2B.id, ignoreCase = true) &&
                !gemmaEnabled &&
                !gemmaDownloaded
        }

        fun load(context: Context): ModelSettings {
            val prefs = getPreferences(context)
            val defaultLang = defaultPreferredLanguage()
            val rawLang = prefs.getString(KEY_PREFERRED_LANGUAGE, defaultLang) ?: defaultLang
            val sanitizedLang = if (rawLang in Voz.supportedLanguages) rawLang else defaultLang

            val vocabJson = prefs.getString(KEY_CUSTOM_VOCABULARY, null)
            val vocabList = parseVocabularyJson(vocabJson)
            val accel = HardwareAccelerator.fromId(
                prefs.getString(KEY_HARDWARE_ACCELERATOR, HardwareAccelerator.AUTO.id)
            )
            val preset = GemmaPromptPreset.fromId(
                prefs.getString(KEY_GEMMA_PROMPT_PRESET, GemmaPromptPreset.CLEAN_AND_POLISH.id)
            )
            val customPrompt = prefs.getString(KEY_GEMMA_CUSTOM_PROMPT, "") ?: ""
            val llmProvider = LlmProviderMode.fromId(
                prefs.getString(KEY_LLM_PROVIDER, LlmProviderMode.LOCAL.id)
            )
            val openAiBaseUrl = (prefs.getString(
                KEY_OPENAI_BASE_URL,
                com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_BASE_URL
            ) ?: com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_BASE_URL).trim()
            val openAiApiKey = prefs.getString(KEY_OPENAI_API_KEY, "") ?: ""
            val openAiModel = (prefs.getString(
                KEY_OPENAI_MODEL,
                com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_MODEL
            ) ?: com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_MODEL).trim()
            val openAiTimeoutSeconds = prefs.getInt(
                KEY_OPENAI_TIMEOUT_SECONDS,
                com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_TIMEOUT_SECONDS
            ).coerceIn(5, 90)
            val openAiThinkingEffort = LlmThinkingEffort.fromId(
                prefs.getString(KEY_OPENAI_THINKING_EFFORT, LlmThinkingEffort.DEFAULT.id)
            )
            val openAiCustomReasoningEffort = (prefs.getString(KEY_OPENAI_CUSTOM_REASONING_EFFORT, "") ?: "").trim()
            val openAiChunkingEnabled = prefs.getBoolean(KEY_OPENAI_CHUNKING_ENABLED, false)
            val localThinkingEffort = LlmThinkingEffort.fromLocalId(
                prefs.getString(KEY_LOCAL_THINKING_EFFORT, LlmThinkingEffort.MEDIUM.id)
            )
            val localLlmChunkingEnabled = prefs.getBoolean(KEY_LOCAL_LLM_CHUNKING_ENABLED, true)
            val remoteVozEnabled = prefs.getBoolean(KEY_REMOTE_VOZ_ENABLED, false)
            val remoteVozBaseUrl = (prefs.getString(KEY_REMOTE_VOZ_BASE_URL, "") ?: "").trim()
            val remoteVozApiKey = prefs.getString(KEY_REMOTE_VOZ_API_KEY, "") ?: ""
            val remoteVozModel = (prefs.getString(
                KEY_REMOTE_VOZ_MODEL,
                com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_REMOTE_VOZ_MODEL
            ) ?: com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_REMOTE_VOZ_MODEL).trim()
            val remoteVozTimeoutSeconds = prefs.getInt(
                KEY_REMOTE_VOZ_TIMEOUT_SECONDS,
                com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_AUDIO_TIMEOUT_SECONDS
            ).coerceIn(5, 120)
            val remoteEarEnabled = prefs.getBoolean(KEY_REMOTE_EAR_ENABLED, false)
            val remoteEarUseSameEndpoint = prefs.getBoolean(KEY_REMOTE_EAR_USE_SAME_ENDPOINT, true)
            val remoteEarBaseUrl = (prefs.getString(KEY_REMOTE_EAR_BASE_URL, "") ?: "").trim()
            val remoteEarApiKey = prefs.getString(KEY_REMOTE_EAR_API_KEY, "") ?: ""
            val remoteEarModel = (prefs.getString(
                KEY_REMOTE_EAR_MODEL,
                com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_REMOTE_EAR_MODEL
            ) ?: com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_REMOTE_EAR_MODEL).trim()
            val remoteEarTimeoutSeconds = prefs.getInt(
                KEY_REMOTE_EAR_TIMEOUT_SECONDS,
                com.voicebubble.openflow.core.speech.OpenAiCompatibleClient.DEFAULT_AUDIO_TIMEOUT_SECONDS
            ).coerceIn(5, 120)
            val rawGemmaEnabled = prefs.getBoolean(KEY_GEMMA_ENABLED, false)
            val legacyLocalBackend = prefs.getString("local_llm_backend", null)
            val migratedFromSystemNano = legacyLocalBackend.equals("gemini_nano", ignoreCase = true)
            val rawSelectedId = prefs.getString(KEY_SELECTED_LLM_MODEL, null)
            val hasValidExplicitModel = LlmModelChoice.isSupportedId(rawSelectedId)
            val migratedFromRemovedModel = !rawSelectedId.isNullOrBlank() && !hasValidExplicitModel
            val s1DefaultAlreadyMigrated = prefs.getBoolean(KEY_S1_MINI_DEFAULT_MIGRATED, false)
            val shouldMigrateToS1 = if (!s1DefaultAlreadyMigrated) {
                val gemmaDownloaded = DesertAntModelStorage.isModelDownloaded(context, DesertAntModel.GEMMA_4_E2B)
                shouldMigrateDefaultLlmToS1Mini(
                    alreadyMigrated = false,
                    rawSelectedId = rawSelectedId,
                    gemmaEnabled = rawGemmaEnabled,
                    gemmaDownloaded = gemmaDownloaded
                )
            } else {
                false
            }
            val selectedLlm = when {
                shouldMigrateToS1 -> LlmModelChoice.S1_MINI
                hasValidExplicitModel -> LlmModelChoice.fromId(rawSelectedId)
                else -> LlmModelChoice.S1_MINI
            }
            val resolvedDisableThinking = when {
                shouldMigrateToS1 -> selectedLlm.defaultDisableThinking
                hasValidExplicitModel -> prefs.getBoolean(KEY_GEMMA_DISABLE_THINKING, selectedLlm.defaultDisableThinking)
                else -> selectedLlm.defaultDisableThinking
            }
            val gemmaEnabled = when {
                migratedFromSystemNano && rawGemmaEnabled && llmProvider == LlmProviderMode.LOCAL -> false
                migratedFromRemovedModel && rawGemmaEnabled && llmProvider == LlmProviderMode.LOCAL ->
                    DesertAntModelStorage.isModelDownloaded(context, selectedLlm.desertAntModel)
                else -> rawGemmaEnabled
            }
            if (migratedFromRemovedModel ||
                !s1DefaultAlreadyMigrated ||
                legacyLocalBackend != null ||
                prefs.contains("gemini_nano_variant") ||
                prefs.contains("gemini_nano_auto_fallback")
            ) {
                val editor = prefs.edit()
                    .remove("local_llm_backend")
                    .remove("gemini_nano_variant")
                    .remove("gemini_nano_auto_fallback")
                    .putBoolean(KEY_S1_MINI_DEFAULT_MIGRATED, true)
                if (migratedFromRemovedModel || shouldMigrateToS1) {
                    editor.putString(KEY_SELECTED_LLM_MODEL, selectedLlm.id)
                    editor.putBoolean(KEY_GEMMA_DISABLE_THINKING, resolvedDisableThinking)
                }
                editor.putBoolean(KEY_GEMMA_ENABLED, gemmaEnabled).apply()
            }

            val autoUnloadMinutes = sanitizeAutoUnloadMinutes(
                prefs.getInt(KEY_MODEL_AUTO_UNLOAD_MINUTES, DEFAULT_MODEL_AUTO_UNLOAD_MINUTES)
            )

            val nemotronEnabled = prefs.getBoolean(KEY_NEMOTRON_LIVE_MODE_ENABLED, false)
            val parakeetEnabled = !nemotronEnabled && prefs.getBoolean(KEY_PARAKEET_ULTRA_MODE_ENABLED, false)
            val cohereEnabled = !nemotronEnabled && !parakeetEnabled &&
                prefs.getBoolean(KEY_COHERE_TRANSCRIBE_MODE_ENABLED, false)
            val parakeetReduxEnabled = !nemotronEnabled && !parakeetEnabled && !cohereEnabled &&
                prefs.getBoolean(KEY_PARAKEET_REDUX_MODE_ENABLED, false)
            val rawCohereLang = prefs.getString(KEY_COHERE_LANGUAGE, defaultCohereLanguage()) ?: defaultCohereLanguage()
            val sanitizedCohereLang = if (rawCohereLang in COHERE_SUPPORTED_LANGUAGES) rawCohereLang else defaultCohereLanguage()
            val cohereTranscriptMode = if (!prefs.getBoolean(KEY_COHERE_VERBATIM_DEFAULT_MIGRATED, false)) {
                prefs.edit()
                    .putString(KEY_COHERE_TRANSCRIPT_MODE, CohereTranscriptMode.VERBATIM.id)
                    .putBoolean(KEY_COHERE_VERBATIM_DEFAULT_MIGRATED, true)
                    .apply()
                CohereTranscriptMode.VERBATIM
            } else {
                CohereTranscriptMode.fromId(
                    prefs.getString(KEY_COHERE_TRANSCRIPT_MODE, CohereTranscriptMode.VERBATIM.id)
                )
            }
            val s1MiniStyling = S1MiniStyling.fromId(
                prefs.getString(KEY_S1_MINI_STYLING, S1MiniStyling.SEMI_FORMAL.id)
            )
            val s1MiniStructure = S1MiniStructure.fromId(
                prefs.getString(KEY_S1_MINI_STRUCTURE, S1MiniStructure.PROSE.id)
            )
            val s1MiniContextMode = S1MiniContextMode.fromId(
                prefs.getString(KEY_S1_MINI_CONTEXT_MODE, S1MiniContextMode.AUTO.id)
            )
            val cleanup1Tone = Cleanup1Tone.fromId(
                prefs.getString(KEY_CLEANUP_1_TONE, Cleanup1Tone.AUTO.id)
            )

            return ModelSettings(
                earEnabled = prefs.getBoolean(KEY_EAR_ENABLED, true),
                punctEnabled = prefs.getBoolean(KEY_PUNCT_ENABLED, false),
                selectedPunctModel = PunctuationModelChoice.fromId(
                    prefs.getString(KEY_SELECTED_PUNCT_MODEL, PunctuationModelChoice.PUNCT.id)
                ),
                gemmaEnabled = gemmaEnabled,
                selectedLlmModel = selectedLlm,
                s1MiniStyling = s1MiniStyling,
                s1MiniStructure = s1MiniStructure,
                s1MiniContextMode = s1MiniContextMode,
                cleanup1Tone = cleanup1Tone,
                gemmaDisableThinking = resolvedDisableThinking,
                gemmaAdaptiveThinking = prefs.getBoolean(KEY_GEMMA_ADAPTIVE_THINKING, true),
                localThinkingEffort = localThinkingEffort,
                localLlmChunkingEnabled = localLlmChunkingEnabled,
                gemmaPromptPreset = preset,
                gemmaCustomPrompt = customPrompt,
                llmProvider = llmProvider,
                openAiBaseUrl = openAiBaseUrl,
                openAiApiKey = openAiApiKey,
                openAiModel = openAiModel,
                openAiTimeoutSeconds = openAiTimeoutSeconds,
                openAiThinkingEffort = openAiThinkingEffort,
                openAiCustomReasoningEffort = openAiCustomReasoningEffort,
                openAiChunkingEnabled = openAiChunkingEnabled,
                remoteVozEnabled = remoteVozEnabled,
                remoteVozBaseUrl = remoteVozBaseUrl,
                remoteVozApiKey = remoteVozApiKey,
                remoteVozModel = remoteVozModel,
                remoteVozTimeoutSeconds = remoteVozTimeoutSeconds,
                remoteEarEnabled = remoteEarEnabled,
                remoteEarUseSameEndpoint = remoteEarUseSameEndpoint,
                remoteEarBaseUrl = remoteEarBaseUrl,
                remoteEarApiKey = remoteEarApiKey,
                remoteEarModel = remoteEarModel,
                remoteEarTimeoutSeconds = remoteEarTimeoutSeconds,
                preferredLanguage = sanitizedLang,
                customVocabulary = vocabList,
                hardwareAccelerator = accel,
                modelAutoUnloadMinutes = autoUnloadMinutes,
                nemotronLiveModeEnabled = nemotronEnabled,
                nemotronChunkSize = NemotronChunkSize.fromId(
                    prefs.getString(KEY_NEMOTRON_CHUNK_SIZE, NemotronChunkSize.MS_560.id)
                ),
                nemotronAutoLanguage = prefs.getBoolean(KEY_NEMOTRON_AUTO_LANGUAGE, true),
                nemotronLivePreviewInBubble = prefs.getBoolean(KEY_NEMOTRON_LIVE_PREVIEW_IN_BUBBLE, false),
                parakeetUltraModeEnabled = parakeetEnabled,
                parakeetUltraVariant = ParakeetUltraVariant.fromId(
                    prefs.getString(KEY_PARAKEET_ULTRA_VARIANT, ParakeetUltraVariant.LITERT_NPU.id)
                ),
                cohereTranscribeModeEnabled = cohereEnabled,
                cohereTranscribeVariant = CohereTranscribeVariant.fromId(
                    prefs.getString(KEY_COHERE_TRANSCRIBE_VARIANT, CohereTranscribeVariant.ONNX_INT8.id)
                ),
                cohereTranscriptMode = cohereTranscriptMode,
                cohereAutoLanguage = prefs.getBoolean(KEY_COHERE_AUTO_LANGUAGE, true),
                cohereLanguage = sanitizedCohereLang,
                parakeetReduxModeEnabled = parakeetReduxEnabled,
                experimentalOnDeviceNpuCompilerEnabled = prefs.getBoolean(
                    KEY_EXPERIMENTAL_ON_DEVICE_NPU_COMPILER,
                    false
                )
            )
        }

        fun save(context: Context, settings: ModelSettings) {
            val sanitizedVocab = settings.customVocabulary
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()

            val jsonArray = JSONArray()
            sanitizedVocab.forEach { jsonArray.put(it) }

            val validLang = if (settings.preferredLanguage in Voz.supportedLanguages) {
                settings.preferredLanguage
            } else {
                defaultPreferredLanguage()
            }
            val validCohereLang = if (settings.cohereLanguage in COHERE_SUPPORTED_LANGUAGES) {
                settings.cohereLanguage
            } else {
                defaultCohereLanguage()
            }
            val validAutoUnload = sanitizeAutoUnloadMinutes(settings.modelAutoUnloadMinutes)
            val nemotronActive = settings.nemotronLiveModeEnabled
            val parakeetActive = !nemotronActive && settings.parakeetUltraModeEnabled
            val cohereActive = !nemotronActive && !parakeetActive && settings.cohereTranscribeModeEnabled
            val parakeetReduxActive = !nemotronActive && !parakeetActive && !cohereActive && settings.parakeetReduxModeEnabled

            getPreferences(context).edit()
                .putBoolean(KEY_EAR_ENABLED, settings.earEnabled)
                .putBoolean(KEY_PUNCT_ENABLED, settings.punctEnabled)
                .putString(KEY_SELECTED_PUNCT_MODEL, settings.selectedPunctModel.id)
                .putBoolean(KEY_GEMMA_ENABLED, settings.gemmaEnabled)
                .putString(KEY_SELECTED_LLM_MODEL, settings.selectedLlmModel.id)
                .putString(KEY_S1_MINI_STYLING, settings.s1MiniStyling.id)
                .putString(KEY_S1_MINI_STRUCTURE, settings.s1MiniStructure.id)
                .putString(KEY_S1_MINI_CONTEXT_MODE, settings.s1MiniContextMode.id)
                .putString(KEY_CLEANUP_1_TONE, settings.cleanup1Tone.id)
                .putBoolean(KEY_S1_MINI_DEFAULT_MIGRATED, true)
                .putBoolean(KEY_GEMMA_DISABLE_THINKING, settings.gemmaDisableThinking)
                .putBoolean(KEY_GEMMA_ADAPTIVE_THINKING, settings.gemmaAdaptiveThinking)
                .putString(KEY_LOCAL_THINKING_EFFORT, settings.localThinkingEffort.id)
                .putBoolean(KEY_LOCAL_LLM_CHUNKING_ENABLED, settings.localLlmChunkingEnabled)
                .putString(KEY_GEMMA_PROMPT_PRESET, settings.gemmaPromptPreset.id)
                .putString(KEY_GEMMA_CUSTOM_PROMPT, settings.gemmaCustomPrompt)
                .putString(KEY_LLM_PROVIDER, settings.llmProvider.id)
                .putString(KEY_OPENAI_BASE_URL, settings.openAiBaseUrl.trim())
                .putString(KEY_OPENAI_API_KEY, settings.openAiApiKey.trim())
                .putString(KEY_OPENAI_MODEL, settings.openAiModel.trim())
                .putInt(KEY_OPENAI_TIMEOUT_SECONDS, settings.openAiTimeoutSeconds.coerceIn(5, 90))
                .putString(KEY_OPENAI_THINKING_EFFORT, settings.openAiThinkingEffort.id)
                .putString(KEY_OPENAI_CUSTOM_REASONING_EFFORT, settings.openAiCustomReasoningEffort.trim())
                .putBoolean(KEY_OPENAI_CHUNKING_ENABLED, settings.openAiChunkingEnabled)
                .putBoolean(KEY_REMOTE_VOZ_ENABLED, settings.remoteVozEnabled)
                .putString(KEY_REMOTE_VOZ_BASE_URL, settings.remoteVozBaseUrl.trim())
                .putString(KEY_REMOTE_VOZ_API_KEY, settings.remoteVozApiKey.trim())
                .putString(KEY_REMOTE_VOZ_MODEL, settings.remoteVozModel.trim())
                .putInt(KEY_REMOTE_VOZ_TIMEOUT_SECONDS, settings.remoteVozTimeoutSeconds.coerceIn(5, 120))
                .putBoolean(KEY_REMOTE_EAR_ENABLED, settings.remoteEarEnabled)
                .putBoolean(KEY_REMOTE_EAR_USE_SAME_ENDPOINT, settings.remoteEarUseSameEndpoint)
                .putString(KEY_REMOTE_EAR_BASE_URL, settings.remoteEarBaseUrl.trim())
                .putString(KEY_REMOTE_EAR_API_KEY, settings.remoteEarApiKey.trim())
                .putString(KEY_REMOTE_EAR_MODEL, settings.remoteEarModel.trim())
                .putInt(KEY_REMOTE_EAR_TIMEOUT_SECONDS, settings.remoteEarTimeoutSeconds.coerceIn(5, 120))
                .putString(KEY_PREFERRED_LANGUAGE, validLang)
                .putString(KEY_CUSTOM_VOCABULARY, jsonArray.toString())
                .putString(KEY_HARDWARE_ACCELERATOR, settings.hardwareAccelerator.id)
                .putInt(KEY_MODEL_AUTO_UNLOAD_MINUTES, validAutoUnload)
                .putBoolean(KEY_NEMOTRON_LIVE_MODE_ENABLED, nemotronActive)
                .putString(KEY_NEMOTRON_CHUNK_SIZE, settings.nemotronChunkSize.id)
                .putBoolean(KEY_NEMOTRON_AUTO_LANGUAGE, settings.nemotronAutoLanguage)
                .putBoolean(KEY_NEMOTRON_LIVE_PREVIEW_IN_BUBBLE, settings.nemotronLivePreviewInBubble)
                .putBoolean(KEY_PARAKEET_ULTRA_MODE_ENABLED, parakeetActive)
                .putString(KEY_PARAKEET_ULTRA_VARIANT, settings.parakeetUltraVariant.id)
                .putBoolean(KEY_COHERE_TRANSCRIBE_MODE_ENABLED, cohereActive)
                .putString(KEY_COHERE_TRANSCRIBE_VARIANT, settings.cohereTranscribeVariant.id)
                .putString(KEY_COHERE_TRANSCRIPT_MODE, settings.cohereTranscriptMode.id)
                .putBoolean(KEY_COHERE_VERBATIM_DEFAULT_MIGRATED, true)
                .putBoolean(KEY_COHERE_AUTO_LANGUAGE, settings.cohereAutoLanguage)
                .putString(KEY_COHERE_LANGUAGE, validCohereLang)
                .putBoolean(KEY_PARAKEET_REDUX_MODE_ENABLED, parakeetReduxActive)
                .putBoolean(KEY_EXPERIMENTAL_ON_DEVICE_NPU_COMPILER, settings.experimentalOnDeviceNpuCompilerEnabled)
                .apply()
        }

        fun setOnboardingCompleted(context: Context, completed: Boolean) {
            getPreferences(context).edit()
                .putBoolean(KEY_ONBOARDING_COMPLETED, completed)
                .apply()
        }

        fun isOnboardingCompleted(context: Context): Boolean {
            return getPreferences(context).getBoolean(KEY_ONBOARDING_COMPLETED, false)
        }

        private fun parseVocabularyJson(rawJson: String?): List<String> {
            if (rawJson.isNullOrBlank()) return emptyList()
            return try {
                val array = JSONArray(rawJson)
                buildList {
                    for (i in 0 until array.length()) {
                        val term = array.optString(i, "").trim()
                        if (term.isNotEmpty()) {
                            add(term)
                        }
                    }
                }.distinct()
            } catch (_: Exception) {
                emptyList()
            }
        }

        val COHERE_SUPPORTED_LANGUAGES: List<String>
            get() = com.voicebubble.openflow.settings.COHERE_SUPPORTED_LANGUAGES

        fun languageDisplayName(isoCode: String): String {
            val locale = Locale(isoCode)
            val display = locale.getDisplayLanguage(Locale.getDefault())
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
            return if (display.isNotBlank() && !display.equals(isoCode, ignoreCase = true)) {
                "$display ($isoCode)"
            } else {
                isoCode.uppercase(Locale.ROOT)
            }
        }
    }
}

/**
 * Helper object for checking on-disk model cache status in O(1) time without spawning native
 * JNI handles, managing verified artifact stamps, and deleting inactive model files on disk.
 */
object DesertAntModelStorage {

    private const val VERIFIED_STAMP_FILE = ".openflow_verified"

    private val MODEL_REVISIONS = mapOf(
        DesertAntModel.VOZ to "v0.4.0",
        DesertAntModel.EAR to "v0.2.0",
        DesertAntModel.PUNCT to "v1.0.0",
        DesertAntModel.MINILM_V2 to "v1.0.0",
        DesertAntModel.S1_MINI to "v1.0.0",
        DesertAntModel.CLEANUP_1 to "v1.0.0",
        DesertAntModel.GEMMA_4_E2B to "v1.0.0",
        DesertAntModel.NEMOTRON_3_5_INT8 to "v1.0.0",
        DesertAntModel.PARAKEET_ULTRA to "v1.0.0",
        DesertAntModel.COHERE_TRANSCRIBE_2_NANO to "v1.0.0",
        DesertAntModel.PARAKEET_REDUX to "v1.0.0"
    )

    // In-memory cache of (targetDir.absolutePath -> (lastModifiedSum, sizeSum)) for verified model directories
    // so repeated per-chunk / per-UI checks avoid redundant disk stat() syscalls when nothing on disk changed.
    private val directoryCompleteCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Long>>()

    private val _storageVersion = MutableStateFlow(0)
    val storageVersion: StateFlow<Int> = _storageVersion.asStateFlow()

    internal fun notifyStorageChanged() {
        _storageVersion.value = _storageVersion.value + 1
    }

    @Volatile
    private var bundledExtractionChecked = false

    @Volatile
    private var legacyModelsCleanedUp = false

    internal val REMOVED_LEGACY_MODEL_IDS: List<String> = listOf(
        "clear",
        "uhm",
        "qwen3_0_6b_lite",
        "qwen3_0_6b",
        "qwen3_1_7b",
        "lfm3_1_7b",
        "qwen2_5_1_5b",
        "minicpm5_2b",
        "smollm3_3b",
        "granite4_micro",
        "ministral3_3b",
        "gemma4_e4b",
        "granite4_1_3b",
        "qwen3_4b_instruct_2507",
        "granite4_2_3b",
        "qwen3_4b"
    )

    fun modelRevision(model: DesertAntModel): String {
        return MODEL_REVISIONS.getValue(model)
    }

    fun modelCacheRoot(context: Context, model: DesertAntModel): File {
        return File(context.applicationContext.cacheDir, "desert-ant-models/${model.id}")
    }

    fun modelRevisionDir(context: Context, model: DesertAntModel): File {
        return File(modelCacheRoot(context, model), modelRevision(model))
    }

    /**
     * Automatically removes any leftover deprecated model directories and compiled LiteRT-LM caches
     * from previous releases to reclaim device storage.
     */
    fun cleanupLegacyRemovedModels(context: Context) {
        if (legacyModelsCleanedUp) return
        legacyModelsCleanedUp = true
        val cacheDir = context.applicationContext.cacheDir
        cleanupLegacyRemovedModelsInDirectory(File(cacheDir, "desert-ant-models"))
        cleanupLegacyRemovedModelsInDirectory(File(cacheDir, "litert_llm_cache"))
    }

    internal fun cleanupLegacyRemovedModelsInDirectory(modelsBase: File): Int {
        var removedCount = 0
        try {
            if (modelsBase.exists()) {
                for (legacyId in REMOVED_LEGACY_MODEL_IDS) {
                    val dir = File(modelsBase, legacyId)
                    if (dir.exists() && dir.deleteRecursively()) {
                        removedCount++
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return removedCount
    }

    /**
     * If this APK is the Offline-Bundled build containing pre-packaged model files under
     * `assets/desert-ant-models/`, extracts any missing model files and `.dal-meta/manifest`
     * into `context.cacheDir/desert-ant-models/<id>/<revision>` automatically.
     */
    fun ensureBundledModelsExtracted(context: Context) {
        if (bundledExtractionChecked && legacyModelsCleanedUp) return
        ensureBundledModelsExtractedSynchronized(context)
    }

    @Synchronized
    private fun ensureBundledModelsExtractedSynchronized(context: Context) {
        cleanupLegacyRemovedModels(context)
        if (bundledExtractionChecked) return
        val appContext = context.applicationContext
        val assetManager = appContext.assets
        try {
            val bundledModels = assetManager.list("desert-ant-models") ?: emptyArray()
            if (bundledModels.isEmpty()) {
                bundledExtractionChecked = true
                return
            }
            for ((model, rev) in MODEL_REVISIONS) {
                if (model.id !in bundledModels) continue
                val assetBase = "desert-ant-models/${model.id}/$rev"
                val assetFiles = assetManager.list(assetBase) ?: emptyArray()
                if (assetFiles.isEmpty()) continue

                val targetDir = File(modelCacheRoot(appContext, model), rev)
                val targetManifest = File(File(targetDir, ".dal-meta"), "manifest")
                if (targetManifest.exists() && targetManifest.length() > 0L) {
                    continue
                }

                targetDir.mkdirs()
                var hasDalMeta = false
                for (entry in assetFiles) {
                    if (entry == "dal_meta") {
                        hasDalMeta = true
                    } else {
                        val outFile = File(targetDir, entry)
                        if (!outFile.exists() || outFile.length() == 0L) {
                            val tempFile = File(targetDir, "$entry.part")
                            assetManager.open("$assetBase/$entry").use { input ->
                                tempFile.outputStream().use { output ->
                                    input.copyTo(output, bufferSize = 256 * 1024)
                                }
                            }
                            if (outFile.exists()) outFile.delete()
                            tempFile.renameTo(outFile)
                        }
                    }
                }
                if (hasDalMeta) {
                    val metaDir = File(targetDir, ".dal-meta")
                    metaDir.mkdirs()
                    assetManager.open("$assetBase/dal_meta/manifest").use { input ->
                        targetManifest.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                }
                val specArtifacts = ModelDownloadManager.MODEL_SPECS[model]?.second
                if (specArtifacts != null) {
                    writeModelManifestAndStamp(targetDir, specArtifacts)
                }
            }
            bundledExtractionChecked = true
        } catch (_: Throwable) {
            bundledExtractionChecked = true
        }
    }

    private fun invalidateDirectoryCache(targetDir: File) {
        val prefix = targetDir.absolutePath
        directoryCompleteCache.keys.removeAll { it == prefix || it.startsWith("$prefix|") }
    }

    /**
     * Checks whether a specific Nemotron chunk size variant (sharing decoder, joiner, and tokens
     * in the same revision directory) is completely present on disk.
     */
    fun isNemotronChunkDownloaded(context: Context, chunkSize: NemotronChunkSize): Boolean {
        val appContext = context.applicationContext
        ensureBundledModelsExtracted(appContext)
        return try {
            val revision = modelRevision(DesertAntModel.NEMOTRON_3_5_INT8)
            val targetDir = File(modelCacheRoot(appContext, DesertAntModel.NEMOTRON_3_5_INT8), revision)
            isModelDirectoryComplete(targetDir, ModelDownloadManager.artifactsForNemotron(chunkSize))
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Checks whether a specific Nemotron chunk size variant is both present on disk and SHA-256 verified.
     */
    fun isNemotronChunkVerified(context: Context, chunkSize: NemotronChunkSize): Boolean {
        val appContext = context.applicationContext
        ensureBundledModelsExtracted(appContext)
        return try {
            val revision = modelRevision(DesertAntModel.NEMOTRON_3_5_INT8)
            val targetDir = File(modelCacheRoot(appContext, DesertAntModel.NEMOTRON_3_5_INT8), revision)
            areAllArtifactsVerified(targetDir, ModelDownloadManager.artifactsForNemotron(chunkSize))
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Returns all Nemotron streaming chunk variants completely cached on disk.
     */
    fun downloadedNemotronChunks(context: Context): Set<NemotronChunkSize> {
        return NemotronChunkSize.entries.filterTo(LinkedHashSet()) { chunk ->
            isNemotronChunkDownloaded(context, chunk)
        }
    }

    /**
     * Fast, non-blocking O(1) check that verifies whether all required model artifacts exist
     * on disk with their exact expected byte sizes and no incomplete `.part` files.
     *
     * Critically, this does NOT instantiate native `Voz`/`Ear` JNI objects, avoiding
     * `ModelStore`'s 1.2 GB pure-Swift `SoftwareSHA256` memory spike on UI/background threads.
     */
    fun isModelDownloaded(context: Context, model: DesertAntModel): Boolean {
        val appContext = context.applicationContext
        ensureBundledModelsExtracted(appContext)
        return try {
            val (revision, artifacts) = ModelDownloadManager.MODEL_SPECS[model] ?: return false
            val targetDir = File(modelCacheRoot(appContext, model), revision)
            isModelDirectoryComplete(targetDir, artifacts)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Checks whether all required model artifacts exist on disk AND have valid SHA-256 verification
     * stamps in `.openflow_verified`.
     */
    fun isModelVerified(context: Context, model: DesertAntModel): Boolean {
        val appContext = context.applicationContext
        ensureBundledModelsExtracted(appContext)
        return try {
            val (revision, artifacts) = ModelDownloadManager.MODEL_SPECS[model] ?: return false
            val targetDir = File(modelCacheRoot(appContext, model), revision)
            areAllArtifactsVerified(targetDir, artifacts)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Pure directory completeness check testable without Android Context.
     */
    fun isModelDirectoryComplete(targetDir: File, artifacts: List<ModelFileArtifact>): Boolean {
        if (!targetDir.exists() || !targetDir.isDirectory || artifacts.isEmpty()) {
            invalidateDirectoryCache(targetDir)
            return false
        }
        val manifestFile = File(File(targetDir, ".dal-meta"), "manifest")
        // Include artifact relative paths in the cache key so shared directories (such as
        // Nemotron's multiple chunk-size encoder files) never collide on cache hits.
        val dirKey = "${targetDir.absolutePath}|${artifacts.joinToString(",") { it.relativePath }}"
        if (manifestFile.exists() && manifestFile.length() > 0L) {
            val cached = directoryCompleteCache[dirKey]
            if (cached != null) {
                val dirLastMod = targetDir.lastModified()
                if (dirLastMod > 0L && dirLastMod == cached.first && artifacts.size.toLong() == cached.second) {
                    return true
                }
            }
        }
        for (artifact in artifacts) {
            val finalFile = File(targetDir, artifact.relativePath)
            val partFile = File(targetDir, "${artifact.relativePath}.part")
            if (partFile.exists()) {
                directoryCompleteCache.remove(dirKey)
                return false
            }
            if (!finalFile.exists() || !finalFile.isFile || finalFile.length() != artifact.sizeBytes) {
                directoryCompleteCache.remove(dirKey)
                return false
            }
        }
        if (!manifestFile.exists()) {
            try {
                writeModelManifest(targetDir, artifacts)
            } catch (_: Throwable) {
            }
        }
        val finalDirMod = targetDir.lastModified()
        if (finalDirMod > 0L) {
            directoryCompleteCache[dirKey] = finalDirMod to artifacts.size.toLong()
        }
        return true
    }

    /**
     * Checks whether all [artifacts] in [targetDir] exist and have valid `.openflow_verified` stamps.
     */
    fun areAllArtifactsVerified(targetDir: File, artifacts: List<ModelFileArtifact>): Boolean {
        if (!isModelDirectoryComplete(targetDir, artifacts)) return false
        return artifacts.all { isArtifactAlreadyVerified(targetDir, it) }
    }

    /**
     * Checks if a single [artifact] in [targetDir] has already been SHA-256 verified and recorded
     * in `.openflow_verified` with matching file size and lastModified timestamp.
     */
    fun isArtifactAlreadyVerified(targetDir: File, artifact: ModelFileArtifact): Boolean {
        val finalFile = File(targetDir, artifact.relativePath)
        val partFile = File(targetDir, "${artifact.relativePath}.part")
        if (partFile.exists()) return false
        if (!finalFile.exists() || !finalFile.isFile || finalFile.length() != artifact.sizeBytes) {
            return false
        }
        val stampFile = File(targetDir, VERIFIED_STAMP_FILE)
        if (!stampFile.exists()) return false
        return try {
            val expectedLine = artifactStampLine(finalFile, artifact)
            stampFile.readLines().any { it.trim() == expectedLine }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Appends or updates the verified stamp entry for [artifact] in [targetDir].
     */
    @Synchronized
    fun markArtifactVerified(targetDir: File, artifact: ModelFileArtifact) {
        val finalFile = File(targetDir, artifact.relativePath)
        if (!finalFile.exists() || finalFile.length() != artifact.sizeBytes) return
        try {
            val stampFile = File(targetDir, VERIFIED_STAMP_FILE)
            val prefix = "${artifact.relativePath}\t"
            val existing = if (stampFile.exists()) {
                stampFile.readLines().filter { it.isNotBlank() && !it.startsWith(prefix) }
            } else {
                emptyList()
            }
            val updated = existing + artifactStampLine(finalFile, artifact)
            stampFile.writeText(updated.joinToString("\n") + "\n")
            invalidateDirectoryCache(targetDir)
        } catch (_: Throwable) {
        }
    }

    /**
     * Writes `.dal-meta/manifest` for [artifacts] in [targetDir] without touching `.openflow_verified`.
     */
    @Synchronized
    fun writeModelManifest(targetDir: File, artifacts: List<ModelFileArtifact>) {
        if (!targetDir.exists()) targetDir.mkdirs()
        val metaDir = File(targetDir, ".dal-meta")
        metaDir.mkdirs()
        val manifestFile = File(metaDir, "manifest")
        val rLines = artifacts.joinToString("\n") { "R\t${it.relativePath}" }
        val fLines = artifacts.joinToString("\n") { "F\t${it.relativePath}\t${it.sizeBytes}\t${it.sha256}" }
        manifestFile.writeText("DAL1\n$rLines\n$fLines\n")
    }

    /**
     * Writes `.dal-meta/manifest` and `.openflow_verified` for all [artifacts] in [targetDir]
     * after their SHA-256 hashes have been verified.
     */
    @Synchronized
    fun writeModelManifestAndStamp(targetDir: File, artifacts: List<ModelFileArtifact>) {
        writeModelManifest(targetDir, artifacts)
        val stampLines = artifacts.mapNotNull { artifact ->
            val f = File(targetDir, artifact.relativePath)
            if (f.exists() && f.length() == artifact.sizeBytes) {
                artifactStampLine(f, artifact)
            } else {
                null
            }
        }
        if (stampLines.size == artifacts.size) {
            File(targetDir, VERIFIED_STAMP_FILE).writeText(stampLines.joinToString("\n") + "\n")
        }
        invalidateDirectoryCache(targetDir)
        notifyStorageChanged()
    }

    private fun artifactStampLine(file: File, artifact: ModelFileArtifact): String {
        return "${artifact.relativePath}\t${file.length()}\t${file.lastModified()}\t${artifact.sha256.lowercase(Locale.ROOT)}"
    }

    fun areAllEnabledModelsDownloaded(context: Context, settings: ModelSettings = ModelSettings.load(context)): Boolean {
        return settings.enabledModels().all { model ->
            when (model) {
                DesertAntModel.NEMOTRON_3_5_INT8 ->
                    isNemotronChunkDownloaded(context, settings.nemotronChunkSize)
                DesertAntModel.PARAKEET_ULTRA ->
                    isParakeetVariantDownloaded(context, settings.parakeetUltraVariant)
                DesertAntModel.COHERE_TRANSCRIBE_2_NANO ->
                    isCohereVariantDownloaded(context, settings.cohereTranscribeVariant)
                else ->
                    isModelDownloaded(context, model)
            }
        }
    }

    /**
     * Checks whether a specific Parakeet Ultra runtime/quantization [variant] is completely present
     * on disk inside `desert-ant-models/parakeet_ultra/v1.0.0`.
     */
    fun isParakeetVariantDownloaded(
        context: Context,
        variant: ParakeetUltraVariant,
        aotSoc: ParakeetUltraAotSoc? = ParakeetUltraAotSoc.detectCurrentDevice()
    ): Boolean {
        val appContext = context.applicationContext
        ensureBundledModelsExtracted(appContext)
        return try {
            val revision = modelRevision(DesertAntModel.PARAKEET_ULTRA)
            val targetDir = File(modelCacheRoot(appContext, DesertAntModel.PARAKEET_ULTRA), revision)
            isModelDirectoryComplete(
                targetDir,
                ModelDownloadManager.artifactsForParakeetUltra(variant, aotSoc)
            )
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Checks whether a specific Parakeet Ultra [variant] is both present on disk and SHA-256 verified.
     */
    fun isParakeetVariantVerified(
        context: Context,
        variant: ParakeetUltraVariant,
        aotSoc: ParakeetUltraAotSoc? = ParakeetUltraAotSoc.detectCurrentDevice()
    ): Boolean {
        val appContext = context.applicationContext
        ensureBundledModelsExtracted(appContext)
        return try {
            val revision = modelRevision(DesertAntModel.PARAKEET_ULTRA)
            val targetDir = File(modelCacheRoot(appContext, DesertAntModel.PARAKEET_ULTRA), revision)
            areAllArtifactsVerified(
                targetDir,
                ModelDownloadManager.artifactsForParakeetUltra(variant, aotSoc)
            )
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Returns all Parakeet Ultra variants completely cached on disk.
     */
    fun downloadedParakeetVariants(
        context: Context,
        aotSoc: ParakeetUltraAotSoc? = ParakeetUltraAotSoc.detectCurrentDevice()
    ): Set<ParakeetUltraVariant> {
        return ParakeetUltraVariant.entries.filterTo(LinkedHashSet()) { variant ->
            isParakeetVariantDownloaded(context, variant, aotSoc)
        }
    }

    fun countDownloadedModels(context: Context): Int {
        return DesertAntModel.entries.count { isModelDownloaded(context, it) }
    }

    /**
     * Downloads [model] on [Dispatchers.IO] while emitting progress in `0.0f..1.0f`.
     */
    suspend fun downloadModel(
        context: Context,
        model: DesertAntModel,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (isModelDownloaded(appContext, model)) {
            onProgress(1.0f)
            return@withContext
        }
        ModelDownloadManager.downloadSingleModelDirect(appContext, model, onProgress)
    }

    /**
     * Total bytes currently occupied on disk by [model] under `desert-ant-models/<id>` (including
     * partial `.part` downloads) plus any compiled `litert_llm_cache/<llm>` artifacts for LLMs.
     */
    fun modelCacheDirectoryBytes(context: Context, model: DesertAntModel): Long {
        val modelRoot = modelCacheRoot(context, model)
        var totalBytes = computeDirectoryBytes(modelRoot)
        if (model.isLlmModel) {
            val llmChoice = LlmModelChoice.fromDesertAntModel(model)
            if (llmChoice != null) {
                val compilerCacheDir = File(context.applicationContext.cacheDir, "litert_llm_cache/${llmChoice.id}")
                totalBytes += computeDirectoryBytes(compilerCacheDir)
                val compiledNpuDir = File(context.applicationContext.noBackupFilesDir, "openflow_npu_compiled/${llmChoice.id}")
                totalBytes += computeDirectoryBytes(compiledNpuDir)
            }
        }
        return totalBytes
    }

    internal fun computeDirectoryBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return try {
            dir.walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
        } catch (_: Throwable) {
            0L
        }
    }

    /**
     * Reliably deletes [targetDir] and (if provided) [extraCacheDir] / [extraNpuCacheDir], clearing cached directory-check
     * state and recovering from read-only files if needed. Returns `true` only once [targetDir]
     * no longer exists on disk.
     */
    internal fun deleteModelDirectoryTree(
        targetDir: File,
        extraCacheDir: File? = null,
        extraNpuCacheDir: File? = null
    ): Boolean {
        val targetPrefix = targetDir.absolutePath
        directoryCompleteCache.keys.removeAll { it == targetPrefix || it.startsWith("$targetPrefix/") || it.startsWith("$targetPrefix\\") }

        fun forceDelete(dir: File): Boolean {
            if (!dir.exists()) return true
            return try {
                if (!dir.deleteRecursively() && dir.exists()) {
                    dir.walkBottomUp().forEach { entry ->
                        runCatching {
                            entry.setWritable(true)
                            entry.delete()
                        }
                    }
                }
                !dir.exists()
            } catch (_: Throwable) {
                !dir.exists()
            }
        }

        val primaryDeleted = forceDelete(targetDir)
        if (extraCacheDir != null) {
            forceDelete(extraCacheDir)
        }
        if (extraNpuCacheDir != null) {
            forceDelete(extraNpuCacheDir)
        }
        val deleted = primaryDeleted && !targetDir.exists()
        if (deleted) {
            notifyStorageChanged()
        }
        return deleted
    }

    /**
     * Deletes cached files on disk for [model] (plus compiled LiteRT-LM & NPU caches for LLMs).
     * Local `Voz` is blocked unless [allowRequired] is `true` (e.g. when Remote Voz API is active).
     */
    fun deleteModelCache(
        context: Context,
        model: DesertAntModel,
        allowRequired: Boolean = false
    ): Boolean {
        if (model.isRequired && !allowRequired) return false
        val root = modelCacheRoot(context, model)
        val llmChoice = if (model.isLlmModel) LlmModelChoice.fromDesertAntModel(model) else null
        val extraCompilerCache = llmChoice?.let {
            File(context.applicationContext.cacheDir, "litert_llm_cache/${it.id}")
        }
        val extraNpuCache = llmChoice?.let {
            File(context.applicationContext.noBackupFilesDir, "openflow_npu_compiled/${it.id}")
        }
        return deleteModelDirectoryTree(root, extraCompilerCache, extraNpuCache)
    }

    /**
     * Deletes all downloaded or partially cached models that are safe to remove under [settings]
     * (`canDeleteModel`, including local `Voz` when Remote Voz API is active, bypassed `Punct` when
     * AI post-processing is active, and any disabled or partial caches).
     */
    /**
     * Returns total disk bytes (complete + partial `.part`) used by a single Nemotron [chunkSize]
     * encoder inside [revisionDir].
     */
    internal fun nemotronChunkDiskBytesInDir(revisionDir: File, chunkSize: NemotronChunkSize): Long {
        if (!revisionDir.exists() || !revisionDir.isDirectory) return 0L
        var bytes = 0L
        val encoder = File(revisionDir, chunkSize.encoderFileName)
        if (encoder.isFile) bytes += encoder.length()
        val part = File(revisionDir, "${chunkSize.encoderFileName}.part")
        if (part.isFile) bytes += part.length()
        return bytes
    }

    /**
     * Returns total disk bytes (complete + partial `.part`) occupied by the specified [chunkSize]
     * streaming encoder on this device.
     */
    fun nemotronChunkDiskBytes(context: Context, chunkSize: NemotronChunkSize): Long {
        return nemotronChunkDiskBytesInDir(
            modelRevisionDir(context, DesertAntModel.NEMOTRON_3_5_INT8),
            chunkSize
        )
    }

    /**
     * Returns total disk bytes used by shared Nemotron decoder, joiner, and tokens files
     * inside [revisionDir].
     */
    internal fun nemotronSharedCoreBytesInDir(revisionDir: File): Long {
        if (!revisionDir.exists() || !revisionDir.isDirectory) return 0L
        var bytes = 0L
        for (name in listOf("decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")) {
            val file = File(revisionDir, name)
            if (file.isFile) bytes += file.length()
            val part = File(revisionDir, "$name.part")
            if (part.isFile) bytes += part.length()
        }
        return bytes
    }

    /**
     * Returns total disk bytes occupied by shared Nemotron decoder, joiner, and tokens files.
     */
    fun nemotronSharedCoreBytes(context: Context): Long {
        return nemotronSharedCoreBytesInDir(
            modelRevisionDir(context, DesertAntModel.NEMOTRON_3_5_INT8)
        )
    }

    /**
     * Returns all Nemotron streaming chunk windows that have either complete or partial `.part`
     * encoder files inside [revisionDir].
     */
    internal fun cachedOrPartialNemotronChunksInDir(revisionDir: File): Set<NemotronChunkSize> {
        return NemotronChunkSize.entries.filterTo(LinkedHashSet()) { chunk ->
            nemotronChunkDiskBytesInDir(revisionDir, chunk) > 0L
        }
    }

    /**
     * Returns all Nemotron streaming chunk windows that have either complete or partial `.part`
     * encoder files on disk.
     */
    fun cachedOrPartialNemotronChunks(context: Context): Set<NemotronChunkSize> {
        return cachedOrPartialNemotronChunksInDir(
            modelRevisionDir(context, DesertAntModel.NEMOTRON_3_5_INT8)
        )
    }

    /**
     * Deletes the encoder file (and any `.part` download) for a single Nemotron [chunkSize] inside
     * [revisionDir] and removes its verification entry. If no other chunk windows remain cached,
     * deletes the entire Nemotron [modelRootDir] (including shared decoder/joiner/tokens).
     * Returns total freed bytes.
     */
    internal fun deleteNemotronChunkInDir(
        modelRootDir: File,
        revisionDir: File,
        chunkSize: NemotronChunkSize
    ): Long {
        val remainingAfter = cachedOrPartialNemotronChunksInDir(revisionDir) - chunkSize
        if (remainingAfter.isEmpty()) {
            val totalBefore = computeDirectoryBytes(modelRootDir)
            return if (deleteModelDirectoryTree(modelRootDir)) totalBefore else 0L
        }

        val freedBytes = nemotronChunkDiskBytesInDir(revisionDir, chunkSize)
        val targets = listOf(
            File(revisionDir, chunkSize.encoderFileName),
            File(revisionDir, "${chunkSize.encoderFileName}.part")
        )
        for (target in targets) {
            if (target.exists()) {
                runCatching {
                    target.setWritable(true)
                    target.delete()
                }
            }
        }

        val stampFile = File(revisionDir, VERIFIED_STAMP_FILE)
        if (stampFile.exists() && stampFile.isFile) {
            runCatching {
                val prefix = "${chunkSize.encoderFileName}\t"
                val remaining = stampFile.readLines().filter { it.isNotBlank() && !it.startsWith(prefix) }
                if (remaining.isEmpty()) {
                    stampFile.delete()
                } else {
                    stampFile.writeText(remaining.joinToString("\n") + "\n")
                }
            }
        }
        invalidateDirectoryCache(revisionDir)
        if (freedBytes > 0L) {
            notifyStorageChanged()
        }
        return freedBytes
    }

    /**
     * Deletes cached files on disk for a single Nemotron streaming chunk window ([chunkSize]).
     * Automatically cleans up shared decoder/joiner/tokens if no other chunk windows remain.
     */
    fun deleteNemotronChunkCache(context: Context, chunkSize: NemotronChunkSize): Long {
        val root = modelCacheRoot(context, DesertAntModel.NEMOTRON_3_5_INT8)
        val revisionDir = modelRevisionDir(context, DesertAntModel.NEMOTRON_3_5_INT8)
        return deleteNemotronChunkInDir(root, revisionDir, chunkSize)
    }

    private val PARAKEET_LITERT_SHARED_FILES = listOf(
        "parakeet_ultra_mel_30s.tflite",
        "parakeet_ultra_decoder_i8.tflite",
        "tokenizer.json"
    )
    private val PARAKEET_ONNX_SHARED_FILES = listOf(
        "nemo128-f32.onnx",
        "vocab.txt"
    )
    private const val PARAKEET_ONNX_SHARED_INT8_DECODER = "onnx_decoder_int8.onnx"

    internal fun parakeetVariantOwnFiles(
        variant: ParakeetUltraVariant,
        aotSoc: ParakeetUltraAotSoc?
    ): List<String> = when (variant) {
        ParakeetUltraVariant.LITERT_NPU ->
            listOf(aotSoc?.encoderFileName ?: "parakeet_ultra_encoder_30s_f16.tflite")
        ParakeetUltraVariant.LITERT_FP16 ->
            listOf("parakeet_ultra_encoder_30s_f16.tflite")
        ParakeetUltraVariant.LITERT_INT8 ->
            listOf("parakeet_ultra_encoder_30s_i8.tflite")
        ParakeetUltraVariant.ONNX_W4A8 ->
            listOf("onnx_w4a8_encoder.onnx")
        ParakeetUltraVariant.ONNX_INT8 ->
            listOf("onnx_int8_encoder.onnx")
        ParakeetUltraVariant.ONNX_Q4F16 ->
            listOf("onnx_q4f16_encoder.onnx", "onnx_q4f16_decoder.onnx")
        ParakeetUltraVariant.ONNX_FP16 ->
            listOf("onnx_fp16_encoder.onnx", "onnx_fp16_decoder.onnx")
        ParakeetUltraVariant.ONNX_FP32 ->
            listOf("encoder-model.onnx", "encoder-model.onnx.data", "decoder_joint-model.onnx")
    }

    internal fun parakeetVariantDiskBytesInDir(
        revisionDir: File,
        variant: ParakeetUltraVariant,
        aotSoc: ParakeetUltraAotSoc? = null
    ): Long {
        if (!revisionDir.exists() || !revisionDir.isDirectory) return 0L
        var bytes = 0L
        for (name in parakeetVariantOwnFiles(variant, aotSoc)) {
            val file = File(revisionDir, name)
            if (file.isFile) bytes += file.length()
            val part = File(revisionDir, "$name.part")
            if (part.isFile) bytes += part.length()
        }
        return bytes
    }

    fun parakeetVariantDiskBytes(
        context: Context,
        variant: ParakeetUltraVariant,
        aotSoc: ParakeetUltraAotSoc? = ParakeetUltraAotSoc.detectCurrentDevice()
    ): Long {
        return parakeetVariantDiskBytesInDir(
            modelRevisionDir(context, DesertAntModel.PARAKEET_ULTRA),
            variant,
            aotSoc
        )
    }

    internal fun parakeetSharedCoreBytesInDir(revisionDir: File): Long {
        if (!revisionDir.exists() || !revisionDir.isDirectory) return 0L
        var bytes = 0L
        val shared = PARAKEET_LITERT_SHARED_FILES + PARAKEET_ONNX_SHARED_FILES + PARAKEET_ONNX_SHARED_INT8_DECODER
        for (name in shared) {
            val file = File(revisionDir, name)
            if (file.isFile) bytes += file.length()
            val part = File(revisionDir, "$name.part")
            if (part.isFile) bytes += part.length()
        }
        return bytes
    }

    fun parakeetSharedCoreBytes(context: Context): Long {
        return parakeetSharedCoreBytesInDir(
            modelRevisionDir(context, DesertAntModel.PARAKEET_ULTRA)
        )
    }

    internal fun cachedOrPartialParakeetVariantsInDir(
        revisionDir: File,
        aotSoc: ParakeetUltraAotSoc? = null
    ): Set<ParakeetUltraVariant> {
        return ParakeetUltraVariant.entries.filterTo(LinkedHashSet()) { variant ->
            parakeetVariantDiskBytesInDir(revisionDir, variant, aotSoc) > 0L
        }
    }

    fun cachedOrPartialParakeetVariants(
        context: Context,
        aotSoc: ParakeetUltraAotSoc? = ParakeetUltraAotSoc.detectCurrentDevice()
    ): Set<ParakeetUltraVariant> {
        return cachedOrPartialParakeetVariantsInDir(
            modelRevisionDir(context, DesertAntModel.PARAKEET_ULTRA),
            aotSoc
        )
    }

    /**
     * Checks whether a specific Cohere Transcribe 2 Nano ONNX [variant] is completely present
     * on disk inside `desert-ant-models/cohere_transcribe_2_nano/v1.0.0`.
     */
    fun isCohereVariantDownloaded(
        context: Context,
        variant: CohereTranscribeVariant
    ): Boolean {
        val appContext = context.applicationContext
        ensureBundledModelsExtracted(appContext)
        return try {
            val revision = modelRevision(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
            val targetDir = File(modelCacheRoot(appContext, DesertAntModel.COHERE_TRANSCRIBE_2_NANO), revision)
            isModelDirectoryComplete(
                targetDir,
                ModelDownloadManager.artifactsForCohereTranscribe(variant)
            )
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Checks whether a specific Cohere Transcribe 2 Nano ONNX [variant] is present and SHA-256 verified.
     */
    fun isCohereVariantVerified(
        context: Context,
        variant: CohereTranscribeVariant
    ): Boolean {
        val appContext = context.applicationContext
        ensureBundledModelsExtracted(appContext)
        return try {
            val revision = modelRevision(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
            val targetDir = File(modelCacheRoot(appContext, DesertAntModel.COHERE_TRANSCRIBE_2_NANO), revision)
            areAllArtifactsVerified(
                targetDir,
                ModelDownloadManager.artifactsForCohereTranscribe(variant)
            )
        } catch (_: Throwable) {
            false
        }
    }

    fun downloadedCohereVariants(context: Context): Set<CohereTranscribeVariant> {
        return CohereTranscribeVariant.entries.filterTo(LinkedHashSet()) { variant ->
            isCohereVariantDownloaded(context, variant)
        }
    }

    private val COHERE_SHARED_FILES = listOf("tokenizer.json")

    internal fun cohereVariantOwnFiles(variant: CohereTranscribeVariant): List<String> = when (variant) {
        CohereTranscribeVariant.ONNX_INT8 -> listOf(
            "encoder_model_int8.onnx",
            "encoder_model_int8.onnx_data",
            "decoder_model_merged_int8.onnx",
            "decoder_model_merged_int8.onnx_data"
        )
        CohereTranscribeVariant.ONNX_W4A8 -> listOf(
            "encoder/model.onnx",
            "encoder/model.onnx.data",
            "cache_init/model.onnx",
            "cache_init/model.onnx.data",
            "decoder/model.onnx",
            "decoder/model.onnx.data",
            "frontend.f32"
        )
        CohereTranscribeVariant.ONNX_FP16 -> listOf(
            "encoder_model_fp16.onnx",
            "encoder_model_fp16.onnx_data",
            "decoder_model_merged_fp16.onnx",
            "decoder_model_merged_fp16.onnx_data"
        )
    }

    internal fun cohereVariantDiskBytesInDir(
        revisionDir: File,
        variant: CohereTranscribeVariant
    ): Long {
        if (!revisionDir.exists() || !revisionDir.isDirectory) return 0L
        var bytes = 0L
        for (name in cohereVariantOwnFiles(variant)) {
            val file = File(revisionDir, name)
            if (file.isFile) bytes += file.length()
            val part = File(revisionDir, "$name.part")
            if (part.isFile) bytes += part.length()
        }
        return bytes
    }

    fun cohereVariantDiskBytes(
        context: Context,
        variant: CohereTranscribeVariant
    ): Long {
        return cohereVariantDiskBytesInDir(
            modelRevisionDir(context, DesertAntModel.COHERE_TRANSCRIBE_2_NANO),
            variant
        )
    }

    internal fun cohereSharedCoreBytesInDir(revisionDir: File): Long {
        if (!revisionDir.exists() || !revisionDir.isDirectory) return 0L
        var bytes = 0L
        for (name in COHERE_SHARED_FILES) {
            val file = File(revisionDir, name)
            if (file.isFile) bytes += file.length()
            val part = File(revisionDir, "$name.part")
            if (part.isFile) bytes += part.length()
        }
        return bytes
    }

    fun cohereSharedCoreBytes(context: Context): Long {
        return cohereSharedCoreBytesInDir(
            modelRevisionDir(context, DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
        )
    }

    internal fun cachedOrPartialCohereVariantsInDir(revisionDir: File): Set<CohereTranscribeVariant> {
        return CohereTranscribeVariant.entries.filterTo(LinkedHashSet()) { variant ->
            cohereVariantDiskBytesInDir(revisionDir, variant) > 0L
        }
    }

    fun cachedOrPartialCohereVariants(context: Context): Set<CohereTranscribeVariant> {
        return cachedOrPartialCohereVariantsInDir(
            modelRevisionDir(context, DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
        )
    }

    /**
     * Deletes cached files for a single Cohere Transcribe 2 Nano [variant] inside [revisionDir] while keeping
     * shared `tokenizer.json` if another cached variant remains. Deletes the entire [modelRootDir] when
     * no Cohere variants remain. Returns total freed bytes.
     */
    internal fun deleteCohereVariantInDir(
        modelRootDir: File,
        revisionDir: File,
        variant: CohereTranscribeVariant
    ): Long {
        val ownFiles = cohereVariantOwnFiles(variant)
        val remainingAfter = cachedOrPartialCohereVariantsInDir(revisionDir).filterNot { it == variant }
        if (remainingAfter.isEmpty()) {
            val totalBefore = computeDirectoryBytes(modelRootDir)
            return if (deleteModelDirectoryTree(modelRootDir)) totalBefore else 0L
        }

        var freedBytes = 0L
        for (name in ownFiles) {
            val finalFile = File(revisionDir, name)
            val partFile = File(revisionDir, "$name.part")
            for (target in listOf(finalFile, partFile)) {
                if (target.exists() && target.isFile) {
                    val len = target.length()
                    val removed = runCatching {
                        target.setWritable(true)
                        target.delete()
                    }.getOrDefault(false)
                    if (removed) freedBytes += len
                }
            }
        }
        if (variant == CohereTranscribeVariant.ONNX_W4A8) {
            for (subName in listOf("encoder", "cache_init", "decoder")) {
                val subDir = File(revisionDir, subName)
                if (subDir.isDirectory && (subDir.listFiles()?.isEmpty() == true)) {
                    runCatching { subDir.delete() }
                }
            }
        }

        val stampFile = File(revisionDir, VERIFIED_STAMP_FILE)
        if (stampFile.exists() && stampFile.isFile) {
            runCatching {
                val prefixes = ownFiles.map { "$it\t" }
                val remainingLines = stampFile.readLines().filter { line ->
                    line.isNotBlank() && prefixes.none { prefix -> line.startsWith(prefix) }
                }
                if (remainingLines.isEmpty()) {
                    stampFile.delete()
                } else {
                    stampFile.writeText(remainingLines.joinToString("\n") + "\n")
                }
            }
        }
        invalidateDirectoryCache(revisionDir)
        if (freedBytes > 0L) {
            notifyStorageChanged()
        }
        return freedBytes
    }

    fun deleteCohereVariantCache(
        context: Context,
        variant: CohereTranscribeVariant
    ): Long {
        val root = modelCacheRoot(context, DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
        val revisionDir = modelRevisionDir(context, DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
        return deleteCohereVariantInDir(root, revisionDir, variant)
    }

    /**
     * Deletes cached files for a single Parakeet Ultra [variant] inside [revisionDir] while keeping
     * files still required by other cached variants (e.g. LiteRT mel/decoder/tokenizer or ONNX
     * preprocessor/vocab/shared int8 decoder). Automatically deletes the entire [modelRootDir]
     * when no Parakeet Ultra variants remain. Returns total freed bytes.
     */
    internal fun deleteParakeetVariantInDir(
        modelRootDir: File,
        revisionDir: File,
        variant: ParakeetUltraVariant,
        aotSoc: ParakeetUltraAotSoc? = null
    ): Long {
        val ownFiles = parakeetVariantOwnFiles(variant, aotSoc)
        val remainingAfter = cachedOrPartialParakeetVariantsInDir(revisionDir, aotSoc).filterNot { other ->
            other == variant || (aotSoc == null && parakeetVariantOwnFiles(other, null) == ownFiles)
        }
        if (remainingAfter.isEmpty()) {
            val totalBefore = computeDirectoryBytes(modelRootDir)
            return if (deleteModelDirectoryTree(modelRootDir)) totalBefore else 0L
        }

        val filesToDelete = ownFiles.toMutableList()
        if (variant.runtime == ParakeetUltraRuntime.LITERT &&
            remainingAfter.none { it.runtime == ParakeetUltraRuntime.LITERT }
        ) {
            filesToDelete.addAll(PARAKEET_LITERT_SHARED_FILES)
        }
        if (variant.runtime == ParakeetUltraRuntime.ONNX &&
            remainingAfter.none { it.runtime == ParakeetUltraRuntime.ONNX }
        ) {
            filesToDelete.addAll(PARAKEET_ONNX_SHARED_FILES)
        }
        if (variant in setOf(ParakeetUltraVariant.ONNX_W4A8, ParakeetUltraVariant.ONNX_INT8) &&
            remainingAfter.none { it == ParakeetUltraVariant.ONNX_W4A8 || it == ParakeetUltraVariant.ONNX_INT8 }
        ) {
            filesToDelete.add(PARAKEET_ONNX_SHARED_INT8_DECODER)
        }

        var freedBytes = 0L
        for (name in filesToDelete.distinct()) {
            val finalFile = File(revisionDir, name)
            val partFile = File(revisionDir, "$name.part")
            for (target in listOf(finalFile, partFile)) {
                if (target.exists() && target.isFile) {
                    val len = target.length()
                    val removed = runCatching {
                        target.setWritable(true)
                        target.delete()
                    }.getOrDefault(false)
                    if (removed) freedBytes += len
                }
            }
        }

        val stampFile = File(revisionDir, VERIFIED_STAMP_FILE)
        if (stampFile.exists() && stampFile.isFile) {
            runCatching {
                val prefixes = filesToDelete.map { "$it\t" }
                val remainingLines = stampFile.readLines().filter { line ->
                    line.isNotBlank() && prefixes.none { prefix -> line.startsWith(prefix) }
                }
                if (remainingLines.isEmpty()) {
                    stampFile.delete()
                } else {
                    stampFile.writeText(remainingLines.joinToString("\n") + "\n")
                }
            }
        }
        invalidateDirectoryCache(revisionDir)
        if (freedBytes > 0L) {
            notifyStorageChanged()
        }
        return freedBytes
    }

    fun deleteParakeetVariantCache(
        context: Context,
        variant: ParakeetUltraVariant,
        aotSoc: ParakeetUltraAotSoc? = ParakeetUltraAotSoc.detectCurrentDevice()
    ): Long {
        val root = modelCacheRoot(context, DesertAntModel.PARAKEET_ULTRA)
        val revisionDir = modelRevisionDir(context, DesertAntModel.PARAKEET_ULTRA)
        return deleteParakeetVariantInDir(root, revisionDir, variant, aotSoc)
    }

    fun deleteAllInactiveModels(context: Context, settings: ModelSettings): Int {
        var deletedCount = 0
        for (model in DesertAntModel.entries) {
            val onDisk = isModelDownloaded(context, model) || modelCacheDirectoryBytes(context, model) > 0L
            if (settings.canDeleteModel(model) && onDisk) {
                if (deleteModelCache(context, model, allowRequired = true)) {
                    deletedCount++
                }
            }
        }
        if (settings.nemotronLiveModeEnabled) {
            for (chunk in cachedOrPartialNemotronChunks(context)) {
                if (settings.canDeleteNemotronChunk(chunk) && deleteNemotronChunkCache(context, chunk) > 0L) {
                    deletedCount++
                }
            }
        }
        if (settings.parakeetUltraModeEnabled) {
            val aotSoc = ParakeetUltraAotSoc.detectCurrentDevice()
            for (variant in cachedOrPartialParakeetVariants(context, aotSoc)) {
                if (settings.canDeleteParakeetVariant(variant, aotSoc) &&
                    deleteParakeetVariantCache(context, variant, aotSoc) > 0L
                ) {
                    deletedCount++
                }
            }
        }
        if (settings.cohereTranscribeModeEnabled) {
            for (variant in cachedOrPartialCohereVariants(context)) {
                if (settings.canDeleteCohereVariant(variant) &&
                    deleteCohereVariantCache(context, variant) > 0L
                ) {
                    deletedCount++
                }
            }
        }
        return deletedCount
    }
}

/**
 * Built-in dictation benchmark samples (5 standard examples + 2 complex multi-edit stress tests)
 * plus a user-editable custom input option for testing on-device LLM speed (cached vs uncached system prompt).
 */
enum class LlmBenchmarkSample(
    val id: String,
    val label: String,
    val sampleText: String,
    val isComplex: Boolean = false,
    val isCustom: Boolean = false
) {
    EXAMPLE_1_CASUAL_FILLERS(
        id = "example_1_casual",
        label = "Casual & fillers",
        sampleText = "um hey sarah i was just calling to say uh i am running about fifteen minutes late see you around three thirty"
    ),
    EXAMPLE_2_NUMBERS_DATES(
        id = "example_2_numbers",
        label = "Numbers & dates",
        sampleText = "the total invoice comes out to four thousand two hundred fifty dollars and seventy five cents due on november twenty fourth twenty twenty six at five pm"
    ),
    EXAMPLE_3_SELF_CORRECTION(
        id = "example_3_correction",
        label = "Self-correction",
        sampleText = "let us schedule the design review for tuesday at ten am actually scratch that make it thursday at two thirty pm instead"
    ),
    EXAMPLE_4_EMAIL_FORMATTING(
        id = "example_4_email",
        label = "Work email",
        sampleText = "hi alex new paragraph please send the updated q three deck to marcus dot weber at acme dash corp dot com before noon tomorrow new paragraph thanks"
    ),
    EXAMPLE_5_ACTION_LIST(
        id = "example_5_list",
        label = "Numbered list",
        sampleText = "three quick reminders for today number one merge the android release branch number two verify the benchmark numbers number three publish version two point ten"
    ),
    COMPLEX_1_MULTI_EDIT_SPECS(
        id = "complex_1_specs",
        label = "Complex: specs & list",
        sampleText = "um okay team quick architecture recap new paragraph we tested three local models on eight gigabytes of ram wait no make that six gigabytes of ram and uh here is what we saw colon number one ministral three three b finished in about four hundred twenty milliseconds at thirty eight point five tokens per second number two gemma four e two b used around two point one gigabytes actually sorry one point nine gigabytes with ninety eight percent formatting accuracy number three idle memory dropped to zero megabytes after five minutes new paragraph please ping elena dot kovacs at openflow dot dev if throughput dips below twenty five percent",
        isComplex = true
    ),
    COMPLEX_2_MEETING_RECAP(
        id = "complex_2_meeting",
        label = "Complex: meeting recap",
        sampleText = "so uh for the quarterly engineering update i want to cover four things first latency dropped from one thousand four hundred twenty milliseconds down to six hundred ten milliseconds when the system prompt kv cache is warm second uh on devices with less than twelve hundred megabytes free wait scratch that fifteen hundred megabytes free we dynamically cap the context window at two thousand forty eight tokens instead of four thousand ninety six tokens third please remind david and priya that the deadline is friday october thirtieth at four forty five pm sharp not monday morning and fourth if the screen timeout is set to fifteen seconds or thirty seconds the floating dictation bubble now keeps the display awake during both voz transcription and llm cleanup",
        isComplex = true
    ),
    CUSTOM_INPUT(
        id = "custom_input",
        label = "Custom...",
        sampleText = "um type or dictate your own test text here and tap benchmark to compare cached versus uncached speed",
        isCustom = true
    );
}
