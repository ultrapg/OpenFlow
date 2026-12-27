# Changelog

All notable changes to the **OpenFlow** project are documented in this file.

## [2.62.1] - 2026-12-27

### Changed
- **Cloud AI Formatting System Prompt (`ModelSettings`, `GemmaTextProcessor`):** Replaced the default OpenAI-compatible Cloud API system prompt (`GemmaPromptPreset.CLOUD_DEFAULT_SYSTEM_PROMPT` / `Auto-Edit`) with OpenFlow's new structured dictation formatting engine prompt (covering core principles, semantic self-corrections, speech cleanup, style/language fidelity, structure & layout commands, numbers & technical notation, and strict output contract), removing redundant wrapper headers and reference examples while keeping compact runtime context (`<transcript>` tags, detected language, app/cursor hints, custom vocabulary, and silent reasoning instructions when reasoning is enabled) and preserving non-default style overrides and Custom prompts.
- **Truly Single-Pass Transcription (`DictationChunkSettings`, `SmartPipeline`, `AudioRecordingController`, `OpenAiCompatibleClient`, `FloatingBubbleService`, `TextInjectionAccessibilityService`, `DictationChunkingSettingsSection`):** Removed the `60 s` auto-split ceiling (`HARD_MAX_CHUNK_SECONDS`) and low-memory/Redux chunk overrides whenever **Audio chunking** is turned OFF, raised the microphone capture buffer ceiling from `5 min` to `30 min` (dynamically bounded by JVM heap headroom), raised dictation wake-lock and pinned accessibility-node lifetimes to `35 min`, and switched remote STT multipart uploads to zero-copy fixed-length streaming with automatic read-timeout scaling for multi-minute single-pass clips (e.g., `10+ min`).

## [2.62.0] - 2026-12-26

### Added & Changed
- **Universal Transcription API (`SttEngine.STT_API`, `OpenAiCompatibleClient`, `ModelSettings`, `SmartPipeline`, `StreamingDictationSession`, `FloatingBubbleService`, `RemoteEndpointSettingsComponents`, `SpeechRecognitionSettingsSection`, `OnboardingScreen`):**
  - Replaced the old Voz/Ear remote API toggle and collapsible `Remote Voz & Ear` panel with a dedicated **`Transcription API`** option (`SttEngine.STT_API`) under a new **`API`** group in the **Speech Recognition Engine** picker.
  - Works with any OpenAI-compatible STT API (`OpenAI` `gpt-4o-mini-transcribe`, `Groq` `whisper-large-v3-turbo`, `Mistral` `voxtral-mini-latest`, `Local / LAN` `whisper-1`, `whisper.cpp` `/inference`, Speaches, faster-whisper-server, vLLM, etc.) via **Base URL**, **API Key**, presets, **Test** button, and a **Model** type-in combo box with a live-filtered scrollable dropdown menu (populated by **Fetch** with STT models prioritized first, while allowing any custom model ID to be typed directly).
  - Added 3-level multipart compatibility fallback (`verbose_json` + word timestamps -> `json` -> minimal request without `response_format`), broad BCP-47/language-name normalization, and API `detectedLanguage` pass-through to post-processing.
  - Added an optional **Local Ear language detection (`13 MB`)** toggle under `Transcription API` (**OFF by default** so cloud/self-hosted models auto-detect language on their own; when turned ON, local `Ear` detects spoken language with inline Download/Progress/Resume controls and retries without a language hint if an API returns blank output).
  - Added automatic one-time upgrade migration from legacy `Remote Voz` SharedPreferences into `Transcription API`, and updated Onboarding to choose cleanly between local **`Voz`** and **`Transcription API`**.

### Removed
- Removed `VozEarMode`, the `Local | Remote API` switcher inside `Voz + Ear`, the collapsible `Remote Voz & Ear` settings section, and Remote `Ear` API (`identifyLanguageRemote` / `RemoteLanguageIdOutcome`). **`Voz + Ear`** is now purely local on-device (`INT8` Fast or `FP16 LiteRT AoT`).

## [2.61.0] - 2026-12-23

### Added & Improved
- **Faster Voz Loading (`ai.desertant:7.1.0`, `VozVariant`, `VozLiteRtRecognizer`, `OnDeviceAotCompiler`, `NpuHardwareManager`):**
  - Upgraded the Desert Ant Labs SDK from `4.0.0` to **`7.1.0`** (`ai.desertant:bom:7.1.0`, `voz`, `ear`), unifying native binaries into a single 16 KB-aligned **`libDesertAnt.so`** (release APK shrunk from `154.7 MiB` / `162,265,707` B to **`127.2 MiB` / `133,424,238` B**).
  - Added selectable **`VozVariant`** options directly under **Voz + Ear**:
    - **`INT8 (Fast) · 380 MB`** (default, `desert-ant-labs/voz@v0.7.0` `ant/encoder.antk` INT8 Ant Kernels — **3.1× smaller** than `v0.4.0` with fast load and no LiteRT cold graph compile).
    - **`FP16 LiteRT (AoT) · 1,187 MB`** (`desert-ant-labs/voz@v0.4.0` running directly on OpenFlow's LiteRT 2.4.2 `CompiledModel` via the new **`VozLiteRtRecognizer`**). Existing `v0.4.0` installs are automatically preserved on upgrade without re-downloading.
  - Added true on-device **`Compile AoT`** support for **`Voz (FP16 LiteRT)`** in `OnDeviceAotCompiler` (`stt_voz_litert_fp16`), compiling in order through **LiteRT NPU AoT** -> **GPU OpenCL serialized program cache** -> **CPU XNNPACK packed weight cache** (kept honestly hidden for `INT8` Ant Kernels and Remote API).
  - Moved LiteRT and Desert Ant compilation/selection caches out of volatile `cacheDir` into persistent **`noBackupFilesDir`** (`litert_persistent_cache/`, `openflow_aot_compiled/`, `DAL_SELECTION_DIR`, `VOZ_GPU_CACHE_DIR`), added persistent XNNPACK weight caching for `mel.tflite`, `encoder.tflite`, and `decoder.tflite`, and skipped the redundant 200 ms dummy silence warm-up pass on Voz load.
  - Updated **`Ear`** to **`v0.2.1`** (`ant/ear.antk`, `13 MB`) with automatic cleanup of obsolete `ear/v0.2.0` files.
  - Aligned `kotlinx-coroutines-android` and `kotlinx-coroutines-test` to `1.11.0`.

## [2.60.2] - 2026-12-23

### Fixed
- **Canary 1B v2 Language Detection (`EarLanguageSelector`, `SmartPipeline`, `StreamingDictationSession`, `Canary1bV2Recognizer`, `FloatingBubbleService`, `SpeechRecognitionSettingsSection`):**
  - Replaced `Ear`'s brittle global `isReliable`-only gate with **`EarLanguageSelector`**, which renormalizes and scores `Detection.candidates` across the active recognizer's 25 supported languages so short clips, Nordic languages (`sv`/`da` where `Ear` hard-codes `isReliable = false`), and utterances whose top raw candidate falls outside Canary's 25 languages (e.g., `lb`, `sr`, `bs`) no longer silently fall back to the device language.
  - Stopped `StreamingDictationSession` and `tryPreDetectLanguageWhileRecording()` from prematurely locking Canary's language on a 1.6 s opening slice or locking `fallbackLanguage` when `Ear` is missing or memory is tight, and prevented `resolveLanguageLocked()` from skipping/closing the 10 MB `Ear` model when system RAM drops below 450 MB after loading Canary (now gated on OS `lowMemory` / `< 16 MB` JVM headroom only when `Ear` is not already loaded).
  - Fed `Ear` up to a full 30 s (`480,000`-sample) window on Canary (down to a `0.30 s` minimum, capped at `10 s` under tight JVM heap) instead of truncating to 5.5 s, and passed `canaryTargetLanguage` to post-processing during speech translation.
  - Auto-queued the 10 MB `Ear` companion for existing Canary installs with Auto language enabled (in Settings, `FloatingBubbleService` standby, and recording start outside `isActiveBatchSttReady`), waited briefly for active `Ear` downloads during transcription, and added an inline **Spoken language** chip row inside the Canary card when Auto language is turned off.
  - Avoided allocating a temporary `FloatArray(offset)` in `Canary1bV2Recognizer.argmaxLastPositionLogits()` by advancing `FloatBuffer.position`.

## [2.60.1] - 2026-12-22

### Fixed
- **Canary 1B v2 Same-Language Transcription (`ModelSettings`, `ModelDownloadManager`, `SmartPipeline`, `StreamingDictationSession`, `Canary1bV2Recognizer`, `FloatingBubbleService`, `SpeechRecognitionSettingsSection`):**
  - Fixed Canary 1B v2 always outputting in the phone's device language when **Translate output** was set to **Off (Same language)** by adding **`canaryAutoLanguage`** (default ON), backed by OpenFlow's **`Ear` (`10 MB`)** language detector (or Remote `Ear` when configured), including early live pre-detection while speaking.
  - Queued `Ear` (`10 MB`) automatically alongside fresh Canary downloads when Auto language is enabled, added an inline **`Download Ear for Auto language (~10 MB)`** button for existing Canary installs without `Ear`, added an **Auto language** toggle and clearer status/subtitle labels in Settings, and added a Toast reminder when dictating before `Ear` is downloaded.
  - Added Developer Mode logging for `Ear` detections and Canary `src -> tgt` prompts.

## [2.60.0] - 2026-12-22

### Added
- **Canary 1B v2 (`nvidia/canary-1b-v2`, ONNX INT8):**
  - Added **`Canary 1B v2`** (`~1,002 MB`, `1,050,266,509` bytes) to the Speech Recognition engine catalog with pinned immutable Hugging Face downloads (`istupakov/canary-1b-v2-onnx` commit `dde2d9c2f15edb274b8751790c1437e361594838` + shared `nemo128.onnx` from `istupakov/parakeet-tdt-0.6b-v3-onnx` commit `2b137ccbd5ba5421c1e1391a227af0ab94a9beb5`) and verified SHA-256 checksums.
  - Implemented `Canary1bV2Tokenizer` and `Canary1bV2Recognizer` (KV-cached FastConformer AED decoder on XNNPACK CPU with 10-token multitask prompt, native punctuation & casing, chunking for long clips, and repetition-loop detection) supporting **25 European languages** for both speech transcription and optional **Translate output** speech-to-text translation.
  - Added download/progress/pause/resume controls, **Translate output** language chip selector, and `modelId` telemetry (`canary-1b-v2-int8` / `canary-1b-v2-int8-><target>`).
  - Updated Cohere Transcribe 2 Nano's inline attribution label in Settings to reflect `ONNX QNN/NNAPI/CPU`.

### Removed
- Removed `"Powered by Desert Ant Labs"` branding text from Onboarding, Settings, and `README.md` while keeping the required Desert Ant Labs legal license attribution intact.

## [2.59.0] - 2026-12-22

### Added
- **NPU Acceleration for Cohere Transcribe 2 Nano (`app/build.gradle.kts`, `NpuHardwareManager`, `CohereTranscribeRecognizer`, `ModelSettings`, `SpeechRecognitionSettingsSection`):**
  - Switched ONNX Runtime to **`onnxruntime-android-qnn:1.27.0`** (excluding transitive `qnn-runtime:2.42.0` so OpenFlow reuses its bundled QAIRT `2.52.0` `libQnnHtp.so`, `libQnnHtpPrepare.so`, `libQnnSystem.so`, and `V68–V85` stubs/skels with zero duplicate QNN binaries).
  - Enabled fixed `30s` (`3001`-frame) padded encoder execution **strictly for Cohere Transcribe 2 Nano** (leaving Nemotron, Punct, MiniLM, CleanupTagger, Fluid Speech Pro, Whisper, and Parakeet ONNX unchanged):
    - **`ONNX_FP16`:** Qualcomm **QNN HTP EP** (`enable_htp_fp16_precision=1`) on Snapdragon NPUs and **Android NNAPI** (`samsung-enn` / Neuron / EdgeTPU) on Exynos/MediaTek/Tensor devices, with automatic XNNPACK CPU fallback.
    - **`ONNX_INT8`:** Qualcomm **QNN HTP EP** on Snapdragon NPUs (XNNPACK CPU on non-Qualcomm devices since Android NNAPI rejects `DynamicQuantizeLinear`).
    - **`ONNX_W4A8`:** stays on CPU XNNPACK (`4-bit MatMulNBits`).
    - Decoder and `cache_init` stages remain on XNNPACK CPU.
  - Added crash-safe QNN context caching (`noBackupFilesDir/ort_qnn_ctx_cache/cohere_*`) with lockfile crash-loop blocking, single-shot runtime failure fallback to XNNPACK/CPU, accurate storage accounting/cleanup in `DesertAntModelStorage`, and NPU status indicators inside `CohereTranscribeVariantSelector`.

## [2.58.0] - 2026-12-22

### Fixed
- **Cohere Transcribe 2 Nano, Fluid Speech Pro & Parakeet V3 ONNX Downloads (`ModelDownloadManager`, `ModelSettings`):**
  - Pinned `Masterx/cohere-transcribe-2.0-nano-ONNX` (`631c0c4e359270fa367d66941638e028265efdc4`), `melser/cohere-transcribe-2.0-nano-onnx` (`8b08c53298bcb9277bd25bdc16f86126a27a9449`), `istupakov/parakeet-tdt-0.6b-v3-onnx` (`2b137ccbd5ba5421c1e1391a227af0ab94a9beb5`), and `FluidVoice-Labs/fluid-speech-pro-onnx` (`fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581`) download URLs to immutable Hugging Face commit hashes so upstream updates no longer cause size/SHA-256 verification failures.
  - Updated the 4 changed Cohere `INT8`/`FP16` per-channel INT8 decoder artifacts (`ONNX_INT8` total `643,233,729` B, `ONNX_FP16` total `879,889,409` B / `~839 MB`), updated shared `nemo128.onnx` (`138,778` B; Fluid Speech Pro `ONNX_INT8` total `802,288,497` B), and updated Parakeet V3 ONNX `encoder-model.int8.onnx` / `decoder_joint-model.int8.onnx` (`~630 MB`).

### Added & Improved
- **Qualcomm Hexagon NPU JIT/AoT for Snapdragon 7s Gen 3 (`SM7635`, Nothing Phone 3a Pro) & V68–V85 (`LiteRtNpuLibraryManager`, `NpuHardwareManager`, `ParakeetUltraLiteRtRecognizer`, `ParakeetV3LiteRtRecognizer`, `app/build.gradle.kts`, `SpeechRecognitionSettingsSection`):**
  - Fixed `createLiteRtNpuEnvironment` and `resolveNpuDispatchDir` so `libQnnHtpPrepare.so` is preserved in `qualcomm_jit` whenever on-device NPU compilation is enabled instead of being deleted on non-AOT Snapdragons, and persisted JIT compiler caches under `noBackupFilesDir/litert_npu_jit_cache`.
  - Bundled `libQnnHtpV68Stub.so` and `libQnnHtpV68Skel.so` from QAIRT `2.52.0` (`7` HTP Skels: `V68`, `V69`, `V73`, `V75`, `V79`, `V81`, `V85`) and added `V85`/`V81` stub discovery.
  - Expanded SoC classification for `SM7635` (`volcano`/`milos`, Snapdragon 7s Gen 3 → Hexagon V73 HTP), `SM8735` (`tuna`), `SM7750`, `SM7435` (`garnet`), `SM6450`/`SM6475`/`SM6650` (`parrot`), `SM7450`/`SM7425` (`diwali`), `SM7325`/`SM7350`/`SM7315`, `SA8295` (V68), and `SM8845` (V81), and surfaced clear on-device NPU JIT readiness labels in Parakeet Ultra/V3 settings.
- **Samsung Exynos NPU Support & ENN Dispatch Hardening (`ModelSettings`, `NpuHardwareManager`, `LiteRtNpuLibraryManager`, `enn_manager.cc`, `samsung_dispatch.cc`, `OnDeviceAotCompiler`):**
  - Added pre-compiled **Exynos 2500 (`SAMSUNG_E9955`)** and **Exynos 2600 (`SAMSUNG_E9965`)** Parakeet V3 LiteRT NPU AOT binaries from `redenbacher/parakeet-tdt-0.6b-v3-litert-exynos2500` (`87d37130eb028c888c32db0be8a957afce3e96a5`) and `redenbacher/parakeet-tdt-0.6b-v3-litert-exynos2600` (`b66c9bf33c8de591d8cb84665c21c41aa5ba7665`) (`25` total AOT SoCs).
  - Expanded Exynos SoC classification (`2600`, `2500`, `2400`, `2200`, `2100`, `1580`, `1480`, `1380`, `1280`, `1330`), gated JIT directories on actual compiler plugin presence so Exynos cleanly skips doomed JIT stalls and runs portable graphs on Xclipse GPU OpenCL + AoT cache while NNAPI-eligible models (`Nemotron 3.5 Live`, `Punct`, `MiniLM V2`, `Voz + Ear`) continue using Android NNAPI (`samsung-enn`), added `libenn_public_api_ndk.so` fallback and SoC-aware perf configuration in `enn_manager.cc`, and added memory-loader fallback in `samsung_dispatch.cc`.
  - Bumped `OnDeviceAotCompiler.RUNTIME_VERSION_STAMP` to `litert_2.4.2_lm_0.19.1_qnn_2.52_exynos_v3_jit`.

## [2.57.0] - 2026-12-22

### Fixed
- **Premature Model Eviction & Mid-Recording `reloadSettings` Contention (`SmartPipeline`, `FloatingBubbleService`, `StreamingDictationSession`):**
  - Changed `SmartPipeline.onRecordingStopped(scheduleIdleEviction = false)` so stopping capture no longer triggers immediate/idle model eviction *before* the post-stop tail drain (`95–165 ms`) and final chunk transcription enter `pipelineMutex`; idle eviction is now scheduled explicitly on true aborts, empty results, dictation errors, and session completion.
  - Prevented `SmartPipeline.reloadSettingsInternal(...)` from evicting models, running warmup passes, prewarming LLM prompt caches, or resetting idle eviction timers while `isRecordingActive || hasPendingOrActiveInference`.
- **Dynamic-Shape ONNX Runtime Stability Under `Auto` (`NpuHardwareManager`, `ParakeetUltraOnnxRecognizer`, `CleanupTaggerV3Processor`, `CohereTranscribeRecognizer`, `SmartPipeline`):**
  - Added `hasDynamicShapes` gating to `NpuHardwareManager.shouldAttemptOnnxNnapi(...)` and kept dynamic-shape ONNX models (`Parakeet Ultra ONNX`, `Parakeet V3 ONNX INT8`, `Fluid Speech Pro ONNX`, `Cohere Transcribe 2 Nano ONNX`, and `CleanupTagger V3.1`) on XNNPACK ARM64 SIMD instead of routing variable-length chunks through Android NNAPI EP.
  - Added a single safe-mode XNNPACK/CPU re-initialization retry for `CleanupTagger V3.1` runtime failures inside `runGemmaLocked`.
- **Recording Startup Race & Non-Destructive Microphone Interruption Recovery (`FloatingBubbleService`, `AudioRecordingController`):**
  - Opened `AudioRecord` immediately on tap without waiting on `Dispatchers.IO` storage checks, ran downloaded-variant checks in parallel only when the active STT engine is not already resident, avoided redundant `reloadSettingsAsync` calls when `modelPrefsListener` already notifies `SmartPipeline`, and awaited `activeMicOpenJob` (up to `1.5 s`) on Stop instead of cancelling capture early.
  - Guarded `AudioRecordingController.onCaptureError` so concurrent `stopRecordingDetailed()` calls never emit false interruption callbacks, and updated `FloatingBubbleService.handleMicrophoneInterrupted(...)` to finalize and deliver captured speech whenever usable audio was already recorded.
- **Live Streaming Chunk Overlap & Segment Joining (`StreamingDictationSession`, `SmartPipeline`, `ChunkTimestampAligner`):**
  - Disabled chunk-by-chunk live LLM overlap for `CleanupTagger V3.1` (`shouldUseLiveStreamingLlmOverlap`) so the bidirectional sequence tagger runs once with full-dictation cross-sentence context.
  - Added `resolveEffectiveJoinPreset(...)` so `joinStreamingCleanedSegments` matches the active local AI model instead of stale Gemma presets, enqueued extracted live chunks before logging, retained blank-retry failures for retry in `finish()`, and preserved `tailStitched` when tail post-processing returns blank.
  - Passed `trustWordTimestamps = false` for engines that fabricate linear timestamps (`Cohere Transcribe 2 Nano`, `Whisper`, and `Parakeet V3 LiteRT`), prevented `applyPauseSeamMerge` from stripping genuine sentence-ending periods on `CONFIDENT_PAUSE` seams without physical word timestamps, broadened `findBoundaryLexicalOverlapAnchor` to 12 tokens (`j <= 5`, `tailUnmatched <= 5` for 3+ word matches, and `j <= 2`, `tailUnmatched <= 2` requiring `seamGap == 0` or a 4+ char token for 2-word matches to avoid spurious stopword drops), and stopped `planStreamingOverlapCommit` from rejecting verified `CONFIDENT_PAUSE` cuts due to synthetic negative gaps.

## [2.56.0] - 2026-12-21

### Fixed
- **Parakeet Ultra & Multi-Variant Quantization Switching (`SmartPipeline`, `FloatingBubbleService`, `SpeechRecognitionSettingsSection`):**
  - Made `SmartPipeline.isActiveSttDownloadedLocked(...)` strictly read-only so status polling, `initialize()`, and `reloadSettings()` no longer overwrite `SharedPreferences` back to a previously downloaded variant when the user selects another quantization.
  - Restricted automatic downloaded-variant recovery (`recoverActiveSttVariantIfNeeded`) to actual recording/transcription entry points (`onRecordingStarted`, `transcribe`, `ensureActiveSttLocked`).
  - Removed standby-startup `ModelSettings.save(...)` write-back in `FloatingBubbleService.prepareStandbyPipeline()` and only toast if no variant of the active engine is downloaded.
  - Updated `triggerNemotronChunkSelection`, `startParakeetVariantDownload`, and `startCohereVariantDownload` to use `settings.withSttEngine(...)` so `sttEngineOverride` is always cleared cleanly.
- **Auto-Paste Persistence & Accessibility Lifecycle Hardening (`TextInjectionAccessibilityService`, `FloatingBubbleService`, `MainActivity`):**
  - Replaced the `WeakReference` singleton with a `@Volatile` instance guarded by `if (instance === this)` on teardown so an older unbound/destroyed service instance never clobbers a newly connected instance.
  - Kept `serviceScope` alive across `onUnbind` (cancelling only in `onDestroy`), added `ensureServiceScope()`, wrapped `onServiceConnected` startup in `runCatching` with Direct Boot unlock checks, and self-healed connection state inside a crash-proof `onAccessibilityEvent`.
  - Added `isServiceListedInEnabledSetting` / `isAccessibilityEnabledInSettings` checking both `AccessibilityManager` and `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`, automatically normalizing `auto_paste = true` whenever Accessibility is enabled/connected, briefly retrying service lookup during post-dictation injection, and displaying `"Auto-paste reconnecting…"` during transient rebinds.
  - Fixed `performVerifiedPaste` so native editable fields that silently no-op on `ACTION_PASTE` fall back to sanitized `ACTION_SET_TEXT` instead of being misclassified as opaque containers.

### Added
- **Expanded NPU Support (`openflow_llama_jni.cpp`, `ModelSettings`, `ModelDownloadManager`, `GemmaTextProcessor`, `OnDeviceAotCompiler`, `NpuHardwareManager`, `CleanupTaggerV3Processor`, `ParakeetUltraOnnxRecognizer`, `SmartPipeline`):**
  - **S1-mini by Superwhisper on Qualcomm Hexagon HTP NPU:** Migrated `S1_MINI` to `s1-mini-q8_0.gguf` (`mradermacher/s1-mini-GGUF`, pinned commit `f46488282bc2417789271ea5dab6b85c423f9439`, `804,754,240 B`, SHA-256 `19ddecf5dd46cb37ea13ce78d013c197b39c0bc69b880ea0b3f7c16528ddb52e`) running directly on `llama.cpp` + Hexagon HTP with exact Qwen3 `enable_thinking=false` ChatML formatting, native passthrough in `formatChatPrompt`, benchmark support, and automatic cleanup of obsolete `S1-mini_int8.litertlm` files. Removed `llm_s1_mini` from LiteRT-LM AoT targets.
  - **ONNX NNAPI NPU in `AUTO` Mode:** Added `NpuHardwareManager.shouldAttemptOnnxNnapi(...)` so `CleanupTagger V3.1`, `Parakeet Ultra ONNX (INT8/FP16/FP32)`, `Parakeet V3 ONNX INT8`, and `Fluid Speech Pro ONNX (INT8/FP32)` attempt NNAPI NPU acceleration under `HardwareAccelerator.AUTO` (with automatic XNNPACK/CPU fallback).
  - **Parakeet V3 Next-Gen Snapdragon AOT NPU Targets:** Added `QUALCOMM_SM8950` (Snapdragon 8 Elite Gen 6) and `QUALCOMM_SM8975` (Snapdragon 8 Elite Extreme Gen 6) pre-compiled AOT NPU binaries from `timmyboy26/parakeet-tdt-0.6b-v3-LiteRT-NPU` (`23` total SoC targets).

## [2.55.0] - 2026-12-21

### Fixed
- **Persistent Model Storage & Zero-Redownload Migration (`ModelSettings`, `SmartPipeline`):**
  - Moved downloaded models from volatile `cacheDir/desert-ant-models` (which Android's storage manager / OEM cleaners can purge or invalidate) to persistent `noBackupFilesDir/desert-ant-models`.
  - Added automatic, instant one-time migration (`ensureLegacyCacheModelsMigrated` / `migrateModelsDirectory`) preserving file timestamps, `.dal-meta/manifest`, and `.openflow_verified` stamps (plus safe tree merge, stamp merging, legacy removed-model cleanup, and dropping stale `.part` files when complete destination files exist) so existing models work immediately with zero re-download.
  - Updated `extraCacheDirsForModel(...)` to include leftover legacy `cacheDir/desert-ant-models/<id>` directories for accurate storage reporting and deletion.
- **Stale `.part` Self-Healing & Verifier Cleanup (`ModelSettings`, `ModelDownloadManager`):**
  - Added `cleanupOrphanedVerifiedPartFilesInDir(...)` invoked when downloads are idle to automatically delete leftover `.part` files sitting alongside already-verified complete model files, eliminating false `"Not downloaded"` states after crashes or interrupted re-checks.
  - Updated `downloadSingleModelDirect` and `downloadSingleModelResumable` to remove stale `.part` files whenever an existing final file is verified valid and to verify `.part` deletion after copy fallback.
- **Direct Boot Unlock Safety (`AndroidManifest.xml`, `OpenFlowApp`, `BootAndRestartReceiver`, `FloatingBubbleService`):**
  - Added `DesertAntModelStorage.isUserStorageUnlocked(context)` guards around storage migration, bundled extraction, legacy cleanup, `DebugLogManager.init(...)`, and `BootAndRestartReceiver` startup, plus `ACTION_USER_UNLOCKED` receiver registration so boot before PIN unlock never prematurely flips flags or accesses credential-encrypted storage.
  - Triggered `smartPipeline.refreshStatusSnapshotAsync()` on screen wake/unlock.
- **Multi-Variant Downloaded Model Detection & Automatic Variant Recovery (`ModelSettings`, `FloatingBubbleService`, `SmartPipeline`, `SpeechRecognitionSettingsSection`):**
  - Added `isAnyVariantDownloaded`, `isModelDownloadedForSettings`, and `resolveDownloadedVariantForEngine` so multi-variant engines (`Nemotron 3.5 Live`, `Parakeet Ultra`, `Cohere Transcribe 2 Nano`, `Parakeet V3`, `Fluid Speech Pro`, `Whisper`) display accurate downloaded checkmarks and Storage badges whenever any variant is complete on disk.
  - Automatically switches to an already-downloaded variant of the active engine when a stored variant preference is stale/missing (unless a download for that engine is currently running or paused), preventing unnecessary re-download prompts during dictation or engine switching.

## [2.54.0] - 2026-12-20

### Removed
- **Removed Gemma 4 E2B NPU AoT Support & Auto-Cleaned Orphaned Bundles (`ModelSettings`, `ModelDownloadManager`, `OnDeviceAotCompiler`, `GemmaTextProcessor`, `SmartPipeline`, `SpeechRecognitionSettingsSection`):**
  - Removed `Gemma4E2bAotSoc`, `Gemma4E2bVariant`, pre-compiled SoC bundle routing, the `NPU AoT | GPU / CPU` toggle, and `llm_gemma4_e2b` from `SUPPORTED_AOT_TARGET_KEYS`.
  - Kept `GEMMA_4_E2B_STANDARD_ARTIFACT` pinned to verified universal commit `2d74ac41a33d7da82f39f7d5720a04c68514a103` (`2,588,147,712 B`, SHA-256 `181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c`) on GPU/CPU.
  - Added automatic cleanup (`cleanupOrphanedGemma4AotFilesInDir`) deleting all 9 removed AoT bundle filenames (including `gemma4-e2b-qat_sm8450.litertlm`) plus legacy `llm_gemma4_e2b` caches while preserving the universal model file.

### Fixed
- **Android 15 SELinux `libQnnHtpPrepare.so` Packaging & Qualcomm DSP Env Preservation (`app/build.gradle.kts`, `LiteRtNpuLibraryManager`, `NpuHardwareManager`, `LlamaHexagonManager`, `OnDeviceAotCompiler`):**
  - Moved `libQnnHtpPrepare.so` out of `assets/qnnlibs_prepare/` into `jniLibs/arm64-v8a/` (`nativeLibraryDir`), symlinking it on demand only when `includePrepareLib = true` and purging it otherwise.
  - Merged `ADSP_LIBRARY_PATH` and `CDSP_LIBRARY_PATH` via `NpuHardwareManager.mergeDspLibraryPath(...)` so existing vendor DSP paths are never clobbered.
- **Gemma 4 E2B GPU/CPU & Pipeline Stability (`GemmaTextProcessor`, `SmartPipeline`, `ParakeetV3LiteRtRecognizer`):**
  - Disabled speculative MTP decoding on CPU and restricted GPU MTP to Qualcomm Adreno; moved LiteRT-LM shader caches to persistent `noBackupFilesDir/litert_llm_cache/<llm>/<backend>` with a 24-hour TTL auto-expiry for crash lockouts; bumped `RUNTIME_CACHE_STAMP_VERSION` to `v3`.
  - Fixed zombie-engine reinit resets (`activeCandidateIndex = -1`, rethrow on reinit failure), narrowed `ThinkingBudgetExhaustedException` catches, included `thinkingEffort` in system prompt cache keys, and fixed `benchmarkPromptCaching` thinking flags.
  - Dispatched `evictCachedSystemPrompt()` asynchronously off the Main thread in `onTrimMemory` / `onScreenInteractiveChanged(false)`, serialized `reloadSettings*`, guarded idle eviction while recording/streaming, surfaced active LLM load errors in `ModelLoadState.ERROR`, and fixed unreachable `AUTO` guards in `ParakeetV3LiteRtRecognizer`.
- **Dictation, Mic-Leak & Streaming Session Races (`AudioRecordingController`, `FloatingBubbleService`, `NemotronLiveDictationSession`, `StreamingDictationSession`):**
  - Added `onCaptureError` with RMS reset on `AudioRecord.read() < 0` to abort cleanly with a `"Microphone interrupted"` toast instead of leaving the bubble stuck recording.
  - Guarded `startRecording()` before and after mic open with `recordingCycleId`, cleared stale progress on mic-open failure, removed the `VOZ_EAR` download-check bypass, cancelled Nemotron on screen-off, and snapshotted `recordingCycleSettings` for stop-phase labels.
  - Awaited `cancelAndJoin()` + `NonCancellable` release in `NemotronLiveDictationSession.cancel()`; synchronized `preCleanedSegments` and added `CLEANUP_TAGGER_V3_1` to `effectiveGuardPreset` in `StreamingDictationSession`.
- **Download Manager & Foreground Service Hardening (`ModelDownloadManager`):**
  - Replaced `replacingSubvariantJob` with explicit `activeJob === myJob` ownership checks and `priorJob.cancelAndJoin()` before opening `.part` files; stored active `HttpURLConnection` in `AtomicReference` for immediate off-Main disconnect on cancellation.
  - Added `HTTP 416` reset-and-retry-once, fast-fail `FatalHttpException` on `400/401/403/404/410`, `Content-Range` validation on `HTTP 206`, thread-safe `queueStatuses` under `queueLock`, `processedModels`-based queue iteration, live queue totals in progress callbacks, and `llmProvider = LlmProviderMode.LOCAL` on auto-enable.
  - Hardened `ModelDownloadService` with `START_NOT_STICKY`, `>= 500 ms` notification throttling, and Android 15 `onTimeout()`.
- **Storage Indicator, Settings Races & Accessibility Text Injection (`ModelSettings`, `SpeechRecognitionSettingsSection`, `MainActivity`, `TextInjectionAccessibilityService`):**
  - Added distinct-file deduplication when `aotSoc == null` (`Parakeet Ultra`, `Parakeet V3`), included `noBackupFilesDir` / `openflow_aot_compiled` / `litert_npu_cache` in `modelCacheDirectoryBytes()` and `deleteModelCache()`, fixed nested artifact cache checks (Cohere `ONNX_W4A8`), fixed `deleteModelDirectoryTree` prefix eviction (`|`), and counted freed bytes strictly on actual file deletion.
  - Added `hasLoadedStorage` (`"Calculating..."`), real measured disk usage in Resource Summary, orphaned-partial `"Delete"` handling, fresh `ModelSettings.load(context)` reloads in async callbacks, `withSttEngine(...)` + `cancelAllSttAutoEnables(...)` consistency, and 250 ms `customPromptDraft` debouncing.
  - Switched `MainActivity.onResume` to `refreshStatusSnapshotAsync()`, added `onUnbind()` cleanup, extended `verifyNodeChangedAfterAction` polling (`20/45/85/120 ms`), guarded `ACTION_SET_TEXT` against wiping unreadable buffers, and prevented double-paste fallthrough on `OPAQUE_UNVERIFIED_PASTE_SENT`.

## [2.53.0] - 2026-12-20

### Fixed
- **Android 15 SELinux-Compliant Qualcomm NPU Packaging & Symlinked Dispatch Dir (`app/build.gradle.kts`, `AndroidManifest.xml`, `LiteRtNpuLibraryManager`):**
  - Packaged all 8 ARM64 QAIRT `2.52.0` host libraries (`libQnnHtp.so`, `libQnnSystem.so`, `libQnnHtpV{69,73,75,79,81,85}Stub.so`, all 16 KB `0x4000`-aligned) directly into `jniLibs/arm64-v8a/` (`nativeLibraryDir`) so Android 15 allows `dlopen()` cleanly, keeping only the 6 Hexagon DSP Skels (`ELF machine 164`) compressed in `assets/qnnlibs_litert/`.
  - Updated `LiteRtNpuLibraryManager` to build isolated per-vendor dispatch directories using symbolic links (`Os.symlink` / `Files.createSymbolicLink`) directly into `nativeLibraryDir` (never copying ARM64 `.so` binaries into `noBackupFilesDir`), purging conflicting vendor dispatch/plugin entries including broken symlinks.
  - Removed `libQnnHtp.so` and `libQnnSystem.so` from `<uses-native-library>` in `AndroidManifest.xml` so older vendor system QNN libraries cannot shadow the bundled QAIRT `2.52.0` runtime.
- **Restored LiteRT `2.4.2` + QAIRT `2.52.0` Stability & Scoped Gemma 4 E2B NPU Recovery (`app/build.gradle.kts`, `OnDeviceAotCompiler`, `GemmaTextProcessor`, `SmartPipeline`):**
  - Reverted `litert`, `litert-gpu`, and `litert-npu-runtime-*` back to `2.4.2` and `qnn-runtime` back to `2.52.0` (aligned with `litertlm-android:0.19.1`), and left `speculativeDecodingConfig = null` on NPU paths.
  - Removed aggressive global `requiresExclusiveNpuStaging` teardown across non-Gemma engines and replaced it with a surgical retry-once fallback solely when `Gemma 4 E2B` (`NPU_AOT`) initialization fails while a LiteRT NPU STT session is loaded.
  - Kept the `"Loading Voz"` status fix in `StreamingDictationSession` and `SmartPipeline`.
- **Storage Indicator Accuracy, `GEMMA_4_E2B` Handling & Live Refresh (`ModelSettings`, `SpeechRecognitionSettingsSection`):**
  - Added `DesertAntModelStorage.computeStorageBreakdown(...)` using real on-disk bytes (never inflated `expectedBytes`) and clamping multi-variant totals so `In use + Unused == Total`.
  - Fixed `gemma4VariantOwnFiles` / `canDeleteGemma4Variant` so `NPU_AOT` never aliases `STANDARD` when `aotSoc == null`, added `GEMMA_4_E2B` to `deleteAllInactiveModels`, and fixed `GEMMA_4_E2B` Storage badges (`Active` / no false `Partial`), variant counts, and action button suppression.
  - Added `ON_RESUME` lifecycle refresh plus reactive refresh keys for active downloads, pause/error states, and AoT compilation.

### Changed
- **Removed Manual Acceleration Selector (`SpeechRecognitionSettingsSection`, `ModelSettings`):**
  - Removed the `Acceleration` (`Auto` / `NPU` / `GPU` / `CPU`) radio selector card from Settings and locked `ModelSettings.load()` / `save()` unconditionally to `HardwareAccelerator.AUTO` (resetting any legacy saved manual selection automatically).

## [2.52.0] - 2026-12-19

### Fixed
- **Fixed `"Loading Voz"` Bubble Status Bug on Non-Voz STT Engines (`StreamingDictationSession`, `SmartPipeline`, `FloatingBubbleService`):**
  - Fixed `emitStopPhaseChunkProgress` checking `pipeline.isVozReady` and displaying `"Loading Voz"` on non-Voz engines (`Parakeet Ultra`, `Parakeet V3`, `Fluid Speech Pro`, `Whisper`, `Cohere`, `Parakeet Redux`, `Nemotron`) whenever `Voz` was not downloaded. It now checks `pipeline.isActiveBatchSttReady` and delegates to the shared `SmartPipeline.loadingLabelForSttEngine(...)`.
  - Fixed `isEarlyLanguagePreDetectEligible` to require `activeSnap.activeSttEngine == SttEngine.VOZ_EAR` instead of checking only legacy flags.
- **Fixed Gemma 4 E2B NPU AoT Failure & Dual-LiteRT Qualcomm Dispatch Conflict (`build.gradle.kts`, `LiteRtNpuLibraryManager`, `OnDeviceAotCompiler`, `GemmaTextProcessor`, `SmartPipeline`):**
  - Upgraded to **LiteRT `2.5.0`** (`litert:2.5.0` / `litert-gpu:2.5.0` / `litert-npu-runtime-*:2.5.0`) and **QAIRT `2.53.0`** while staying on **LiteRT-LM `0.19.1`** (Java 21 / AGP 8.7 compatible, identical `LiteRtDispatchQueryInterface` ABI, default handwritten NPU acceleration enabled in C++). LiteRT `2.5.0` adds the mutex + already-initialized guard in `libLiteRtDispatch_Qualcomm.so::Initialize()` and Android 34+ `PurgeNativeHeap()` Scudo heap cleanup, eliminating the `LiteRT 2.4.2` dispatch collision between STT and Gemma 4 E2B.
  - Updated `LiteRtNpuLibraryManager` to stage `litert_npu_qnn_253` / `litert_npu_qnn_253_prepare` and automatically purge legacy `litert_npu_qnn_252*` caches; bumped `GemmaTextProcessor` and `OnDeviceAotCompiler` runtime cache stamps so prior `v2.51.0` crash-count sentinels are cleanly wiped on upgrade.
  - Enforced exclusive LiteRT NPU staging in `SmartPipeline` between LiteRT NPU STT engines (`Parakeet Ultra LiteRT`, `Parakeet V3 LiteRT`, local `Voz`) and `Gemma 4 E2B` (`NPU_AOT`) so Hexagon HTP never holds two competing LiteRT NPU contexts simultaneously during recording overlap, benchmarking, or post-processing; also fixed `loadedGemma4Variant` staleness tracking and surfaced `lastGemmaLoadError` in status updates while always preserving raw dictated text.
  - Prevented `GemmaTextProcessor.buildBackendCandidates` from appending impossible `GPU`/`CPU` fallbacks onto pre-compiled NPU-only `DISPATCH_OP` binaries so real NPU errors are preserved.
  - Migrated deprecated `enableSpeculativeDecoding` flags to `SpeculativeDecodingConfig` across `GemmaTextProcessor` and `OnDeviceAotCompiler`.
  - Added regression unit tests in `ExynosAndAotCompilerTest`.

## [2.51.0] - 2026-12-19

### Added
- **Pre-Compiled NPU AOT Support for Gemma 4 E2B (~1.8–3.4s Cold Load on Flagship Snapdragon SoCs):**
  - Added `Gemma4E2bAotSoc` covering 9 verified pre-compiled `.litertlm` NPU/TPU bundles pinned to immutable Hugging Face commits with SHA-256 verification: **Snapdragon 8 Elite Gen 5 (`SM8850`)**, **Snapdragon 8 Elite (`SM8750`)**, **Snapdragon 8 Gen 3 (`SM8650`)**, **Snapdragon 8 Gen 2 (`SM8550`)**, **Snapdragon 8 Gen 1 (`SM8450`)**, **Qualcomm `QCS8275`**, **MediaTek Dimensity 9300 (`MT6989`)**, **Google Tensor G5** (SDK 37+), and **Google Tensor G6** — with explicit exclusion guards preventing `SM8950`/`SM8975` ("8 Elite Gen 6") and `SM8475` ("8+ Gen 1") misclassification.
  - Added `Gemma4E2bVariant` (`NPU_AOT` | `STANDARD`), persistent preference `gemma4_e2b_variant` with non-breaking upgrade migration (keeping existing `STANDARD` users on their already-downloaded universal file until they switch), `DesertAntModelStorage` per-variant helpers, and `ModelDownloadManager.startGemma4VariantQueue`.
  - Updated `GemmaTextProcessor` to select the SoC's pre-compiled AOT bundle when `NPU_AOT` is active, force `activationDataType = null` on NPU/Tensor backends, pass `includeCompilerPlugin = false` (skipping the 90 MB `libQnnHtpPrepare.so` compiler plugin for fast loads), configure `LITERT_DISPATCH_LIBRARY_DIR` / `ADSP_LIBRARY_PATH` / `CDSP_LIBRARY_PATH` / `QNN_LIBRARY_PATH` before `Engine.initialize()`, and default pre-compiled AOT bundles to static `4,096`-token KV context.
  - Added **`NPU AoT` | `GPU / CPU`** variant selector, accurate MB/GB size labels, per-variant Storage cleanup, and green `On-Device AoT [Pre-compiled AoT]` status badge in Settings (`SpeechRecognitionSettingsSection`, `OnDeviceAotCompiler`, `SmartPipeline`).
  - Added 4 unit tests in `ExynosAndAotCompilerTest` verifying SoC detection + negative guards, SHA-256/pinned-URL integrity, variant defaults/delete guards, and `GemmaTextProcessor` AOT routing.

### Fixed
- **Pinned Universal `gemma-4-E2B-it.litertlm` Download URL:** Pinned `GEMMA_4_E2B_STANDARD_ARTIFACT` to verified commit `2d74ac41a33d7da82f39f7d5720a04c68514a103` so downloads match the stored SHA-256 after upstream `litert-community` replaced `main`.

## [2.50.0] - 2026-12-14

### Fixed & Changed
- **Removed Unsupported ONNX QNN EP Calls & Hidden Unavailable AoT Cards (`NpuHardwareManager`, `OnDeviceAotCompiler`, `SpeechRecognitionSettingsSection`):**
  - Removed dead `sessionOptions.addQnn(...)` and ONNX QNN `EPContext` AoT paths (`OnnxModelSet`, `ONNX_QNN_AOT`, `resolveCompiledOnnxContextFile`, `resolveStagedQnnHtpLibPath`) since `com.microsoft.onnxruntime:onnxruntime-android:1.27.0` does not compile QNN Execution Provider (`ORT_INVALID_ARGUMENT: QNN execution provider is not supported in this build.`). ONNX models (`CleanupTagger V3.1`, `Fluid Speech Pro`, `Cohere Transcribe 2 Nano`, `Parakeet Redux`, `Whisper`, `Nemotron`) cleanly cascade `NNAPI -> XNNPACK -> CPU` with zero wasted QAIRT staging.
  - Removed non-AoT CPU XNNPACK pseudo-AoT fallback (`LITERT_XNNPACK_CACHE`) and added `ModelInfo.supportedBackends(Modality.TEXT)` capability inspection (`inspectLiteRtLmNpuSupport`) so both `OnDeviceAotCompiler` and `GemmaTextProcessor` skip `Backend.NPU` on CPU/GPU-only `.litertlm` bundles.
  - Updated `OnDeviceAotCompileCard` to hide completely whenever AoT is unsupported on the active model/device (and before IO status inspection settles), eliminating broken `"Failed"` / `"Recompile AoT"` / `"Info"` cards.
  - Added automatic one-time purge (`purgeUnsupportedLegacyCaches`) of legacy `openflow_aot_compiled/` directories (including `llm_cleanup_tagger_v3_1` and `onnx_ctx_map.json`) from prior versions and auto-reset of stale `UNSUPPORTED`/`FAILED` metadata across runtime/build upgrades.
  - Updated `ExynosAndAotCompilerTest` covering legacy AoT cache purging, stale `UNSUPPORTED`/`FAILED` invalidation, and `isUnsupportedAotThrowable`.

## [2.49.0] - 2026-12-14

### Changed
- **Strict Model & Device Eligibility for `"Compile AoT"` (`OnDeviceAotCompiler`, `SpeechRecognitionSettingsSection`, `ExynosAndAotCompilerTest`):**
  - Restricted the `"Compile AoT"` UI card and `resolveSttTarget` / `resolveLocalAiTarget` strictly to models and runtimes that actually support AoT compilation: **Parakeet Ultra** (`LITERT_NPU`, `LITERT_FP16`), **Parakeet V3** (`LITERT_NPU`, `LITERT_INT8`), and **Gemma 4 E2B** (or custom side-loaded `*_npu.litertlm` models) on devices with an active on-device LiteRT NPU compiler plugin.
  - Hid `"Compile AoT"` for ONNX/GGUF models (`Fluid Speech Pro`, `Cohere Transcribe 2 Nano`, `Parakeet Redux`, `Nemotron 3.5 Live`, `CleanupTagger V3.1`, `Cleanup 1`, `ONNX_*` variants), `Voz + Ear`, CPU-only `Parakeet Ultra (LRT I8)`, dynamic-range `Whisper` models, and `S1-mini`'s standard CPU/GPU export; also hid the compile button on `UNSUPPORTED` cards while preserving `Clear`.
  - Added `supportsSttAotCompilation` and `supportsLocalAiAotCompilation` unit tests in `ExynosAndAotCompilerTest`.

## [2.48.0] - 2026-12-14

### Changed
- **Explicit Download Button for Default `Voz + Ear` (`MainActivity`, `SpeechRecognitionSettingsSection`, `OnboardingScreen`):**
  - Fresh installs now open directly into OpenFlow with **Voz + Ear** selected by default and an explicit **Download Voz + Ear** button instead of forcing the upfront onboarding download gate.
  - Toggling **Ear** ON in Settings no longer auto-downloads; it enables Ear cleanly and displays the explicit **Download Ear** / **Download Voz + Ear** button (deduplicated alongside any Resume/Error state and showing neutral `"On-device"` while storage checks settle).
  - Added a `"Download later"` option in `OnboardingScreen`.

## [2.47.0] - 2026-12-14

### Added
- **Direct Local <-> Remote API Switcher for `Voz + Ear` (`ModelSettings`, `SpeechRecognitionSettingsSection`, `RemoteEndpointSettingsComponents`):**
  - Added `VozEarMode` (`LOCAL`, `REMOTE`, `HYBRID`) and state-preserving transition helpers (`withLocalVozAndEar()`, `withRemoteVozAndEar()`, `withVozRemote(...)`, `withEarRemote(...)`) in `ModelSettings`.
  - Added a top-level **Local | Remote API** 2-tile switcher directly inside the **Voz + Ear** recognition card along with per-model **Local | Remote** segmented pills (`VozEarSourceToggle`) on both **Voz** and **Ear** and a unified **Download Voz / Download Voz + Ear** action button whenever local weights are missing.
  - Updated `RemoteAudioModelsCollapsibleSection` to label clearly as **Remote Endpoint Settings**, auto-expand whenever remote mode needs URL/model setup, and avoid duplicate remote switches.

### Fixed
- **Unconfigured Remote Voz/Ear Pipeline & Bubble Transitions (`SmartPipeline`, `FloatingBubbleService`, `SpeechRecognitionSettingsSection`):**
  - Updated `SmartPipeline` (`initialize`, `prewarmForRecording`, `reloadSettings`, `ensureVozLocked`, `ensureAuxiliaryModelsLocked`, `areEnabledModelsReadyOrStandbyLocked`, `isActiveSttDownloadedLocked`) and `FloatingBubbleService` so switching to Remote Voz or Remote Ear before finishing endpoint URL/model entry cleanly closes local models and reports setup-needed status instead of loading or falling back to local Voz/Ear.
  - Fixed `handleOptionalToggle` for `DesertAntModel.EAR` so toggling Ear on while Remote Ear is selected never triggers an accidental local Ear download.
  - Added unit tests in `SmartPipelineTest` covering `VozEarMode` and `Local`/`Remote`/`Hybrid` switching helpers.

## [2.46.0] - 2026-12-14

### Added
- **Samsung Exynos AI LiteCore / ENN Dispatch (`libLiteRtDispatch_Samsung.so`, `LiteRtNpuLibraryManager`, `NpuHardwareManager`, `ExynosAotSoc`):**
  - Compiled a self-contained Apache-2.0 native LiteRT dispatch plugin (`app/src/main/cpp/samsung_dispatch/`) implementing LiteRT `v2.4.2`'s `LiteRtDispatchInterface_V1` (`LiteRtDispatchQueryInterface`), `"LSSH"` FlatBuffers header parsing with separated weights & DMA-BUF tensor buffers, and dynamic runtime resolution of Samsung's system `libenn_public_api_cpp.so`.
  - Added Exynos 2400 (`S5E9945`), Exynos 2500 (`S5E9955`), and Exynos 2600 (`S5E9965`) hardware detection (`NpuVendor.SAMSUNG_EXYNOS`) and local Exynos AoT `.tflite` binary discovery (`Samsung_E9965` / `E9955` / `E9945`) for Parakeet Ultra and Parakeet V3 without broken upstream URLs.
- **Universal On-Device `"Compile AoT"` Compiler (`OnDeviceAotCompiler`, `SpeechRecognitionSettingsSection`):**
  - Added an on-device **"Compile AoT"** card inside both the **Speech Recognition Engine** and **Local AI** Settings sections with progress status, recompile/clear actions, active-model RAM eviction before compilation, crash-lockfile (`_openflow_aot_compile.lock`) recovery, and automatic stale cache invalidation on model/OS/runtime changes.
  - Compiles LiteRT NPU `CompilationCache` binaries (with fallback to GPU OpenCL AoT program caches and CPU XNNPACK weight caches), ONNX Runtime Qualcomm QNN HTP `EPContext` models (`ep.context_enable=1` + `ep.context_embed_mode=1` + `onnx_ctx_map.json`), and LiteRT-LM NPU caches across Whisper, Parakeet, Fluid Speech Pro, Cohere, Nemotron, and Local AI models.
- **Flagship Snapdragon 8 Elite Gen 6 Support & Unit Tests (`ParakeetUltraAotSoc`, `ExynosAndAotCompilerTest`, `ParakeetUltraTest`):**
  - Added verified Parakeet Ultra AoT binaries for `QUALCOMM_SM8950` and `QUALCOMM_SM8975` (`Hexagon V85 HTP`) alongside Galaxy S25 Snapdragon 8 Elite (`SM8750`) / `SM8850`.
  - Added `ExynosAndAotCompilerTest` and updated `ParakeetUltraTest` covering Exynos classification, isolation of `libLiteRtDispatch_Samsung.so`, `SM8950`/`SM8975`, `EPContext` marker boundary scans, and `OnDeviceAotCompiler` state/crash-lock transitions.

### Changed
- **LiteRT `2.4.2`, LiteRT-LM `0.19.1`, & Qualcomm QAIRT `2.52.0` Alignment (`app/build.gradle.kts`, `NpuHardwareManager`, `GemmaTextProcessor`):**
  - Upgraded LiteRT runtime/NPU dispatch dependencies to `2.4.2`, LiteRT-LM to `0.19.1` (JDK 21 compatible + `LiteRtDispatchQueryInterface` ABI), and `com.qualcomm.qti:qnn-runtime` to `2.52.0@aar` (staging `libQnnHtpV85Skel/Stub.so` and extracting `libQnnHtpPrepare.so` on demand from compressed assets for on-device Qualcomm HTP graph compilation).
  - Fixed `NpuHardwareManager` ONNX QNN `backend_path` to resolve the staged QAIRT `libQnnHtp.so` (`resolveStagedQnnHtpLibPath`) and wired persistent AoT caches into `ParakeetUltraLiteRtRecognizer`, `ParakeetV3LiteRtRecognizer`, `WhisperLiteRtRecognizer`, and `GemmaTextProcessor`.

## [2.45.0] - 2026-12-14

### Changed
- **Model Card Size Labels (STT & Local AI Pickers):** Extracted a shared `ModelPickerOptionCard` component and added formatted megabyte sizes (e.g., `1,197 MB`, `1,207 MB`, `765 MB`, `26 MB`) to the lower-right corner of every model card in both the **Speech Recognition Engine** and **Local AI Model** picker sheets.
- **Recommended Engines Verified:** Confirmed the **Recommended** section in the Speech Recognition Engine picker highlights **Voz + Ear**, **Parakeet Ultra**, and **Fluid Speech Pro**, with **Parakeet V3** listed under **Other Engines**.

## [2.44.0] - 2026-12-14

### Fixed
- **HTTP `307`/`308` Redirect Download Bug (`ModelDownloadManager`, `DesertAntModelStorage`):**
  - Implemented explicit `HTTP 301/302/303/307/308` redirect following in `ModelDownloadManager.openConnectionFollowingRedirects()` (`instanceFollowRedirects = false`) while preserving `Accept-Encoding: identity` and `Range: bytes=<offset>-` across hops. Fixes Hugging Face non-LFS `307` failures that broke **Fluid Speech Pro** (`vocab.txt`), **Parakeet V3**, **Whisper**, **Cohere Transcribe 2 Nano**, **Parakeet Ultra**, and **Parakeet Redux** downloads.
  - Updated `DesertAntModelStorage.writeModelManifestAndStamp()` to merge existing `.openflow_verified` entries when caching multiple quantizations in the same revision directory, and fixed variant-aware Download/Resume state + error button deduplication in `SpeechRecognitionSettingsSection` (`VariantDownloadControlBlock`).
- **Whisper ONNX & LiteRT Inference Overhaul (`WhisperOnnxRecognizer`, `WhisperLiteRtRecognizer`, `WhisperTokenizer`, `WhisperVariant`):**
  - Replaced ONNX `Q4F16`/`FP16` (incompatible with `onnxruntime-android:1.27.0` CPU EP lacking FP16 `Conv`/`Softmax`/`ReduceMean`/`Sqrt` kernels) with **`Q4`** (`encoder_model_q4.onnx` / `decoder_model_merged_q4.onnx`, FP32 activations + 4-bit `MatMulNBits<float>`) alongside **`INT8`**, with seamless legacy settings migration and automatic cleanup of orphaned v2.43.0 FP16 files.
  - Rewrote `WhisperLiteRtRecognizer` to resolve `decode` signature inputs dynamically via `resolveDecodeInputRoles` and execute named `TensorBuffer` maps (fixing swapped `decode` signature vs subgraph tensor orders on `Turbo`, `Large V3`, and `Medium`), fixed `MASKED_OUT` to `-1e9f` (preventing softmax `-Infinity`/`NaN`), initialized unused `tokenIds` slots with `eot` (`50257`), and ran dynamic-range LiteRT Whisper graphs on validated CPU XNNPACK (with explicit-only GPU OpenCL FP32).
  - Added OpenAI Whisper's 82 `suppress_tokens`, step-0 `begin_suppress_tokens` (`220` + voiced `eot` guard), `<|nospeech|>` silence gating, canonical rank-1 BOOL tensor creation for `use_cache_branch`, and searchable 99-language modal sheet (`WhisperLanguagePickerSheet`).
- **Safe Dynamic-Shape ONNX Acceleration (`NpuHardwareManager`, `SmartPipeline`, `ParakeetUltraOnnxRecognizer`, `ParakeetV3LiteRtRecognizer`, `CleanupTaggerV3Processor`):**
  - Added `allowNnapiFp16` control to `NpuHardwareManager` and kept dynamic-shape ONNX Transformer/Conformer/NLP graphs on accurate XNNPACK SIMD CPU under `AUTO` (disabling `NNAPIFlags.USE_FP16` truncation on NPU-requested sessions).

### Changed
- **Recommended Engines (`SttEngine`, `NewSttModelsTest`):**
  - Updated **Recommended** engines to **`Voz + Ear`**, **`Parakeet Ultra`**, and **`Fluid Speech Pro`**, moving **`Parakeet V3`** into **Other Engines**.
  - Added unit tests for HTTP `307`/`308` + `Range` redirects, `.openflow_verified` multi-variant preservation, LiteRT Whisper dynamic role resolution, Whisper token suppression / `<|nospeech|>` math, and updated engine categories (`NewSttModelsTest`).

## [2.43.0] - 2026-12-13

### Added
- **Anomaly `CleanupTagger V3.1` (`anomalyco/hex`, MIT) as Default Local AI Model (`CleanupTaggerV3Processor`, `ModelSettings`, `ModelDownloadManager`, `SmartPipeline`):**
  - Added **CleanupTagger V3.1 by Anomaly** (`26 MB` zip / `cleanup_tagger_v3.int8.onnx` + `tokenizer.json` + `runtime.json`, SHA-256 verified) as the default `selectedLlmModel` when Local AI is enabled, while keeping **AI Formatting Off by default** (`gemmaEnabled = false`) on fresh installs.
  - Implemented pure-Kotlin ONNX Runtime schema-v3 sequence tagging (`CleanupTaggerStyle.PROSE` / `CASUAL`, lossless atomization, 15-state action CRF, posterior-gated 11-state BIO ITN CRF, bilinear punctuation-pair readout, `ProtectedTerms` safety vetoes, and deterministic ITN).
- **6 New On-Device Speech Recognition Engines (`ParakeetV3LiteRtRecognizer`, `WhisperOnnxRecognizer`, `WhisperLiteRtRecognizer`, `AudioMelFrontend`, `WhisperTokenizer`, `ParakeetUltraOnnxRecognizer`, `SmartPipeline`):**
  - **Parakeet V3** (`nvidia/parakeet-tdt-0.6b-v3`, CC-BY-4.0): 25 European languages with built-in punctuation across **LiteRT NPU** (AOT binaries for 21 Snapdragon / Dimensity / Tensor SoCs), **LiteRT INT8** (`~587 MB`), and **ONNX INT8** (`~640 MB`).
  - **Fluid Speech Pro by FluidVoice** (`FluidVoice-Labs/fluid-speech-pro-onnx`, CC-BY-4.0): 25 European languages with built-in punctuation, instant **`Clean` | `Verbatim`** toggle sharing external `.data` weights, and **`INT8`** (`~765 MB`) / **`FP32`** (`~2.49 GB`) quantizations.
  - **Whisper Family (`Large V3 Turbo`, `Large V3`, `Medium`, `Small`, MIT):** 99 languages with optional Auto language detection and built-in punctuation; ONNX (`Q4F16`, `INT8`, `FP16`) across all 4 families and LiteRT (`LRT I4`, `LRT I8`) on `Medium`, `Large V3`, and `Large V3 Turbo`.
- **Unit Test Coverage:** Added `CleanupTaggerV3Test` and `NewSttModelsTest` covering the new STT/LLM catalogs, SHA-256 manifests, CRF/veto/ITN logic, Whisper/NeMo mel frontends, and BPE tokenizer decoding, and updated existing suite defaults for `CLEANUP_TAGGER_V3_1`.

### Changed
- **Grouped Material 3 Model Pickers & Universal Hardware Acceleration (`SpeechRecognitionSettingsSection`, `NpuHardwareManager`):**
  - Replaced plain engine & LLM dropdowns with grouped Material 3 bottom-sheet pickers (`SttEnginePickerSheet`: `Recommended`, `Whisper · 99 langs`, `Other Engines`; `LocalAiModelPickerSheet`) with concise descriptions and zero automatic downloads on selection.
  - Unified ONNX Runtime session configuration (`NpuHardwareManager.createAcceleratedOnnxSession`) and LiteRT NPU environment initialization (`createLiteRtNpuEnvironment`) and enabled the **Acceleration** selector (`Auto / NPU / GPU / CPU`) across all **11 STT engines** and Local AI models.

## [2.42.0] - 2026-12-13

### Fixed
- **Voz + Ear Dictation-Start Cutoff Bug (Both Local `Voz` and Remote `Voz` API — `AudioChunking`, `AudioRecordingController`, `ChunkTimestampAligner`, `StreamingDictationSession`, `SmartPipeline`):**
  - **Eliminated False `SILENCE_DISCARD` Start Erasure:** Added a whisper-sensitive dead-air safety guard (`hasAnyPossibleSpeechInFrames`, `0.0022f` floor independent of `silenceThreshold` and `adaptiveSilenceThreshold`) in `findStreamingCut()` so soft opening speech or AGC ramp-up audio is never silently dropped from the start of the live PCM buffer (either via the `< MIN_SPEECH_FRAMES` path or the `candidates` fallback path). Also cleared stale `VALLEY_OVERLAP` nominal cut metadata whenever genuine dead air is discarded in `AudioRecordingController.extractStreamingChunkDetailed()`.
  - **Lossless Word-Timestamp Sanitization & Overlap Alignment (`ChunkTimestampAligner`):**
    - Sanitized external `Transcription.words` timestamps (`sanitizeRawWordTimestamps`) before alignment: auto-rescales millisecond word timestamps to seconds, rejects `NaN`, collapsed zero-span, and wildly out-of-range timestamps cleanly (falling back to proportional timing with `hasReliableWordTimestamps = false`), and refuses to wipe out earlier chunks (`accWords`) in `applyTimeCrossoverAlignment()` or `findBestOverlapAnchor()`.
    - Restricted acoustic-overlap merging strictly to `CutKind.VALLEY_OVERLAP` seams (or untagged overlapping boundaries `> 0.25 s`), added a pure lexical boundary overlap matcher (`findBoundaryLexicalOverlapAnchor`), and always fell back to `applyPauseSeamMerge` instead of dropping leading dictation segments.
  - **Voz + Ear Pre-Detection, Blank Chunk Retry & Prefix Recovery:** Raised early live `Ear` pre-detection thresholds (`>= 1.2 s` trimmed / `>= 500 ms` sustained speech; `1.6 s` / `3.0 s` wake targets and skipped pre-detect polling for non-Voz engines), retried blank-text voiced live chunks & blank Remote `Voz` responses once with auto-detect (no language hint), prevented blank streaming overlap prefixes from advancing `nextUncleanedChunkIndex`, and lowered the whole-dictation head-anchor recovery threshold in `reconcileWholeDictationWithRawVoz()` to `>= 6` words (with cleanup-aware preset handling for `S1-mini` and `Spokenly Cleanup 1`).
  - Added regression tests across `AudioChunkingTest` and `SmartPipelineTest`.

## [2.41.0] - 2026-12-08

### Removed
- **Experimental On-Device NPU Compiler (`OnDeviceNpuCompiler`):**
  - Removed the opt-in on-device LiteRT-LM NPU compiler toggle, persistent `openflow_npu_compiled` cache, and Compile/Clear settings controls for `S1-mini` and `Gemma 4 E2B`.
  - Retained the **`llama.cpp` Qualcomm Hexagon HTP NPU backend** (`OpenFlowLlamaJni`, `LlamaHexagonManager`, `libggml-hexagon.so`, and Hexagon CDSP skeletons) for **`Spokenly Cleanup 1`** with automatic CPU fallback.

## [2.40.0] - 2026-12-08

### Added
- **`llama.cpp` Qualcomm Hexagon HTP NPU Backend (`OpenFlowLlamaJni`, `LlamaHexagonManager`, `openflow_llama_jni.cpp`):**
  - Replaced the CPU-only `llama-android:0.1.1` AAR with a custom NDK/CMake JNI bridge (`libopenflow_llama_jni.so`) built against `llama.cpp v1.1.1` + Hexagon SDK `6.7.0.0` binaries (`leehack/llamadart-native`, MIT) bundling `libggml-hexagon.so` and compressed Hexagon CDSP skeletons (`libggml-htp-v73.so` / `v75` / `v79` / `v81` / `v85`).
  - Enabled **`Spokenly Cleanup 1` (`cleanup-1-q8_0.gguf`)** to offload layers directly to Qualcomm Hexagon **`HTP0`** NPU when Acceleration is `Auto` or `NPU` (with crash-sentinel tracking and automatic CPU fallback), and enabled the Hardware Acceleration selector whenever any Local AI model is active.
- **Experimental One-Time On-Device NPU Compiler (`OnDeviceNpuCompiler`, `GemmaTextProcessor`, `SpeechRecognitionSettingsSection`, `ModelSettings`):**
  - Added an **On-Device NPU Compiler (`Experimental · Compile once after download`)** toggle and persistent binary cache (`noBackupFilesDir/openflow_npu_compiled/<modelId>`) for LiteRT-LM models (**`S1-mini`** and **`Gemma 4 E2B`**) using isolated vendor NPU dispatch/compiler plugin libraries (`LiteRtNpuLibraryManager`).
  - Compiles once automatically after model download (when enabled) or manually via **`Compile for NPU` / `Recompile` / `Clear`**, tracks compiled status (`Not compiled` / `Compiling...` / `Compiled` / `Stale` / `Failed` with OS/model-size invalidation and native crash recovery), and reuses the compiled NPU binary on future loads.
  - Added `HexagonAndNpuCompilerTest` and updated `Cleanup1LlmTest` and `SmartPipelineTest`.

## [2.39.0] - 2026-12-08

### Added
- **Parakeet Redux (`moondream/parakeet-redux`, CC-BY-4.0) Ultra-Low-RAM On-Device STT (`ParakeetReduxRecognizer`, `SmartPipeline`, `ModelSettings`, `ModelDownloadManager`, `FloatingBubbleService`, `StreamingDictationSession`, `SpeechRecognitionSettingsSection`, `DictationChunkingSettingsSection`, `MainActivity`):**
  - Added **Parakeet Redux** (`199 MB` / `208,330,200 B`, `290 MB` estimated peak RAM) to the top **Recognition Engine** dropdown (`199 MB · 25 langs · Low RAM`) with **zero auto-download on click** and explicit Download / Pause / Resume / Retry + Storage Management controls.
  - Upgraded `com.microsoft.onnxruntime:onnxruntime-android` from `1.20.0` to **`1.27.0`** to enable 2-bit `MatMulNBits` ARM64 kernels for the pinned `Olicorne/parakeet-tdt-0.6b-v3-redux-onnx` artifacts (`nemo128.onnx`, `w2a8/encoder-model.w2a8.onnx`, `int8/decoder_joint-model.int8.onnx`, `vocab.txt`, all SHA-256 verified).
  - Tuned `ParakeetReduxRecognizer` for low-RAM devices: CPU arena & memory pattern disabled, intra-op spinning disabled, optional weight prepacking disabled under memory pressure, `12s` / `18s` attention windows, `2` / `4` encoder threads, automatic low-memory retry on failure, `Ear` bypass, Custom Vocabulary biasing, optional `Punct` / `MiniLM V2`, Dictation Chunking, and Local AI / Cloud API formatting.
  - Added `ParakeetReduxTest` covering catalog metadata, pinned artifact byte total & SHA-256 hashes, `ModelSettings` footprint/RAM/Punct bypass rules, and low-memory window/thread helpers.

## [2.38.0] - 2026-12-08

### Changed
- **Cohere Transcribe 2 Nano Default Mode (`CohereTranscriptMode.VERBATIM`):**
  - Changed the default **Cohere Transcribe 2 Nano** transcript mode from `Clean` to **`Verbatim`** (`<|verbatim|>`) across `ModelSettings`, `CohereTranscribeRecognizer.transcribe`, and one-time upgrade migration (`cohere_verbatim_default_migrated`) so selecting Cohere Transcribe defaults to Verbatim while preserving subsequent user switches to `Clean`.
  - Ordered the **Mode** pill selector as **`Verbatim` | `Clean`** and updated `CohereTranscribeTest` coverage.

## [2.37.0] - 2026-12-08

### Added
- **Cohere Transcribe 2 Nano (`CohereLabs/cohere-transcribe-2.0-nano`, Apache-2.0) On-Device Speech Recognition (`CohereTranscribeRecognizer`, `SmartPipeline`, `ModelSettings`, `ModelDownloadManager`, `SpeechRecognitionSettingsSection`):**
  - Added **Cohere Transcribe 2 Nano** by **Cohere / Cohere Labs** as a selectable ASR engine in the top **Recognition Engine** dropdown (`Voz + Ear`, `Parakeet Ultra`, `Cohere Transcribe 2 Nano`, `Nemotron 3.5 Live`) with **zero automatic downloads on click** — downloads begin only when tapping the explicit Download button.
  - Added **3 ONNX Runtime CPU quantizations** running via `onnxruntime-android:1.20.0`: **`INT8`** (`~613 MB` / `642,905,858 B`, default via `Masterx/cohere-transcribe-2.0-nano-ONNX`), **`W4A8`** (`~459 MB` / `481,566,885 B` 4-bit `MatMulNBits` 3-stage `encoder` -> `cache_init` -> `decoder`, smallest via `melser/cohere-transcribe-2.0-nano-onnx`), and **`FP16`** (`~1.03 GB` / `1,105,956,683 B` via `Masterx`), all SHA-256 verified with nested subdirectory download support.
  - Implemented pure-Kotlin `CohereTranscribeFeatureExtractor` (400-sample non-periodic Hann window, 128-bin Slaney Mel filterbank `[0, 8000] Hz`, valid-frame normalization, and >35s low-energy split) and `CohereTranscribeTokenizer` (SentencePiece BPE + UTF-8 byte-fallback decoding, special token filtering, repetition loop guard, and proportional word timestamps).
  - Added **Clean** (`<|clean|>`) and **Verbatim** (`<|verbatim|>`) transcript mode controls, **Auto language** toggle across all **14 supported languages** (`en`, `de`, `es`, `fr`, `it`, `pt`, `nl`, `pl`, `el`, `ar`, `zh`, `ja`, `ko`, `vi`), automatic `Ear` & `Punct`/`MiniLM V2` bypass (since Cohere outputs punctuation/casing natively via `<|pnc|>`), compatibility with **Dictation Chunking**, **Custom Vocabulary**, and **Local AI / Cloud API** formatting, plus per-variant **Storage Management** cleanup (`Clean Unused`, `Use`, `Delete`).
  - Added `CohereTranscribeTest` covering catalog metadata, pinned SHA-256 & byte totals, mutual exclusivity, feature extraction, tokenizer prompt/decode behavior, repetition loop guards, and isolated per-variant storage deletion.

## [2.36.0] - 2026-12-07

### Removed & Kept
- **Removed Floating Bubble Style Presets:** Removed the 5 selectable bubble style presets (`BubbleStyle` / `"bubble_style"` picker) to keep the default Material 3 tonal squircle overlay simple and consistent, while retaining **`28–80 dp`** sizing and the **collapsible interactive `Preview`** drawer (`Idle`, `Recording`, `Live`, `Processing`, `Done`).

## [2.35.0] - 2026-12-07

### Added & Changed
- **Floating Bubble Styles, `28–80 dp` Sizing & Collapsible Interactive Preview (`BubbleStyle`, `BubbleOverlayComponent`, `FloatingBubbleService`, `MainActivity`):**
  - Lowered minimum floating bubble size from `36 dp` down to **`28 dp`** (`28–80 dp` slider + drag/edge-clamping + proportional scaling for compact recording bars, live preview, processing ring/spinner, and completion icon).
  - Added **5 selectable visual styles** (`Squircle` [default], `Circle`, `Glass`, `Minimal`, `Neon`) persisted under `"bubble_style"` and updated live on the overlay and in Settings.
  - Added a **collapsible interactive `Preview`** drawer (**collapsed by default**) inside Floating Bubble settings showing live animated transitions across **`Idle`**, **`Recording`**, **`Live`**, **`Processing`**, and **`Done`** states at the selected size and style.
- **Removed `"Instant Cleanup"` (`FormattingEngine`):**
  - Removed the rule-based **Instant Cleanup** toggle, `formattingEngineEnabled` setting, `core/format` passes, and `FormattingEngineTest` across Settings, `SmartPipeline`, `FloatingBubbleService`, and `ModelSettings`.

## [2.34.0] - 2026-12-07

### Improved
- **Shorter, Simpler UI Copy Across Settings, Onboarding & Overlay:**
  - Trimmed verbose descriptions, removed redundant boxes/subtitles (including the empty-state box when AI Formatting is off and the duplicate Local AI status card below the model dropdown), and simplified section titles across **Settings**, **AI Formatting**, **Dictation Chunking**, **Storage**, **Floating Bubble**, **Remote API**, **Onboarding**, **Pipeline Status**, and **Developer Mode** while preserving upstream attributions (`S1-mini` by `Superwhisper`, `Spokenly Cleanup 1` by `Spokenly`, `Powered by Desert Ant Labs`).

## [2.33.0] - 2026-12-07

### Added & Improved
- **Spokenly Cleanup 1 by Spokenly On-Device LLM (`spokenly/cleanup-1` / `spokenly/cleanup-1-gguf`, `0.60 GB` Q8_0 GGUF via `llama.cpp`):**
  - Added **`Spokenly Cleanup 1 by Spokenly`** (`DesertAntModel.CLEANUP_1`, `LlmModelChoice.CLEANUP_1`, `610 MB` / `639,442,784` bytes, SHA-256 verified) alongside **`S1-mini`** (`0.64 GB`, Default) and **`Gemma 4 E2B`** (`2.41 GB`) inside **Text Formatting & AI -> Local AI**.
  - Runs locally on CPU via `dev.ffmpegkit-maintained:llama-android:0.1.1` (`llama.cpp` with ARM64 NEON + FP16 + DOTPROD, 16 KB ELF page alignment, `libc++_shared.so` `pickFirsts`), formatting dictation across 7 languages (`EN`, `ES`, `FR`, `DE`, `PT`, `IT`, `NL`) using Spokenly's native structured key-value prompt (`app:`, `tone:`, `before:`, `after:`, `text:`, `out:`).
  - Added **`Cleanup1Tone`** (`Auto`, `Formal`, `Casual`, `Very Casual`) persisted in `ModelSettings`, live cursor context capture (`before:` / `after:` in `GemmaTextProcessor.FlowFieldContext`), EOS/output sanitization, greedy decoding (`temperature = 0.0f`), and automatic `Hardware Acceleration` UI gating (disabling NPU/GPU selector when pairing CPU STT with `llama.cpp` CPU).
- **Local AI Model Dropdown Picker & Zero Auto-Download (`SpeechRecognitionSettingsSection`, `OnboardingScreen`):**
  - Replaced the 2-button `S1-mini | Gemma 4 E2B` row under **Text Formatting & AI -> Local AI** with a compact Material 3 **Local AI Model** dropdown matching the top **Recognition Engine** / **Formatting Style** pickers, allowing clean switching between **`S1-mini`** (Default), **`Cleanup 1`**, and **`Gemma 4 E2B`** with zero automatic downloads on click.
  - Updated **Onboarding** and **Model Storage** (`Storage Management`) to support selecting and managing all three Local AI models independently.
- **Attribution (`Apache-2.0` + `Spokenly` `NOTICE` Clause):**
  - Attributed **`"Spokenly Cleanup 1 by Spokenly"`** (`spokenly/cleanup-1` / `spokenly/cleanup-1-gguf`) across UI labels, `ModelSettings`, `README.md`, and `CHANGELOG.md` in accordance with the upstream Apache-2.0 `NOTICE`.
- **Unit Tests (`Cleanup1LlmTest`, `SmartPipelineTest`):**
  - Added `Cleanup1LlmTest` covering `CLEANUP_1` catalog metadata & pinned SHA-256, `Cleanup1Tone` parsing, exact `buildCleanup1Prompt` key ordering & cursor context sanitization, `sanitizeCleanup1Output`, fast-path tone guards, `llama.cpp` non-thinking/no-prewarm/RAM guards, and isolated cache deletion; updated `SmartPipelineTest` for the 3-LLM catalog.

## [2.32.0] - 2026-12-06

### Added & Improved
- **Superwhisper `S1-mini` On-Device LLM (`superwhisper/s1-mini` / `mlboydaisuke/S1-mini-LiteRT`, `0.64 GB` INT8 LiteRT-LM):**
  - Added **`S1-mini`** by **`Superwhisper`** (`DesertAntModel.S1_MINI`, `LlmModelChoice.S1_MINI`, `656 MB` / `688,157,792` bytes, SHA-256 verified) as a fast, compact Qwen3-0.6B English speech-to-text transcript normalizer alongside **`Gemma 4 E2B`** (`2.41 GB`) inside **Text Formatting & AI -> Local AI** (via `litertlm-android:0.19.0` on GPU OpenCL/Vulkan & CPU XNNPACK).
  - Made **`S1-mini`** the default **Local AI** model when Local AI is turned on (`gemmaEnabled` remains `false` by default, and selecting `Local AI` or switching between `S1-mini` and `Gemma 4 E2B` never auto-downloads — downloads start only when tapping the explicit Download button). Added one-time upgrade migration so existing installs with Local AI turned off default to `S1-mini`, while active or downloaded `Gemma 4 E2B` configurations stay untouched.
- **Native `S1-mini` Control-Line Prompting & Non-Thinking Inference (`GemmaTextProcessor`, `SmartPipeline`):**
  - Built native `S1-mini` input formatting (`[Styling: casual|semi-casual|semi-formal|formal] [Structure: prose|lists] [Context: general|email]` without `<transcript>` XML tags), enforced strictly non-thinking execution (`resolveEffectiveSupportsThinking = false` despite metadata `thinking.declared`), greedy decoding (`topK = 1, temperature = 0.0`), static `4,096`-token KV prefill caching (100% cache hit across Styling/Structure/Context changes), tight ~1.3–1.5× token budgets, and lower RAM thresholds (`1,100 MB` standalone / `950 MB` prewarm / `900 MB` CPU fallback) for smoother 6 GB+ RAM co-residency.
- **Local AI Model Picker, `S1-mini` Formatting Controls, Model Storage & Onboarding (`SpeechRecognitionSettingsSection`, `OnboardingScreen`):**
  - Added a 2-option **`S1-mini` (`0.64 GB · Default`) | `Gemma 4 E2B` (`2.41 GB · Multilingual`)** selector under **Local AI**, dedicated **`Styling`**, **`Structure`**, and **`Context`** (`Auto` / `General` / `Email`) chip selectors for `S1-mini`, dynamic **Hardware Acceleration** model badges, dual-LLM support in **Model Storage**, and a 3-choice **Onboarding** picker (`S1-mini` / `Gemma 4 E2B` / `OpenAI API`).
- **Attribution (`Apache-2.0` + `Superwhisper` Naming Clause):**
  - Properly attributed **`"S1-mini"`** by **`"Superwhisper"`** across UI labels, `README.md`, and `CHANGELOG.md` in accordance with upstream Apache-2.0 and `NOTICE` requirements.
- **Unit Tests (`S1MiniLlmTest`, `SmartPipelineTest`, `NemotronStreamingTest`):**
  - Added comprehensive tests for `S1-mini` artifact specs & SHA-256 verification, default selection & upgrade migration matrix, single-LLM exclusivity & RAM/disk accounting, control-line user prompt generation, non-thinking/no-NPU/no-span-patch guards, and low-RAM co-residency.

## [2.31.0] - 2026-12-06

### Added & Improved
- **MiniLM V2 Alternative Punctuation & Casing Formatter (`ldenoue/punctuator-multilingual-minilm-v2`, `35 MB` INT8 ONNX):**
  - Added **`MiniLM V2`** (`DesertAntModel.MINILM_V2`, `PunctuationModelChoice.MINILM_V2`) as a compact ~8× smaller (`35 MB` / `36,764,638` bytes vs `282 MB` `Punct`) dual-head ONNX token classifier for punctuation (`NONE`, `,`, `.`, `?`, `!`) and truecasing (`LOWER`, `CAP`, `UPPER`) across 13 European languages (`en`, `de`, `fr`, `es`, `it`, `nl`, `pl`, `cs`, `sk`, `sl`, `ro`, `pt-BR`, `bg`).
  - Verified ONNX I/O (`input_ids`, `attention_mask` -> `[1, seq_len, 8]` logits) on ONNX Runtime `1.20.0`, pinned immutable commit artifacts (`model_quantized.onnx` + `tokenizer.json`) with SHA-256 checksums in `ModelDownloadManager`, and sized `UnigramSentencePieceTokenizer` efficiently for the pruned 32,000-piece vocabulary.
- **Dual-Head Reconciliation & Safe Fallbacks (`PunctuationRestorer`, `SmartPipeline`, `FloatingBubbleService`):**
  - Implemented `applyMiniLmPunctuationAndCasing` with 0% hallucination word preservation, sentence-start capitalization enforcement, English `"I"` / `"I'm"` capitalization, custom vocabulary canonical casing, pre-existing mixed-case/acronym protection, and post-comma continuation safeguarding against false capitals on common function words.
  - Added CPU/XNNPACK session fallback if NNAPI/QNN initialization fails, enforced strict single-model exclusivity in `SmartPipeline` (never loading `Punct` and `MiniLM V2` together, and bypassing/unloading both whenever Local AI `Gemma 4 E2B` or Cloud API is active), and updated `FloatingBubbleService` telemetry (`+punct` / `+minilm_v2`).
- **3-Option `Off | Punct | MiniLM V2` Picker with Zero Auto-Download (`SpeechRecognitionSettingsSection`, `OnboardingScreen`):**
  - Replaced the single `Punct` switch under both **`Voz + Ear`** and **`Parakeet Ultra`** with a dark-mode-adaptive **`Punctuation & Casing`** card letting you switch cleanly between **`Off`**, **`Punct (282 MB)`**, and **`MiniLM V2 (35 MB)`** without auto-downloading on click (downloads start only on tapping the explicit Download button).
  - Integrated **`MiniLM V2`** into **`Model Storage`**, active/reclaimable disk & RAM accounting, deletion safety guards (deleting inactive `Punct` never turns off active `MiniLM V2` and vice versa), and **Onboarding** selection chips.
- **Unit Tests (`MiniLmPunctuationTest`):**
  - Added tests covering pinned artifact sizes & SHA-256 checksums, `PunctuationModelChoice` lookups, `ModelSettings` RAM/disk/deletion matrix across all engines, dual-head `applyMiniLmPunctuationAndCasing` formatting & guards, and `UnigramSentencePieceTokenizer` parsing.

## [2.30.0] - 2026-12-06

### Fixed & Improved
- **No Auto-Download on Selection for Parakeet Ultra (`SpeechRecognitionSettingsSection`):**
  - Selecting **`Parakeet Ultra`** in the top **Recognition Engine** dropdown or tapping any uncached quantization pill (`NPU`, `GPU/F16`, `LRT I8`, `W4A8`, `INT8`, `Q4F16`, `FP16`, `FP32`) now cleanly persists your choice without auto-starting a background download. Downloads start strictly when you tap the explicit **Download Parakeet Ultra** button.
- **Fixed Parakeet Ultra LiteRT NPU, GPU & CPU Execution (`app/build.gradle.kts`, `LiteRtNpuLibraryManager`, `NpuHardwareManager`, `ParakeetUltraLiteRtRecognizer`):**
  - **Bundled Qualcomm QAIRT 2.50.0 Runtime:** Packaged `libQnnSystem.so`, `libQnnHtp.so`, and Hexagon V69/V73/V75/V79/V81 stubs/skels (`com.qualcomm.qti:qnn-runtime:2.50.0`) inside compressed APK `assets/qnnlibs_litert/` and staged them on demand into Qualcomm's isolated dispatch folder with `ADSP_LIBRARY_PATH` / `CDSP_LIBRARY_PATH` configured.
  - **Vendor-Isolated LiteRT NPU Dispatch (`LiteRtNpuLibraryManager`):** Eliminated the 3-vendor `libLiteRtDispatch_*.so` collision in `nativeLibraryDir` (where LiteRT always loaded `libLiteRtDispatch_GoogleTensor.so` alphabetically on Snapdragon and MediaTek devices) by staging only the active SoC vendor's dispatch library per directory.
  - **Thread-Affine Single Executor & Safe XNNPACK Weight Caching:** Pinned LiteRT model creation, buffer binding, inference, and native teardown to a dedicated single-thread executor so GPU OpenCL/EGL and NPU contexts stay thread-affine, removed `xnnPackWeightCachePath` from weightless mel and tiny decoder graphs, added cacheless GPU/XNNPACK retry fallbacks, and ensured AOT NPU binaries always target NPU even if the global Hardware Accelerator setting is changed.
- **Pipeline Readiness, Live Chunking & Error Reporting (`SmartPipeline`, `StreamingDictationSession`, `FloatingBubbleService`, `ParakeetUltraOnnxRecognizer`):**
  - Added `SmartPipeline.isActiveBatchSttReady` and updated `StreamingDictationSession` and `FloatingBubbleService` so live pause-split chunking and bubble status labels work properly with Parakeet Ultra.
  - Surfaced actual LiteRT/ONNX initialization failure diagnostics in `SmartPipeline` status and dictation errors instead of falling back to a generic standby message, and added warning logs for invalid ONNX preprocessor/encoder frames.
- **Unit Tests (`ParakeetUltraTest`):**
  - Added tests for vendor-isolated LiteRT NPU staging (`LiteRtNpuLibraryManager`), conflicting dispatch/plugin cleanup, and `QTI` / `malibu` SoC classification in `NpuHardwareManager`.

## [2.29.0] - 2026-12-06

### Added & Improved
- **Parakeet Ultra 0.6B (`moondream/parakeet-ultra`) with Multi-Runtime LiteRT NPU & ONNX Support (`ParakeetUltraRecognizer`, `ParakeetUltraLiteRtRecognizer`, `ParakeetUltraOnnxRecognizer`, `NpuHardwareManager`, `ModelSettings`, `ModelDownloadManager`):**
  - Added full offline multi-language Parakeet Ultra 0.6B transcription across **8 selectable runtimes & quantizations**:
    - **LiteRT:** **`NPU`** (precompiled AOT NPU binaries for 8 flagship SoCs with automatic JIT NPU/GPU/CPU FP16 fallback), **`GPU/F16`** (portable OpenCL GPU / CPU FP16), and **`LRT I8`** (fast LiteRT CPU INT8).
    - **ONNX Runtime:** **`W4A8`** (`~384 MB` 4-bit MatMulNBits smallest download), **`INT8`** (`~640 MB` CPU QUInt8), **`Q4F16`** (`~644 MB` hybrid 4-bit + FP16), **`FP16`** (`~1.19 GB`), and **`FP32`** (`~2.38 GB` reference precision).
  - Integrated hardware-aware AOT SoC detection covering Snapdragon 8 Gen 2 (`SM8550`), Snapdragon 8 Gen 3 (`SM8650`), Snapdragon 8 Elite (`SM8750`), Snapdragon 8 Elite Gen 5 (`SM8850`), MediaTek Dimensity 9400 (`MT6991`), Dimensity 9500 (`MT6993`), Google Tensor G5 (gated safely to Android 17+ / API 37+ to avoid Android 16 compilation failures), and Google Tensor G6.
- **Pipeline, Chunking & Bubble Integration (`SmartPipeline`, `FloatingBubbleService`, `DictationChunkingSettingsSection`):**
  - Wired Parakeet Ultra directly into `SmartPipeline` standby/on-tap loading, low-memory recovery retries, live pause-split streaming chunking, `Punct` optional cleanup, Local `Gemma 4 E2B` / Cloud API post-processing, Custom Vocabulary biasing, and Floating Bubble readiness telemetry.
- **Engine Dropdown, Quantization Selector & Per-Variant Model Storage (`SpeechRecognitionSettingsSection`):**
  - Added **`Parakeet Ultra`** (`NPU + ONNX`) alongside **`Voz + Ear`** and **`Nemotron 3.5 Live`** in the top **Recognition Engine** dropdown with smart per-engine feature gating (e.g., Hardware Acceleration automatically enabled for LiteRT `NPU` / `GPU/F16` and Local LLM, disabled for CPU-only variants).
  - Added compact 2-group segmented pill selector (**LiteRT** + **ONNX**) with green cached indicators, live SoC AOT readiness note, and per-variant switching & deletion in **Model Storage** (protecting shared LiteRT/ONNX cores and generic FP16 encoders when `LITERT_NPU` runs via fallback).
- **Unit Tests (`ParakeetUltraTest`):**
  - Added comprehensive tests covering all 8 variant specs & SHA-256 checksums, all 8 flagship AOT SoC detections + Android 17 Tensor G5 guard, TDT SentencePiece vocab/tokenizer parsing and 80 ms timestamp alignment, `ModelSettings` deletion guards, and per-variant storage accounting & shared-core cleanup.

## [2.28.0] - 2026-12-06

### Fixed & Improved
- **Fixed Dark-Mode UI Contrast & Layout Bugs (`SpeechRecognitionSettingsSection`):**
  - Replaced hardcoded light-mode green and amber status colors (`In RAM`, `Bypassed`, status chips, active status dot, unused storage indicator) with theme-luminance-adaptive colors so dark-mode status badges and labels remain high-contrast and legible.
  - Prevented badge mid-word wrapping (`CapabilityBadge` now enforces `maxLines = 1, softWrap = false`, title uses ellipsis with weight constraint, and the experimental engine badge/label is shortened to **`Beta`**).
  - Replaced long clipped model titles in **Model Storage** (`Nemotron 3.5 Live (IN...`) with crisp short labels (`model.shortLabel`) across downloaded and not-downloaded lists.
- **Fixed Stale Chunk Cache Indicator & Removed Duplicate Chunk Selector (`ModelSettings`, `SpeechRecognitionSettingsSection`, `DictationChunkingSettingsSection`, `MainActivity`):**
  - Added a reactive `DesertAntModelStorage.storageVersion` `StateFlow<Int>` updated automatically whenever model caches or individual Nemotron chunk windows are written or deleted on disk so UI status never goes stale after deleting chunk encoders in **Model Storage**.
  - Removed the duplicate streaming chunk window picker from **Dictation Chunking**, keeping chunk window selection in a single canonical **Chunk Window** bar under **Recognition Engine**.
- **Simplified & Unified Settings UI (`SpeechRecognitionSettingsSection`, `DictationChunkingSettingsSection`, `MainActivity`):**
  - Replaced the 2-row 5-chip Nemotron chunk selector with a compact single-row 5-segment horizontal pill bar (`80ms | 160ms | 320ms | 560ms | 1120ms`) with subtle cached indicators.
  - Removed redundant Nemotron engine header pills and duplicate status lines inside **Recognition Engine**, and collapsed **Idle Unload Timer** behind a compact expandable chip in the status card.
  - Unified **Dictation Chunking** and **Floating Bubble** into Material 3 `surfaceVariant` cards with clean `Switch` rows and tighter vertical section spacing.

## [2.27.0] - 2026-12-06

### Removed & Changed
- **Removed System Gemini Nano Support (`app/build.gradle.kts`, `ModelSettings`, `GemmaTextProcessor`, `SmartPipeline`, `FloatingBubbleService`, `OnboardingScreen`, `SpeechRecognitionSettingsSection`):**
  - Removed `app/src/geminiNano`, `app/src/geminiNanoTest`, and the `com.google.mlkit:genai-prompt` dependency because Android AICore rejects background/floating-overlay inference with `BACKGROUND_USE_BLOCKED`.
  - Retained clean migration logic in `ModelSettings.load(context)` so existing users migrating from Gemini Nano are cleanly reset without auto-downloading `Gemma 4 E2B`.
  - Kept the no-auto-download **Local AI** behavior (`Gemma 4 E2B` downloads strictly when tapping **Download**).
- **Per-Chunk Nemotron Storage Deletion & Redesigned Model Storage UI (`ModelSettings`, `DesertAntModelStorage`, `SmartPipeline`, `SpeechRecognitionSettingsSection`):**
  - Added `ModelSettings.canDeleteNemotronChunk`, `DesertAntModelStorage.nemotronChunkDiskBytes`, `nemotronSharedCoreBytes`, `cachedOrPartialNemotronChunks`, `deleteNemotronChunkCache`, and `SmartPipeline.unloadNemotronChunkForDeletion` so individual cached or partial **Nemotron 3.5 Streaming Chunk Windows** (`80ms`, `160ms`, `320ms`, `560ms`, `1120ms`) can be deleted independently, automatically removing shared decoder/joiner/tokens files once the last window is removed.
  - Redesigned **Model Storage** with a live storage total badge, segmented **In use / Unused** progress bar, one-tap **Free X Unused** cleanup button, clean nested model cards with active/bypassed/RAM badges and 1-tap optional **Remove**, embedded **Streaming Chunk Windows** rows with quick **Use** switching and individual **Delete** actions, and a collapsible **Not Downloaded** list.
  - Added unit tests in `NemotronStreamingTest` covering per-chunk deletion safety and shared-core cleanup.

## [2.26.0] - 2026-12-06

### Added & Changed
- **No Auto-Download When Switching to `Local AI` (`SpeechRecognitionSettingsSection`):**
  - Tapping **`Local AI`** or switching between local backends (`Gemini Nano` / `Gemma 4 E2B`) or variants (`Fast` / `Full`) now persists your selection without starting a multi-gigabyte background download. Downloads start strictly when tapping an explicit **Download** button.
- **Re-Enabled System Gemini Nano (`Fast` & `Full`) Under `Local AI` (`app/build.gradle.kts`, `GeminiNanoTextProcessor`, `GeminiNanoSettingsComponents`, `GemmaTextProcessor`, `SmartPipeline`, `FloatingBubbleService`, `OnboardingScreen`):**
  - Integrated Android AICore **`Gemini Nano`** (**`Fast`** and **`Full`**) directly inside `Local AI` alongside **`Gemma 4 E2B`**, supported by both **`Voz + Ear`** and **`Nemotron 3.5 Live`**.
  - Added a side-by-side **`Fast`** vs **`Full`** variant picker with explicit download controls, progress/cancel state, live AICore status chips, token-limit readout, optional **Fallback to Gemma 4 E2B**, and **Quick Test** in **Advanced AI Options**.
  - Shrunk the Gemini Nano system prompt (`GemmaTextProcessor.buildSystemInstruction`) down to ~270–400 chars by removing multi-paragraph reference examples and boilerplate so short AICore context windows keep maximum headroom for speech text.
  - Hardened short-window reliability in `GeminiNanoTextProcessor`: forces sentence-bounded chunking against the reported AICore token limit, runs pre-flight `countTokens()` checks with automatic half-splitting when near window capacity, clamps `maxOutputTokens` below `tokenLimit - promptTokens - 24`, and recursively splits and retries on `GenAiException.ErrorCode.REQUEST_TOO_LARGE`.
- **Streamlined UI Copy (`SpeechRecognitionSettingsSection`, `GeminiNanoSettingsComponents`, `DictationChunkingSettingsSection`, `MainActivity`, `OnboardingScreen`, `RemoteEndpointSettingsComponents`, `DeveloperModeSection`, `ModelSettings`):**
  - Tightened titles, subtitles, badges, and helper text across Settings, Onboarding, Chunking, Remote Endpoints, and Developer Mode so every card is concise and quick to scan.

## [2.25.0] - 2026-12-06

### Added & Changed
- **Configurable Nemotron 3.5 Chunking (`ModelSettings`, `ModelDownloadManager`, `NemotronStreamingRecognizer`, `DictationChunkingSettingsSection`, `SmartPipeline`):**
  - Added selectable official Nemotron 3.5 ONNX INT8 streaming chunk windows (**`80ms`**, **`160ms`**, **`320ms`**, **`560ms`** default, **`1120ms`**) sharing `decoder.int8.onnx`, `joiner.int8.onnx`, and `tokens.txt` so existing `560ms` caches stay intact and switching chunk sizes downloads only the new encoder.
  - Dynamically scaled Nemotron end-of-dictation tail flush (`(windowSize + 10) * 160` samples) so even `1120ms` (`windowSize = 121`) flushes trailing speech cleanly.
  - Unlocked **Dictation Chunking** for Nemotron: choose the streaming chunk window, toggle live streaming while speaking vs batch decoding on Stop, and split long non-live recordings cleanly at natural pauses.
- **LLM & Instant Text Formatting Supported for Both Models (`SmartPipeline`, `FloatingBubbleService`, `ModelSettings`):**
  - Enabled **Local AI (`Gemma 4 E2B`)**, **Cloud API (`OpenAI-Compatible`)**, **Instant Cleanup**, and **Custom Vocabulary** (when AI formatting is active) for both **`Voz + Ear`** and **`Nemotron 3.5 Live`**, with memory-aware co-residency staging and dynamic post-processing on the final Nemotron transcript.
- **Redesigned Simpler Text Formatting & AI UI (`SpeechRecognitionSettingsSection`):**
  - Redesigned the AI formatting card with a 1-tap **Off / Local AI / Cloud API** mode picker, a compact **Formatting Style** dropdown, a standalone **Instant Cleanup (No AI)** switch, and a collapsed **Advanced AI Options** drawer for Thinking Effort, Text Chunking, System Prompt preview, and Speed Benchmark.

## [2.24.1] - 2026-12-06

### Changed
- **Top Speech Recognition Engine Dropdown Picker (`SpeechRecognitionSettingsSection`):**
  - Replaced the standalone Nemotron card with a top-level **Speech Recognition Engine** dropdown switching between **`Voz + Ear (Standard)`** and **`Nemotron 3.5 Live (Experimental)`**.
  - Shows only the active engine's supported model controls directly beneath the dropdown and filters live Pipeline Status chips to the selected engine.
- **Live Bubble Transcript Preview Off by Default (`ModelSettings`, `FloatingBubbleService`):**
  - Added `nemotronLivePreviewInBubble` (default `false`) so Nemotron keeps the recording bubble compact while streaming in the background and pasting the full accumulated transcript once on Stop, with an optional opt-in switch under Nemotron's Settings controls.
- **Capability-Aware Settings Layout (`SpeechRecognitionSettingsSection`, `DictationChunkingSettingsSection`, `MainActivity`):**
  - Reorganized Settings cleanly top-to-bottom and visually grayed out + disabled features unsupported by Nemotron (`AI Post-Processing & Formatting`, `Hardware Acceleration`, `Custom Vocabulary`, `Dictation Chunking`, and manual `Language` selection when Auto-detect is enabled).

## [2.24.0] - 2026-12-05

### Added
- **Experimental Nemotron 3.5 Live Mode (`core/speech/NemotronFbankExtractor`, `NemotronStreamingRecognizer`, `NemotronLiveDictationSession`, `SmartPipeline`):**
  - Added support for **NVIDIA Nemotron 3.5 ASR Streaming 0.6B INT8 (`560ms`, ONNX, `651 MB` / `682,215,356` bytes)** running strictly **CPU-only** (`addCPU(true)`) via the bundled `onnxruntime-android:1.20.0` runtime with **text formatting strictly off**.
  - Implemented pure Kotlin/JVM 128-bin Librosa Slaney log-mel feature extraction (`16 kHz`, `400/160` windowing, `512` FFT, periodic Hann, `0.97` pre-emphasis, `snipEdges = false` reflection padding, `2^-24` log guard) and greedy RNN-T decoding with dynamic tensor I/O binding, NeMo `vocab_size` blank handling, language-tag filtering, and refcounted session lifecycle.
  - Added atomic live PCM draining (`AudioRecordingController.drainLivePcmSamples()`) with preserved stop-flush HAL grace windows, live partial transcript preview inside the floating recording pill (`BubbleOverlayComponent`), and single unformatted full-text paste on Stop (`FloatingBubbleService`).
  - Added resumable HTTP Range downloads with pinned SHA-256 checksums (`ModelDownloadManager`), Settings toggle card with auto-language option, Resource Summary / bypass indicators, and Storage Management cleanup (`SpeechRecognitionSettingsSection`), plus unit tests in `NemotronStreamingTest`.

## [2.23.1] - 2026-11-19

### Changed
- **Disabled Gemini Nano Compilation (`app/build.gradle.kts`, `GeminiNanoTextProcessor`, `GeminiNanoSettingsComponents`, `GeminiNanoTest`):**
  - Left the complete Android AICore Gemini Nano implementation, Settings panel (`GeminiNanoSettingsComponents.kt`), and unit tests (`GeminiNanoTest.kt`) intact in the repository, while disabling `com.google.mlkit:genai-prompt` and excluding `**/GeminiNano*.kt` and Gemini Nano integration paths from app compilation (`enableGeminiNano = false`) until further on-device refinement.
  - Preserved the **`Gemma 4 E2B` (`2.41 GB`)** streamlined local LiteRT-LM catalog and automatic legacy storage cleanup alongside Cloud/OpenAI-compatible APIs.

## [2.23.0] - 2026-11-19

### Added
- **System Gemini Nano Support via Android AICore (`core/speech/GeminiNanoTextProcessor`, `core/speech/SmartPipeline`, `settings/ModelSettings`):**
  - Integrated `com.google.mlkit:genai-prompt:1.0.0-beta5` supporting both **Gemini Nano Full** (`ModelPreference.FULL`) and **Gemini Nano Fast** (`ModelPreference.FAST`) across `Stable` and `Preview` release tracks.
  - Added live AICore availability probing (`Available`, `Downloadable`, `Downloading`, `Unavailable`), on-demand download triggering (`client.download()`) with progress telemetry and cancellation, token-limit/capability inspection, and a foreground **Quick Test** benchmark action.
  - Added compact `LlmPromptTier.GEMINI_NANO` prompt generation reusing OpenFlow's deterministic fast-path bypass, spoken normalization, sentence sieve, chunking, and output sanitizer, plus optional **Auto-Fallback** (`geminiNanoAutoFallback`) to `Gemma 4 E2B` / `Punct` / `FormattingEngine` if AICore declines background overlay requests (`BACKGROUND_USE_BLOCKED`).
- **Collapsible Gemini Nano Controls in Settings (`ui/settings/SpeechRecognitionSettingsSection`, `ui/onboarding/OnboardingScreen`):**
  - Added a collapsible **Gemini Nano (System AICore)** section under the Local Offline Model settings with backend switching (`Gemini Nano` vs `Gemma 4 E2B`), separate **Full** and **Fast** variant status/download cards, fallback toggle, diagnostics banner, and Quick Test button, plus an optional `0 MB` Gemini Nano chip in onboarding.

### Removed & Changed
- **Gemma 4 E2B-Only Local LiteRT-LM Catalog (`settings/ModelSettings`, `settings/ModelDownloadManager`):**
  - Removed `Granite 4.1 3B`, `Granite 4.2 3B`, `Qwen3 4B`, and `Qwen3 4B Instruct 2507`, leaving **`Gemma 4 E2B` (`2.41 GB`)** as the sole downloadable local LiteRT-LM LLM alongside system **Gemini Nano** and Cloud API backends.
  - Added all 4 removed model IDs to `DesertAntModelStorage.REMOVED_LEGACY_MODEL_IDS` so legacy weights and `litert_llm_cache` compiler artifacts are automatically reclaimed on upgrade while preserving `Gemma 4 E2B`.

## [2.21.0] - 2026-11-15

### Added
- **Remote `Voz` & `Ear` via OpenAI-Compatible Transcription Endpoints (`core/speech/OpenAiCompatibleClient`, `core/speech/SmartPipeline`, `settings/ModelSettings`, `ui/settings/RemoteEndpointSettingsComponents`, `ui/settings/SpeechRecognitionSettingsSection`):**
  - Added a collapsible **Remote Voz & Ear (OpenAI API)** section at the bottom of the *Desert Ant Audio Models* card (collapsed by default) with presets (**LAN / Self-Hosted**, **OpenAI**, **Groq**, **Local / Speaches**), URL normalization (`/v1/audio/transcriptions`), API key, `/models` discovery including audio/Whisper models, configurable timeouts, and live **Test Remote Voz** / **Test Remote Ear** calibration clip checks.
  - Supports running `Voz` (STT via 16 kHz PCM16 WAV multipart upload with Custom Vocabulary `prompt` and `verbose_json` word-timestamp parsing + automatic `json` fallback) and/or `Ear` (spoken language ID across `verbose_json`, JSON-in-`text`, probabilities, ISO codes, and language names) on **the same shared endpoint** or on **two separate endpoints** (`Same endpoint & API key as Remote Voz` switch).
  - Frees local RAM (`~1.4 GB` for `Voz`, `+50 MB` for `Ear`) and skips native model downloads/loads whenever remote endpoints are active, executing live `Ear` pre-detection lock-free outside `pipelineMutex`, and displays `Remote API` status badges across Settings.
- **LLM Thinking Effort Selector (`settings/ModelSettings`, `OpenAiCompatibleClient`, `GemmaTextProcessor`):**
  - Added `LlmThinkingEffort` options (**Auto**, **Off**, **Low**, **Medium**, **High** for OpenAI-compatible APIs via `reasoning_effort` with automatic HTTP `400`/`422` fallback retry, and **Low** / **Medium** / **High** budget scaling for local thinking-enabled models).

### Changed
- **LLM Text Chunking Option (Disabled by Default for Cloud/OpenAI APIs):** Added `Split Long Text into Chunks` toggles (`openAiChunkingEnabled = false` by default so cloud LLMs format the full transcript in a single pass with large output headroom; `localLlmChunkingEnabled = true` by default for finite-KV local models).
- **Airtight Thinking Output Sanitization:** Excluded structured reasoning `content[]` parts (`thinking`, `reasoning`, `thought`, `redacted_thinking`, `analysis`, `thought=true`) in `OpenAiCompatibleClient.extractAssistantContent` and unified `GemmaTextProcessor.stripReasoningAndTurnTokens` to strip `<thinking>`, `<reasoning>`, `<scratchpad>`, `<thought>`, `<|begin_of_thought|>`, `[THINK]`, and unclosed/orphan variants so chain-of-thought text never leaks into pasted transcripts.

## [2.20.4] - 2026-11-14

### Fixed
- **Bubble Size Preview (`MainActivity`, `overlay/BubbleOverlayComponent`):** Replaced the outdated circular Holo-era mic preview (`CircleShape` + `ic_btn_speak_now`) with a shared `BubbleSizePreview` composable reusing `BubbleOverlayComponent`'s Material 3 Expressive squircle geometry (`0.34f` corner radius ratio), `3.dp` tonal / `4.dp` shadow elevation, `1.dp` translucent border, and `Icons.Rounded.Mic` icon inside a fixed `80.dp` preview slot so the slider track stays stationary while dragging.

## [2.20.3] - 2026-11-14

### Fixed
- **Recording Bubble Animation (`overlay/BubbleOverlayComponent`):** Removed the blinking indicator dot (`liveDotAlpha` / `5.dp` circle) from `RecordingBarsComponent`, leaving the clean centered voice equalizer bars and stop icon intact.

## [2.20.2] - 2026-11-14

### Fixed
- **Collapsed AI Post-Processing Card Layout Overflow (`ui/settings/SpeechRecognitionSettingsSection`):** Moved the status badge pill inside the weighted header column below the subtitle with `maxLines = 1` + `TextOverflow.Ellipsis`, preventing long OpenAI API model IDs (e.g., `Noris/vllm/release/gemma-4-31b-it`) from starving the title column to zero width and stretching the collapsed card vertically.

## [2.20.1] - 2026-11-14

### Fixed
- **Collapsible Active System Instruction Preview & OpenAI API Prompt Neutrality (`ui/settings/SpeechRecognitionSettingsSection`, `settings/ModelSettings`, `core/speech/GemmaTextProcessor`):**
  - Made the *Active System Instruction* preview under *System Prompt Preset* collapsible and **collapsed by default** so it no longer expands into a long inline text block across Settings.
  - Added provider-aware prompt selection (`GemmaPromptPreset.promptForProvider(...)`) so selecting **OpenAI-Compatible API** displays and sends a provider-neutral instruction without local model names (`Gemma`, `Qwen`, `Granite`, `LiteRT-LM`, `Voz`) or on-device wording.
- **Model Storage Management Spacing & Bypassed `Punct` Status (`ui/settings/SpeechRecognitionSettingsSection`, `core/speech/SmartPipeline`):**
  - Added horizontal spacing (`12.dp`) and compact button padding between model status text and the **Delete** button in *Model Storage Management* so status strings no longer touch the button border.
  - Added `ModelLoadState.BYPASSED` and updated *Model Storage Management*, *Desert Ant Audio Models*, and live status pills to accurately display `Punct` as **Bypassed by OpenAI API** / **Bypassed by AI** (instead of `Active`) when AI post-processing handles formatting.

## [2.20.0] - 2026-11-14

### Added
- **OpenAI-Compatible API Post-Processing Backend (`core/speech/OpenAiCompatibleClient`):** Process offline voice transcripts with any OpenAI-compatible cloud or LAN `/chat/completions` endpoint (presets for **OpenAI**, **OpenRouter**, **Groq**, **Gemini**, and **Ollama / Local**, plus custom Base URL, masked API key, `/models` model discovery via **Fetch**, configurable request timeout, and live **Test Connection** with latency & formatted preview).
  - Supports HTTP LAN endpoints (`ollama`, LM Studio, vLLM) via `usesCleartextTraffic="true"` alongside HTTPS cloud APIs.
  - Reuses OpenFlow's `GemmaTextProcessor` system instructions, custom vocabulary biasing, cursor continuation casing, fast-path bypass, `<think>`/chatter stripping, and anti-unspoken-content guards, with automatic compatibility retry (without `temperature`/`max_tokens` for reasoning models) and safe transcript fallback on network errors.
- **Minimalistic Floating Pill & Chunked Progress Indicator (`ProcessingProgress` & `BubbleOverlayComponent`):**
  - Smoother spring morphs, hairline Material 3 border, 4-bar audio equalizer + live dot while recording, vertical-slide stage transitions, concise tonal badge (`EN`, `API`, `Gemma 4`), and overshoot checkmark completion.
  - Compact chunked transcription progress (`11/13` tabular counter, determinate micro ring, and thin bottom hairline bar) while processing multi-chunk recordings.

### Changed
- **AI Post-Processing UI is now collapsible and collapsed by default:** The *AI Post-Processing & Formatting* Settings section starts collapsed with a live status pill (`Off`, `Instant Engine`, `Local · <model>`, or `API · <model>`). Both local LiteRT-LM and OpenAI API LLMs remain **disabled by default**.
- **Faster Cold Startup (when LLM formatting is disabled):** Moved `NpuHardwareManager` vendor library probing, directory setup, `ModelSettings.load`, and settings disk status checks off the Main Thread onto background `Dispatchers.IO`, skipped disk verification for disabled models in `computeModelStatesSnapshot()`, and gated live recording overlap jobs strictly to active local native post-processors.

## [2.19.0] - 2026-11-04

### Changed
- **Instant Formatting Engine is now OFF by default.** It is opt-in via Settings -> "Instant Formatting Engine (no AI)". The setting uses a new preference key, so everyone (including users who saved the 2.18.0 default) starts with it off.

### Improved
- `a hundred` / `a thousand` / `a million` are now parsed (`a hundred dollars` -> `$100`, `a thousand units` -> `1,000 units`).
- Spoken phone / digit strings of 7+ single digits become digit strings (`five five five one two three four` -> `5551234`); shorter digit runs such as `one two three` are still left untouched.
- Added regression cases to `FormattingEngineTest`.

## [2.18.0] - 2026-11-04

### Added
- **Instant Formatting Engine (no AI) — `core/format/FormattingEngine`:** A deterministic, rule-based Inverse Text Normalization and disfluency engine that runs in under 1 ms with no model and no extra RAM. It works with the LLM off (after/alongside Punct) and as a pre-pass before the LLM. Every pass is isolated in a try/catch and either applies an unambiguous rule or leaves the text untouched.
  - **Numbers (EN + DE):** cardinals, German compounds (`dreiundzwanzig`), decimals (`point` / `komma`), percentages, currency (`$1,500`, `€49.99`, `49,99 €`), units (`6 GB`, `380 ms`, `101°C`), clock times (`3:30 PM`, `15:30 Uhr`), dates (`November 24, 2026`, `24. November 2026`), years, ordinals (`21st`) and versions (`2.17`). Stand-alone `one`–`nine` stay spelled out in prose; ambiguous runs (`one two three`) are left alone.
  - **Disfluencies:** `um`/`uh`/`äh`/`ähm`/`hmm`, exact word and phrase stutters (with an allowlist for `very very`, `had had`), and comma-flanked `like` / `you know` / `sozusagen`.
  - **Lists:** `first … second …`, `number one … number two …`, `erstens … zweitens …`, `bullet point …` become vertical lists (guards keep `I came in second` intact).
  - **Self-corrections:** `scratch that` / `streich das` and same-type repairs (`Tuesday, wait no, Wednesday`, `8 GB, make that 6 GB`, `at 3:30 I mean 4:15`). Unmatched cues are left untouched and flag the text for the LLM.
  - **Technical casing:** `API`, `NPU`, `GPU`, `GitHub`, `iOS`, …
- **Settings toggle** "Instant Formatting Engine (no AI)".

### Changed
- **LLM fast path:** when the engine resolved a dictation, `canBypassLlmFastPath(engineResolved = true)` no longer sends spoken numbers, lists or corrections to the LLM, so most everyday dictations finish without waking the model.

### Tests
- New `FormattingEngineTest` (golden EN/DE cases, idempotence, performance). Full suite: 106/106 passing.

## [2.17.0] - 2026-11-03

### Changed, Added & Refined
- **Curated 5-Model LLM Lineup: `Gemma 4 E2B` Kept, All Other Models Replaced with 4 New Pure-Transformer Models (`ModelSettings`, `ModelDownloadManager`, `GemmaTextProcessor`, `SmartPipeline`, `SpeechRecognitionSettingsSection`):**
  - **Removed** `Gemma 4 E4B`, `MiniCPM 5 2B`, `SmolLM3 3B`, `IBM Granite 4.0 Micro`, and `Ministral 3 3B Instruct`. Their cached model directories are deleted automatically on launch (`DesertAntModelStorage.cleanupLegacyRemovedModels`) and saved selections migrate to `Gemma 4 E2B`.
  - **Added 4 new Apache-2.0 `.litertlm` models** (all pure Transformers, ungated, downloaded at pinned Hugging Face commits with SHA-256 verification, requiring `litertlm-android` 0.19.0 which is already bundled):
    1. **`Qwen3 4B Instruct 2507`** (`litert-community/Qwen3-4B-Instruct-2507`, `2.48 GB`, `BALANCED 4B`) — strong non-thinking multilingual direct editor with a statically compiled `2,048`-token window.
    2. **`Qwen3 4B`** (`litert-community/Qwen3-4B`, `2.12 GB`, `THINKING 4B`) — hybrid thinking / non-thinking 4B with the new GPU-composite INT4 export (`4,096`-token window), thinking off by default.
    3. **`IBM Granite 4.1 3B`** (`litert-community/granite-4.1-3b`, `2.04 GB`, `DIRECT`) — dense 3B direct instruct editor.
    4. **`IBM Granite 4.2 3B`** (`litert-community/granite-4.2-3b`, `2.04 GB`, `REASONING 3B`) — dense 3B with switchable reasoning (`enable_thinking`), thinking off by default.
  - Hybrid linear-attention models (`Qwen3.5`, `LFM2.5`, `Nemotron-3-Nano`), looped/always-reasoning models (`Nanbeige 4.2`, `Spark-X2.5`), gated repositories (`Gemma 3`, `Llama 3.2`) and the 3.9 GB `Phi-4-mini` were evaluated and deliberately excluded (recurrent state is not reset across `Conversation`s, mandatory reasoning is too slow for dictation, anonymous download is impossible, or RAM/latency is too high).
- **LLM Text-Processing Engine Refinements (`GemmaTextProcessor`, `LlmModelChoice`):**
  - **No Doomed System-Prompt Pre-Warm on Qwen3 / Granite 4.2 (`supportsPrefaceKvPrefill`):** Their bundled Jinja templates dereference `messages[0]`, so `prefillPrefaceOnInit = true` fails with `Failed to apply template: undefined value`. These models now skip KV pre-warming up front (including `canPrewarmLlmPromptCache`) and always run a fresh single-turn conversation (which also avoids the runtime's multi-turn stop-token embedding issue).
  - **Per-Model Static Windows & Pass Sizing:** `Qwen3 4B Instruct 2507` locks its exported `2,048`-token window and uses smaller `1,300`-character passes so system prompt + transcript + output always fit; Granite and `Qwen3 4B` lock `4,096`.
  - **Sampler for Thinking Turns (`needsSamplingWhileThinking`):** `Qwen3 4B` thinking turns use the model's top-k/top-p sampler instead of pure greedy (which makes Qwen's `<think>` scratchpad loop); thinking-off turns stay greedy.
  - **Unspoken-Content Guard (`introducesUnspokenContent`):** On `Auto-Edit` and `Light Cleanup`, an output where at least 6 content words and 45% of its content words never occur in the transcript (an answered question or invented continuation) is rejected and replaced with the deterministically normalized transcript; digits, units and inflections never trigger it.
  - **Right-Sized Prompts & RAM Guards:** Removed the obsolete `COMPACT_2B` tier and SmolLM3 metadata header; per-model CPU-fallback headroom (`2,800` MB for Granite, `3,600` MB for Qwen 4B), `Voz` + LLM co-residency (`7,200` MB total RAM for 4B), live-overlap and post-pass RAM thresholds.

## [2.16.0] - 2026-11-03

### Added, Improved & Fixed
- **Overhauled Audio Chunking with `1.20 s` Bilateral Valley Overlap, Global Word-Timestamp Alignment, Revisable Tails & Boundary-Aware LLM Holding (`ChunkTimestampAligner`, `AudioChunking`, `AudioRecordingController`, `SmartPipeline`, `StreamingDictationSession`, `DictationChunkSettings`):**
  - **1-Sample-Exact Global Word Timestamp Projection (`ChunkTimestampAligner`, `SmartPipeline.transcribeDetailed`, `AudioRecordingController`):** Preserves `Voz`'s 80 ms Conformer-TDT word timestamps (`Transcription.words`) across both live "transcribe while recording" (`extractStreamingChunkDetailed` / `stopRecordingDetailed`) and offline auto-chunking, tracking exact sample offsets across outer silence trimming (`trimLeadingAndTrailingSilenceWithOffset`) and asymmetric Conformer runway padding (`prepareChunkForInferenceWithOffset`) while smoothly interpolating timestamps for any edge token omitted from `Transcription.words` so zero words from `transcription.text` are ever dropped.
  - **Two-Tier Cut Classification & `1.20 s` Bilateral Valley Overlap (`CutKind.CONFIDENT_PAUSE` vs `CutKind.VALLEY_OVERLAP`):** Separates clean inter-clause silence cuts (`CONFIDENT_PAUSE`, zero duplicated speech) from continuous non-stop speech cuts (`VALLEY_OVERLAP`). When a speaker talks non-stop up to `maxChunk` without a full pause, `findBestSplitDecision` searches the trailing `3.5 s` window using a `120 ms` core + `120 ms` bilateral halo + stop-closure transient cliff penalty (avoiding intra-word `/p/`, `/t/`, `/k/` occlusions in favor of smooth inter-word prosodic valleys) and retains **`1.20 s` (`19,200` samples = `15` Conformer frames)** of bilateral speech overlap across both live and offline chunks.
  - **Timestamp-Gated Lexical Anchor Alignment & Revisable Tail Reconciliation (`mergeTimestampedChunkSegmentsWithTelemetry`):** Aligns overlapping chunks on matching word/phrase anchors locked in global time (`|t_prev - t_next| <= 0.60 s`) closest to the nominal crossover—combining left-context casing from the outgoing chunk with right-context mid-stream punctuation from the incoming chunk (stripping synthetic chunk-final `.` periods and eliminating 100% of boundary word drops and duplications). When no lexical anchor overlaps, uses physical inter-word acoustic gaps (`next.startSec - prev.endSec < 0.38 s` vs `>= 0.85 s`) alongside English & German grammar rules to distinguish continuous mid-sentence flow from genuine sentence boundaries while preserving German noun capitalization.
  - **Early `300 ms` Ambient Noise Calibration, Rapid-Cadence Protection & Tuned `v5` Defaults (`AudioChunking`, `DictationChunkSettings`):** Combines global percentile tracking with an initial `300 ms` pre-speech room calibration window (`calibrateAmbientNoiseFloor`) so >95%-voiced non-stop speech in noisy rooms never loses track of background fan/traffic noise; adds hysteresis syllable-cadence detection (`estimateRapidCadencePauseBonusFrames`) so fast talkers (`>= 5.5` syllables/sec) aren't chopped at brief mid-clause catch-breaths; and updates un-customized defaults (`DEFAULTS_VERSION = 5`) to `650 ms` pause, `6.0 s` minimum live chunk (keeping short `< 6–8 s` dictations 100% single-pass), and `18.0 s` maximum chunk.
  - **Boundary-Aware Live LLM Sentence-Group Holding & Whole-Dictation Reconciliation (`planStreamingOverlapCommit`, `joinStreamingCleanedSegments`, `reconcileWholeDictationWithRawVoz`):** Background live LLM overlap now commits only complete, closed sentence groups across verified `CONFIDENT_PAUSE` cuts (`>= 0.45 s` acoustic gap), holding unclosed clauses, `VALLEY_OVERLAP` cuts, and cross-chunk verbal repairs together; fixes `joinStreamingCleanedSegments` so email salutations no longer insert spurious `\n\n` breaks inside body paragraphs; and reconciles multi-segment output against the full session's timestamp-merged `Voz` transcript so neither prefix nor tail sentences can ever be silently truncated.

## [2.15.0] - 2026-11-01

### Added, Changed & Removed
- **Replaced Legacy LLM Catalog with Curated Pure-Transformer 2026 Lineup & Promoted `Gemma 4 E2B` to Default (`ModelSettings`, `ModelDownloadManager`, `GemmaTextProcessor`, `SmartPipeline`, `SpeechRecognitionSettingsSection`, `OnboardingScreen`):**
  - **Removed Unstable `Liquid AI LFM3 1.7B` & Underperforming Small `Qwen` Models + Automatic Storage Cleanup:** Completely removed `Liquid AI LFM3 1.7B` (`lfm3_1_7b`), `Qwen 3 0.6B Lite` (`qwen3_0_6b_lite`), `Qwen 3 0.6B` (`qwen3_0_6b`), `Qwen 3 1.7B` (`qwen3_1_7b`), and `Qwen 2.5 1.5B Instruct` (`qwen2_5_1_5b`). On app launch, `DesertAntModelStorage.cleanupLegacyRemovedModels()` automatically deletes leftover cached model directories on device to reclaim storage cleanly, and `ModelSettings.load()` seamlessly migrates saved selections from removed IDs to **`Gemma 4 E2B`** (preserving existing `Gemma 4 E2B` downloads without re-downloading, and avoiding trapping upgrading users in Onboarding if `Gemma 4 E2B` is not yet downloaded).
  - **Promoted `Gemma 4 E2B` (`2.41 GB`) to `DEFAULT`:** Positioned **`Gemma 4 E2B`** (`litert-community/gemma-4-E2B-it-litert-lm`, `2,588,147,712` bytes) as OpenFlow's default recommended AI Post-Processing model with Adaptive Smart Thinking enabled by default and full NPU/GPU/CPU + MTP support.
  - **5 New Verified Apache-2.0 Pure-Transformer `.litertlm` Models (`1.45 GB` – `3.41 GB`):**
    1. **`MiniCPM 5 2B` (`1.45 GB`, `COMPACT`):** `litert-community/MiniCPM5-2B-LiteRT` (`MiniCPM5-2B_int4.litertlm`, `1,553,670,064` bytes) — compact 2.5B Transformer with a custom `< 240`-token `COMPACT_2B` system prompt engineered to fit inside its `prefill_256` signature bucket (avoiding `4×` padding to `prefill_1024`) and thinking disabled by default for fast single-pass cleanup.
    2. **`SmolLM3 3B` (`1.87 GB`, `BALANCED`):** `litert-community/SmolLM3-3B` (`SmolLM3-3B_q4_block32_ekv4096.litertlm`, `2,004,664,320` bytes) — balanced 3B multi-clause editor with automatic `## Metadata\n\nReasoning Mode: /no_think` vs `/think` system-header injection (`applyModelSystemHeader`) matching SmolLM3's baked-in Jinja chat template.
    3. **`IBM Granite 4.0 Micro` (`2.05 GB`, `DIRECT`):** `litert-community/granite-4.0-micro-LiteRT` (`granite-4.0-micro_int4.litertlm`, `2,198,475,104` bytes) — pure dense 3.4B Transformer direct-instruct editor (`supportsThinking = false`, zero `<think>` token overhead).
    4. **`Ministral 3 3B Instruct` (`2.18 GB`, `MULTILINGUAL`):** `litert-community/Ministral-3-3B-Instruct-2512` (`Ministral-3-3B-Instruct-2512_q4_block32_ekv4096.litertlm`, `2,342,895,616` bytes) — Mistral's 2512 3.4B direct-instruct model tuned for high-accuracy European multilingual formatting (`supportsThinking = false`).
    5. **`Gemma 4 E4B` (`3.41 GB`, `PRO 4B`):** `litert-community/gemma-4-E4B-it-litert-lm` (`gemma-4-E4B-it.litertlm`, `3,659,530,240` bytes) — flagship 4.5B Gemma 4 model with dynamic KV cache, NPU/GPU/CPU + MTP support, and maximum multi-clause reasoning accuracy for 10–16 GB RAM flagship devices.
  - **Per-Architecture KV Window Locking, RAM Headroom Guards & Special-Token Sanitization:** Keyed dynamic vs static KV window selection on `LlmModelChoice.hasDynamicKvCache` (locking static `ekv4096` graphs cleanly to `4,096` tokens across all memory modes while scaling dynamic Gemma 4 E2B/E4B windows across `1,536` / `2,048` / `4,096`), scaled per-model CPU XNNPACK RAM headroom guards (`minCpuFallbackAvailRamMb`) and `SmartPipeline` `Voz` + LLM co-residency thresholds (`canKeepVozAndLlmCoResident`, `canPrewarmLlmPromptCache`), bumped runtime shader-cache stamp (`litertlm_0.19.0_litert_2.3.2_v2`), and expanded output sanitization for Granite (`<|start_of_role|>...<|end_of_role|>`, `<|end_of_text|>`), Ministral (`[SYSTEM_PROMPT]`, `[INST]`, `<s>`, `</s>`), MiniCPM 5 (`<function name=...>`), and Gemma 4 (`<|tool>`, `<|tool_call>`).

## [2.14.2] - 2026-10-30

### Fixed & Improved
- **Fixed `Liquid AI LFM3 1.7B` Hidden `<think>` Channel Exhaustion & Unformatted Raw Fallback (`GemmaTextProcessor`, `ModelSettings`):**
  - **Root-Cause Fix for Missing `LlmMetadata.supports_thinking` Header (`resolveEffectiveSupportsThinking`):** `LFM3-1.7B_mixed_int4_ekv2048.litertlm` omits `supports_thinking = true` in its protobuf `LlmMetadata` header (`ModelInfo.Llm.supportsThinking() == false`), which previously caused `GemmaTextProcessor` to classify `LFM3` as `"Direct (non-thinking model)"` and omit `extraContext["enable_thinking"] = false` and `ThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)`. Because `LFM3`'s baked-in Jinja chat template (`{% set enable_thinking = enable_thinking | default(true) %}`) defaults `enable_thinking` to `true` whenever omitted, every turn opened `<|im_start|>assistant\n<think>` and routed all `396` decoded tokens invisibly into `message.channels["thought"]` before falling back to the unedited input text. `resolveEffectiveSupportsThinking` now treats `LlmModelChoice.supportsThinking` as authoritative so `enable_thinking = false` renders `<|im_start|>assistant\n<think></think>` and streams directly into visible output (`Thinking Off`).
  - **Token-Level `<think>` & Tool-Call Suppression (`buildTurnSuppressTokensConfig`):** Added `SuppressTokensConfig` masking `<think>` (`124901`), `<|tool_list_start|>` (`124903`), and `<|tool_call_start|>` (`124905`) on standard `LFM3 1.7B` non-NPU turns whenever thinking is disabled, mathematically guaranteeing `LFM3` cannot re-open a `<think>` channel or emit tool-call blocks even on complex multi-clause stress-test transcripts, while keeping manual `Thinking On` fully functional with `ThinkingBudgetConstraint` (`72` tokens).
  - **Streaming Hidden-Thought Safety Net & Upgrade Migration Guard:** Enforced live `<= 240`-char hidden-thought cancellation even when `effectiveDisableThinking == true` (returning safe fallback cleanly without triggering false GPU-to-CPU hardware cascades), preserved `LFM3`'s `defaultDisableThinking = true` across upgrades when no explicit model preference was previously saved, bypassed `SPAN_PATCH` in favor of `LFM3`'s fast direct single-pass rewrite, and sharpened `LIQUID_LFM_3`'s `< 245`-token `Input:` / `Output:` prompt for `'wait no'`, `'make that'`, and `'number one/two'` vertical lists.

## [2.14.1] - 2026-10-30

### Fixed & Improved
- **Eliminated `Liquid AI LFM3 1.7B` Native Loading Crashes & Hardened Tri-Hybrid Runtime Stability (`build.gradle.kts`, `ModelSettings`, `GemmaTextProcessor`, `SmartPipeline`):**
  - **Fixed Fatal Native `Backend.NPU` / `Backend.GOOGLE_TENSOR` JIT Compiler Crash on Load:** `LFM3-1.7B_mixed_int4_ekv2048.litertlm` omits `supported_backends` in its `LlmMetadata` header (`emptySet()`), which caused `v2.14.0`'s non-empty backend check to fall through and invoke `LiteRtCompilerPluginCompile` on `LFM3`'s `1.44 GB` unpartitioned tri-hybrid graph (`13` custom `kv_cache_c_*` short-conv tensors, `"No NPU file is part of this release"`), fatally crashing in native C++ inside `Engine.initialize()`. Set `LFM_3_1_7B.supportsNpuBackend = false` and gated NPU probing via `shouldAllowNpuBackend(...)` so standard `LFM3` goes directly to `Backend.GPU()` -> `Backend.CPU()` in both `AUTO` and `NPU` modes (unless a custom `*_npu.litertlm` bundle is side-loaded).
  - **Upgraded `litertlm-android` to `0.19.0` & Unified `litert` / `litert-gpu` `2.3.2` Shared Libraries:** Upgraded `com.google.ai.edge.litertlm:litertlm-android` from `0.18.1` to **`0.19.0`** (adding native GPU subgraph cache binding for `LFM3`'s `kv_cache_c_*` ping-pong short-conv state buffers) and packaged LiteRT **`2.3.2`** `libLiteRt.so` & `libLiteRtClGlAccelerator.so` ahead of `core:4.0.0`'s older `2.2.0` copies (with verified 100% C-API symbol compatibility for `Voz` and `Ear`).
  - **Locked Static `ekv2048` Context Window & Preserved Native Subgraph Activations:** Locked `selectTokenWindowCandidates` on `LFM_3_1_7B` (and non-dynamic `.litertlm` graphs) to `2,048` tokens across **all** memory modes including `LOW_MEMORY` (preventing `maxNumTokens = 1,536` / `4,096` native LiteRT buffer-size `ABSL_CHECK` aborts), kept `activationDataType = null` on `LFM3`, disabled positional `filterChannelContentFromKvCache` rewinding on non-positional `kv_cache_c_*` state, and packed `LFM3` prompt + transcript into a single unsplit `prefill_256` pass without dummy warm-up turns.
  - **Crash-Sentinel Shader-Cache Recovery, Runtime Cache Stamp & OOM Guards:** Added automatic runtime-version cache purging (`ensureCacheRuntimeStamp`) to wipe any incompatible `v2.14.0` / `0.18.1` cache files on upgrade, synced `.lock` crash-sentinel recovery (`prepareBackendInitAttempt`) that purges half-written OpenCL shader caches and retries with `":nocache"` (or skips a repeatedly crashing GPU driver after 2 native crashes), a `1,700 MB` free-RAM guard before `LFM3`'s `2.21 GB` CPU `XNNPACK` fallback, and realistic `1,250 MB` / `2,400 MB` `SmartPipeline` RAM staging thresholds so `Voz` swaps out cleanly before loading `LFM3` on RAM-constrained phones.

## [2.14.0] - 2026-10-30

### Added, Improved & Fixed
- **Liquid AI `LFM3 1.7B` Added as Default Formatting LLM & `Gemma 4 E2B` Positioned for High-End Devices (`ModelSettings`, `ModelDownloadManager`, `SpeechRecognitionSettingsSection`, `OnboardingScreen`, `GemmaTextProcessor`, `SmartPipeline`):**
  - **Added Official `Liquid AI LFM3 1.7B` (`litert-community/LFM3-1.7B-LiteRT`, `1.34 GB`):** Integrated `LFM3-1.7B_mixed_int4_ekv2048.litertlm` (`1,441,620,928` bytes, SHA-256 verified, tri-hybrid architecture with `13` gated short convolutions + `5` sliding-window attention + `6` GQA layers and `~1,000 MB` standalone RAM) and set **`LFM_3_1_7B` (`DEFAULT`)** as OpenFlow's default AI post-processing model while preserving **`Gemma 4 E2B` (`HIGH-END`)** unchanged with its full flagship prompt and Adaptive Smart Thinking for high-end devices.
  - **Thinking Disabled by Default on `LFM3` (`defaultDisableThinking`):** Added per-model `defaultDisableThinking` defaults (`true` on `LFM3 1.7B` for instant zero-thought direct output; `false` on `Gemma 4 E2B` & `Qwen 3` models). Switching between models in Settings or auto-enabling after download automatically applies each model's optimal default while preserving manual toggles on the active model.
  - **`prefill_256`-Engineered `LlmPromptTier.LIQUID_LFM_3` System Prompt (`4×` Faster Prefill):** Because `LFM3-1.7B` ships prefill signatures `{1, 4, 16, 64, 256, 1024}` with **no `512` bucket**, any system prompt exceeding `256` tokens pads `4×` up to `prefill_1024`. Built a dedicated slash-condensed `< 245`-token `LIQUID_LFM_3` prompt tier (including ChatML wrapper tags, app-context hint, and 1 grounded example) so `prefillPrefaceOnInit = true` lands inside `prefill_256`.
  - **Zero-Waste `AUTO` Backend Selection, Fast `1.2s` Recording Overlap & `LFM3` Special-Token Sanitization:** Skips wasted `Backend.NPU` init probes in `AUTO` mode when `LFM3`'s static `ModelInfo` declares only `[CPU, GPU]` (while still probing NPU when `HardwareAccelerator.NPU` is selected or an `*_npu.litertlm` bundle is present), includes `LFM3 1.7B` in `SmartPipeline`'s `1,200 ms` `FAST_POST_PROC_OVERLAP_MS` pre-warm path (`t = 0 ms` start on bubble tap), and strips orphan closing `</think>` prefixes, `<tool_call>` blocks, `<|startoftext|>`, and `<|pad|>`.
- **Fixed Missing / Dropped Spoken Text Across Audio Capture, Chunking, `Voz` STT & LLM Post-Processing (`AudioRecordingController`, `SmartPipeline`, `AudioChunking`, `GemmaTextProcessor`, `FloatingBubbleService`):**
  - **3-Tier Post-Stop AudioFlinger / DSP HAL Flush (`computeStopFlushGraceMs`):** Fixed final spoken words getting cut off when tapping Stop right at the end of a phrase (where `80–130 ms` of final speech is still in flight inside Android's AudioFlinger/DSP pipeline while the last `80 ms` of `pcmBuffer` sat in a stop-consonant closure). `stopRecording()` now waits `165 ms` when speech is active in the trailing `160 ms`, `95 ms` to flush HAL buffers whenever speech occurred within the last `450 ms`, and `0 ms` when already silent `>= 450 ms`, followed by a `32`-iteration non-blocking HAL buffer drain.
  - **Full Parakeet TDT Conformer Right-Context & Kernel Padding in `SmartPipeline.transcribe()`:** Restored `minLeadSilencePadSamples = 5_120` (`320 ms`), `minTailSilencePadSamples = 10_240` (`640 ms` = `8` Conformer frames of TDT right-context lookahead), `minTotalSamples = 25_600` (`1.60 s` for the `31 * 80 ms` depthwise conv kernel), and `0.0018f` / `500 ms` outer silence-trim margins so `Voz` never withholds final words or starves on short 1–2 word utterances.
  - **`150 ms` Forced-Cut Micro-Overlap & Sensitive `0.0020f` Tail Speech Detection (`AudioChunking`):** Added `FORCED_CUT_OVERLAP_SAMPLES = 2_400` (`150 ms`) strictly on forced non-pause live cuts (`usable >= maxChunk`) so continuous speech is never severed mid-syllable (`stitchChunkTranscripts` deduplicates boundary words), and lowered `hasAnyTailSpeech`'s RMS floor to `0.0020f` (`4` frames / `80 ms`) so quiet 1-syllable final words (`"no"`, `"it"`, `"so"`, `"ok"`) after a live pause cut are never dropped while rejecting `40 ms` button taps.
  - **Decimal-Safe Sentence Sieve & LLM Anti-Truncation Recovery (`GemmaTextProcessor`):** Replaced `SENTENCE_TOKENIZE_REGEX` with disjoint $O(N)$ lookahead `(?:[^.!?…\n]|\.(?=\d))+(?:[.!?…]+|$)` and exempted already-formatted `version 2.8.0` tokens from `NUMBER_AND_UNIT_TRIGGER_REGEX` so decimals/versions never split sentences mid-number or miss fast-path sieve bypass, raised `1,536`-window `maxBaseCap` to `448` tokens, and added lexical & tail-anchor anti-truncation recovery (`isSuspiciouslyTruncatedOutput`) so any premature `<|im_end|>` sentence drop on non-backtrack transcripts safely preserves 100% of spoken words.

## [2.13.0] - 2026-10-29

### Added, Improved & Fixed
- **NPU Runtime 2.3.2 Upgrade & Fixed Native NPU Dispatch / Compiler-Plugin Discovery (`build.gradle.kts`, `NpuHardwareManager`, `GemmaTextProcessor`, `ModelSettings`):**
  - **Upgraded `litert-npu-runtime-{qualcomm,mediatek,google-tensor}` from `2.3.0` to `2.3.2`:** Pulls in the latest Qualcomm QNN HTP (`v73` / `v75` / `v79`), MediaTek NeuroPilot (`v8` / `v9`), and Google Tensor (`G3` / `G4` / `G5` Artisan) dispatch & on-device compiler plugins.
  - **Fixed `LITERT_DISPATCH_LIBRARY_DIR` / `LITERT_COMPILER_PLUGIN_LIBRARY_DIR` Path Resolution:** Pointed LiteRT's dispatch and compiler-plugin environment variables in `NpuHardwareManager.configureNativeRuntime()` to `context.applicationInfo.nativeLibraryDir` (where `libLiteRtDispatch_*.so` and `libLiteRtCompilerPlugin_*.so` are extracted by `useLegacyPackaging = true`), while combining `nativeLibraryDir` and `/vendor/lib64` in `QNN_LIBRARY_PATH`. Previously, pointing `LITERT_DISPATCH_LIBRARY_DIR` solely at `/vendor/lib64` prevented `libLiteRt.so` from finding the bundled NPU dispatch and JIT compiler libraries.
  - **Unconditional NPU Candidate Probing & Drop-In NPU Model Support (`resolveBestModelFile`):** Enabled `supportsNpuBackend = true` across all `LlmModelChoice` models, prioritized `Backend.GOOGLE_TENSOR()` on Pixel Tensor devices alongside `Backend.NPU(nativeLibraryDir)`, and added automatic detection of NPU-specific `.litertlm` files (`*_npu.litertlm`, `*_NPU_Uncompiled.litertlm`) in the model directory with graceful cascade to `GPU` -> `CPU`.
- **Faster On-Device LLM Inference, `FLOAT16` Activations & Instant KV-Cache Pre-Warming (`GemmaTextProcessor`, `SmartPipeline`):**
  - **Removed Production `ExperimentalFlags.enableBenchmark = true` Overhead:** Stopped enabling LiteRT-LM's native per-token benchmark profiling mode during normal production `Engine.initialize()` (retaining it strictly inside the Settings Speed Benchmark), eliminating synchronous JNI/GPU/NPU profiling barriers on every token.
  - **`ActivationDataType.FLOAT16` on GPU & NPU:** Configured `EngineConfig(activationDataType = ActivationDataType.FLOAT16)` on GPU/NPU backends (with automatic fallback if a specific model signature rejects it) to halve activation memory bandwidth during prefill and decode.
  - **Instant (`0 ms`) Warm-Model Prompt Pre-Warming & Tiered Recording Overlap:** Reduced recording-overlap delay from a flat `4,500 ms` to **`0 ms` immediately after `Voz` is ready** when the LLM is already resident in RAM (so `prewarmSystemPrompt` finishes while the user is still speaking their first second of audio), **`1,200 ms`** (`FAST_POST_PROC_OVERLAP_MS`) for compact models (`Qwen 3 0.6B` / `Lite` / `Punct`), and **`2,000 ms`** (`DEFERRED_POST_PROC_OVERLAP_MS`) for larger models; tightened `schedulePostDictationPromptPrewarm()` delay from `400 ms` to `40 ms` so back-to-back dictations hit a warm KV cache (`~20–35 ms` TTFT).
  - **Expanded `< 1 ms` Zero-LLM Fast Path (`canBypassLlmFastPath`):** Expanded deterministic fast-path eligibility from `18` words (`140` chars) to `28` words (`220` chars) for clean, well-punctuated sentences.
- **End-to-End Audio, Conformer & Text-Injection Latency Reductions (`AudioRecordingController`, `SmartPipeline`, `StreamingDictationSession`, `TextInjectionAccessibilityService`):**
  - **Smart Trailing-Silence Stop Grace Skip (`hasTrailingSpeechEnergy`):** `AudioRecordingController.stopRecording()` now inspects the trailing `80 ms` (`1,280` samples) of the capture buffer and skips the post-stop wait in **`0 ms`** when the user already paused before tapping Stop (and uses a tight `75 ms` grace window instead of `180 ms` when tapped mid-word), saving **`105–180 ms`** on every dictation stop.
  - **Tighter `Voz` Conformer Padding & Faster Single-Window `Ear` Pre-Detection:** Reduced `prepareChunkForInference` silence runway from `960 ms` (`5,120` lead + `10,240` tail, `25,600` min) to `480 ms` (`2,560` lead + `5,120` tail, `16,000` min), cutting 6 Conformer encoder frames per chunk; lowered live `Ear` pre-detection threshold to `1.2s` (`19,200` samples) with `Options(windows = 1)` on short `< 2.5s` slices and `85 ms` active streaming poll cadence.
  - **Progressive Low-Latency Paste Verification:** Replaced fixed `35 ms + 35 ms + 45 ms + 65 ms` sleeps in `TextInjectionAccessibilityService` with `8 ms` clipboard settle, `15 ms` focus settle, and progressive `12 ms -> 28 ms -> 55 ms` verification polling, saving **`~60–75 ms`** on every paste into standard Android & Compose inputs while keeping full `95 ms` cumulative patience for slow WebViews.

## [2.12.2] - 2026-10-28

### Fixed & Improved
- **Eliminated Gray Placeholder / Hint Text Typing Bug & Upgraded Text-Field Input System (`TextInjectionAccessibilityService`, `GemmaTextProcessor`):**
  - **Widget-Native `ACTION_PASTE`-First Injection:** Switched primary text injection on focused inputs to verified widget-native `ACTION_PASTE` (ensuring target `ACTION_FOCUS` + refreshed `hasPrimaryClip()` state first for both AOSP `TextView` and Jetpack Compose `SemanticsActions.PasteText`), operating directly on the widget's real internal buffer (`EditText.Editable`, Compose `TextFieldValue`/`TextFieldState`, Chromium DOM) so screen-reader placeholder/hint strings in `AccessibilityNodeInfo.getText()` are never typed out into the text field, while preserving rich-text spans and Undo/Redo history.
  - **Multi-Signal Disguised Placeholder Sanitizer (`sanitizeEditableNodeText` / `extractSanitizedEditableText`):** Strips unmarked gray placeholders, Material `TextInputLayout` `placeholderText` / `", <hint>"` suffixes, Jetpack Compose `DecorationBox` merged child `Text` placeholders, static `-1..-1` wrapper labels, and ellipsis prompts (`"..."` / `"…"`) both on sanitized `ACTION_SET_TEXT` fallback and in `GemmaTextProcessor.inspectActiveFieldContextStatic` (preventing placeholder text from falsely triggering mid-sentence lowercase continuation).
  - **Smart Context-Aware Paste Spacing & Deeper Focus Resolution (`computeSmartPastePayload`):** Automatically inserts smart boundary spaces on back-to-back dictations and mid-sentence cursor insertions (`selectionStart > 0 || selectionEnd > 0`) while suppressing auto-spaces in empty/placeholder fields (`0..0`), email, phone/number, password, and spaceless URL inputs; expanded paste-time-only focus search bounds (`MAX_BFS_NODES = 320`, `MAX_DRILL_NODES = 192`) and depth-2 `TextInputLayout` event-source capture.
- **Fixed Duplicate Clipboard Copies (`FloatingBubbleService`, `TextInjectionAccessibilityService`):**
  - **Strict Single-Write Clipboard Contract (`TextInjectionResult`):** Removed redundant pre-injection and post-injection `ClipboardManager.setPrimaryClip` calls in `FloatingBubbleService.processAudio()` so dictated text is written to the system clipboard **strictly once per dictation**—eliminating duplicate keyboard clipboard-history entries and duplicate clipboard notifications.

## [2.12.1] - 2026-10-28

### Fixed
- **Fixed Floating Bubble Dictation Regression Producing No Text Field or Clipboard Output (`TextInjectionAccessibilityService`, `FloatingBubbleService`, `AudioRecordingController`, `BubbleOverlayComponent`, `SmartPipeline`, `GemmaTextProcessor`, `accessibility_service_config.xml`):**
  - **Eliminated Main-Looper Accessibility IPC Freezes:** Removed multi-window Accessibility subtree BFS walks (`resolveBestTargetInputNode`) from periodic keyboard visibility checks (`refreshKeyboardVisibilityState()`), keystroke event listeners (`typeViewTextChanged`), `t = 0 ms` recording-start focus pinning (`captureTargetNodeForDictation`), and background context inspection (`GemmaTextProcessor.inspectActiveFieldContextStatic`). Keyboard detection now uses strictly `O(1)` `WindowMetrics` IME insets and `TYPE_INPUT_METHOD` window geometry checks with zero node-tree walks on `Looper.getMainLooper()`.
  - **Off-Main-Thread `AudioRecord` Capture & Race-Free Recording Cycles:** Moved `AudioRecordingController.startRecording()` and `stopRecording()` onto `Dispatchers.IO`, guarded start/stop transitions with `recordingCycleId` + `rememberUpdatedState` in `BubbleOverlayComponent`, and deferred heavy `Gemma 4 E2B` live-recording overlap (`4.5s` + `2.9 GB` free-RAM guard) plus restored `200 ms` (`3,200`-sample) `Voz` warm-up buffers so speech capture and stop-tap transcription never stall or trigger low-memory kills.
  - **Post-Action Verified Text Injection (`hasConfirmedTextInjection`) + Guaranteed Intact Clipboard:** Every non-blank transcription is now copied to the clipboard upfront as plain `ClipData` (`clearPrimaryClip()` and `EXTRA_IS_SENSITIVE` masking removed so dictated text is never wiped or hidden on Android 10–15). Both `ACTION_SET_TEXT` and `ACTION_PASTE` now verify via `AccessibilityNodeInfo.refresh()` (`+45 ms` / `+110 ms`) that the focused input's text, placeholder-hint state, or cursor actually changed—automatically falling back between `ACTION_SET_TEXT`, `ACTION_PASTE`, focus restoration, and `"Copied to clipboard"` notification whenever a wrapper or custom editor silently ignores an action, and removing unfocused single-editable guessing so text is never sent to an unrelated view.
  - **Explicit No-Speech Feedback:** Blank/silent captures now return cleanly to `IDLE` with a `"No speech detected"` toast instead of displaying a misleading green completion checkmark with zero output.

## [2.12.0] - 2026-10-27

### Added, Improved & Fixed
- **Zero-Wait Parallel Model Loading & Live Transcription While Recording (`SmartPipeline`, `StreamingDictationSession`, `FloatingBubbleService`, `AudioRecordingController`, `DictationChunkSettings`):**
  - **`t = 0 ms` Parallel Model Load on Bubble Tap:** Starts `SmartPipeline.onRecordingStartedAsync()` simultaneously with `AudioRecord` hardware initialization (`80–160 ms` head start), prioritizing `Ear` (`10 MB`) + `Voz` (`1.19 GB`) with a fast `100 ms` (`1,600`-sample) accelerator warm-up.
  - **Lock-Free Inference Preemption (`pendingInferenceRequests`):** Increments `pendingInferenceRequests` *before* acquiring `pipelineMutex` so live audio chunks and Stop-tap transcriptions preempt background synthetic warm-up, LLM loading, and system-prompt pre-warming in `0 ms`—never blocking speech transcription behind multi-GB model loading.
  - **Live Mid-Sentence `Ear` Language Pre-Detection:** Peeks at the leading `~1.8s–3.5s` of live speech (`AudioRecordingController.peekLeadingSamples`) while you are still speaking your first sentence so `Ear` resolves spoken language *before* Chunk `#0` is even cut.
  - **Deferred & Inter-Chunk Post-Processor Overlap + Snappier Chunking Defaults (`DEFAULTS_VERSION = 4`):** Defers opportunistic co-resident LLM / `Punct` loading by `2.0s` while recording (keeping `< 2s` quick replies on the `< 1 ms` Zero-LLM Fast Path at `0 MB` LLM RAM), prepares/pre-warms the post-processor during inter-chunk idle gaps, supports live prefix cleanup for both `LiteRT-LM` and `Punct`, coalesces speech while `Voz` cold-loads, uses adaptive buffer-aware polling (`110 ms` active / `450 ms` buffer-fill sleep), and tunes default live chunking to `4.0s` min chunk, `550 ms` pause, and `16.0s` max chunk.
- **Background Efficiency & Deep-Sleep Battery Optimization (`SmartPipeline`, `FloatingBubbleService`, `TextInjectionAccessibilityService`):**
  - **Fixed `TRIM_MEMORY_UI_HIDDEN` False Eviction Bug (`classifyTrimMemoryAction`):** Fixed Android's two-band `ComponentCallbacks2` level comparison where leaving OpenFlow Settings (`TRIM_MEMORY_UI_HIDDEN == 20 > TRIM_MEMORY_RUNNING_LOW == 10`) unintentionally triggered low-memory model eviction when switching into a chat app; `UI_HIDDEN` now drops only standby KV cache while preserving loaded weights.
  - **45-Second Screen-Off Deep-Sleep Auto-Unload (`onScreenInteractiveChanged`):** Turning the display OFF immediately drops standby LLM KV cache and caps idle model retention at `45s` (`computeEffectiveIdleTimeoutMs`), releasing NPU/GPU/CPU sessions for deep sleep without penalizing brief lock/unlock checks.
  - **Adaptive Main-Looper Heartbeat & Deduplicated Window Polling:** Scaled `FloatingBubbleService` heartbeat (`300 ms` active dictation / `550 ms` visible bubble / `1,100 ms` hidden standby, `0%` CPU when screen is OFF) and switched `TextInjectionAccessibilityService` to lightweight `3.5s` watchdog mode whenever `FloatingBubbleService` is active, eliminating duplicate `getWindows()` IPC polling.
- **Bulletproof Focused Text-Field Auto-Paste (`TextInjectionAccessibilityService`, `GemmaTextProcessor`, `accessibility_service_config.xml`):**
  - **5-Tier Focused Input Resolution + Focus Pinning:** Captures the active editable target at `t = 0 ms` on bubble tap (`captureTargetNodeForDictation`), tracks focus/click/selection/text-changed events, skips `TYPE_APPLICATION_OVERLAY` and `TYPE_INPUT_METHOD` windows, drills into `WebView` / `AndroidComposeView` subtrees via bounded BFS (`<= 420` nodes) to find inner `<input>`, `contenteditable`, and Jetpack Compose `TextField`/`BasicTextField` nodes, and falls back to pinned/recent nodes or sole visible editable inputs when OEM ROMs momentarily drop `FOCUS_INPUT`.
  - **Eliminated `AccessibilityNodeInfo.recycle()` Cache Poisoning:** Removed deprecated `.recycle()` calls in `GemmaTextProcessor.inspectActiveFieldContextStatic` and `TextInjectionAccessibilityService` that mutated shared `AccessibilityCache` nodes right before text injection.
  - **Direct `ACTION_SET_TEXT` Priority + Placeholder Hint Protection + Smart Spacing:** Clears `isShowingHintText` placeholder hints (`"Message"`, `"Search..."`) so hint strings are never concatenated, uses direct Accessibility IPC `ACTION_SET_TEXT` + `ACTION_SET_SELECTION` first on empty and cursor-known fields (completely bypassing Android 12–15 background clipboard restrictions) with automatic `ACTION_PASTE` fallback (`750 ms` async clipboard restore), smart boundary spacing (`spliceTextForSetText`), and automatic `ACTION_FOCUS` restoration + `90 ms` transition retry.

## [2.11.1] - 2026-10-27

### Fixed
- **Fixed `GemmaTextProcessor` Crash in Speed Benchmark & AI Post-Processing (`NoClassDefFoundError: com.voicebubble.openflow.core.speech.GemmaTextProcessor`):**
  - Removed the unbounded `\s+` quantifier inside the negative lookbehind of `SPOKEN_COLON_BEFORE_LIST_REGEX` (`semicolon\s+or` -> `or`) in `GemmaTextProcessor.kt`, which passed OpenJDK desktop regex compilation in JUnit but threw `PatternSyntaxException` (`U_REGEX_LOOK_BEHIND_LIMIT`) inside Android's ICU4C regex engine during `<clinit>` class initialization.
  - Added automated JUnit reflection verification across all `Regex` fields in `GemmaTextProcessor`, `SmartPipeline`, `PunctuationRestorer`, `StreamingDictationSession`, and `FloatingBubbleService` to enforce strict Android ICU4C bounded-lookbehind compliance.
- **Fixed Floating Dictation Bubble Appearance, Surface Attachment & Dictation Responsiveness (`FloatingBubbleService`, `TextInjectionAccessibilityService`, `BubbleOverlayComponent`, `SmartPipeline`):**
  - Restored `ComposeView` `View.VISIBLE` surface attachment on `WindowManager` (`alpha = 0.0f` + `FLAG_NOT_TOUCHABLE` when hidden) instead of `View.GONE` / `View.INVISIBLE`, preventing unallocated surfaces, missing root `WindowInsets`, and untouchable overlay states on Android 11–15 / Samsung One UI.
  - Moved `TextInjectionAccessibilityService` keyboard inspection onto `Dispatchers.Main` with staggered post-event animation checks (`80 ms` – `600 ms`) and restored unconditional Main-Looper `refreshNow()` checks while the display is interactive so `AccessibilityService.getWindows()` reliably detects `TYPE_INPUT_METHOD` soft keyboards on Samsung One UI and all OEM ROMs—while keeping **true `0%` CPU suspension (`isScreenInteractive.first { it }`)** whenever the screen is off.
  - Decoupled `SmartPipeline.onRecordingStartedAsync()` into separate lock phases so `Voz` speech loading releases `pipelineMutex` immediately before opportunistic co-resident LLM loading / prompt pre-warming, and added immediate `"Loading Voz..."` / `"Transcribing..."` pill progress feedback when stopping a dictation from `0 MB` Standby.

## [2.11.0] - 2026-10-27

### Added & Improved
- **Configurable Auto-Unload of All Models + Lazy On-Tap Loading (`ModelSettings`, `SmartPipeline`, `StreamingDictationSession`, `FloatingBubbleService`, `MainActivity`, `SpeechRecognitionSettingsSection`):**
  - Added a configurable **Auto-Unload All Models When Idle (Battery Saver)** setting (`Immediately (0m)`, `1m`, `2m`, `5m` [default], `10m`, `15m`, `30m`, `Never`), plus an instant **Unload Now** action in Settings.
  - **Zero-RAM Cold Start & Lazy On-Tap Loading:** App launch and background service startup no longer eagerly load `Voz`, `Ear`, or `Punct` into RAM (`0 MB` Standby by default). Models are loaded lazily on demand as soon as the floating dictation bubble is tapped (`onRecordingStartedAsync()`), overlapping model initialization and LLM KV-cache pre-warming with live speech capture so medium and long dictations finish seamlessly.
  - **Full Pipeline Idle Eviction:** When the configured idle timeout expires (or immediately after dictation when set to `Immediately`), OpenFlow unloads **every** model (`Voz`, `Ear`, `Punct`, AND the active `LiteRT-LM` LLM + standby KV cache) back to `0 MB` in RAM.
- **Background Service Battery Optimization (`FloatingBubbleService`, `TextInjectionAccessibilityService`, `BubbleOverlayComponent`):**
  - **True 0% CPU While Screen Is Off:** Eliminated continuous background polling loops while the screen is off in both `FloatingBubbleService` and `TextInjectionAccessibilityService`—both coroutines now suspend completely on `isScreenInteractive.first { it }` (`0` CPU wakeups until `ACTION_SCREEN_ON` / `ACTION_USER_PRESENT`).
  - **Event-Driven Keyboard Tracking & Low-Power Safety Cadence:** Replaced `180–200 ms` polling with instant `AccessibilityEvent`-driven keyboard detection (with keystroke selection-event throttling and debounced slide-in verification) plus a low-power safety backoff (`1.2s` active / `3.5s–4.0s` idle, `15s` watchdog).
  - **Zero Idle Overlay Redraws:** Hidden overlay states now switch `ComposeView` to `View.GONE` on Android 11+ (`View.INVISIBLE` on Android 8–10) to suspend Compose layout/draw passes, and `audioController.rmsLevel` is collected strictly during `OverlayBubbleState.RECORDING`.
- **Concise GB-Only LLM Cards with Zero Speed or RAM Claims (`ModelSettings`, `SpeechRecognitionSettingsSection`):**
  - Simplified all 5 local LLM selector cards to display exact download sizes in **GB** (`0.32 GB`, `0.57 GB`, `0.91 GB`, `1.49 GB`, `2.41 GB`) alongside ultra-short 3–4 word descriptions and download/load state, removing duplicate MB download badges and removing all speed (`tok/s`) and device RAM (`4 GB+ RAM` / `~MB RAM`) claims.
- **Major `Gemma 4 E2B` System Prompt & Structural Formatting Upgrade (`ModelSettings`, `GemmaTextProcessor`):**
  - Replaced `Gemma 4 E2B`'s unstructured wall-of-text system prompt with crisp, numbered, dedicated `FLAGSHIP_GEMMA_4` instructions across all 6 presets (`CLEAN_AND_POLISH`, `STRICT_CLEANUP`, `CONCISE_DIRECT`, `PROFESSIONAL_MESSAGE`, `STRUCTURED_NOTES`, `CUSTOM`), paired with multi-paragraph/numbered-list/spoken-email/German few-shot grounding and a `<35 words` telegraphic reasoning rule (`thinkingTokenBudgetCap = 256`).
  - Enforced vertical newline formatting on sequential numbered lists (`expandInlineSequentialLists`, spoken `"colon"` normalization before list items, expanded `"number one ... number two ..."` sequence detection, and paragraph-preserving `splitLongTranscript`) so multi-item lists never collapse onto a single paragraph line.

## [2.10.0] - 2026-10-27

### Added & Improved
- **Smart Screen Keep-Awake While Bubble Is Visible, Transcribing & Running LLM (`FloatingBubbleService`, `SmartPipeline`):**
  - Keeps the display bright and prevents screen dimming/timeout whenever the floating dictation bubble is visible on screen (`IDLE`), while recording (`RECORDING`), and throughout speech transcription (`Ear` / `Voz` / `Punct`) and on-device LLM loading & post-processing (`PROCESSING` / `PipelinePhase.TRANSCRIBING` / `isActivelyProcessing`).
  - Removed the premature `setKeepScreenOn(false)` call in `onStopRecording` that previously allowed the display to sleep mid-transcription/LLM pass.
  - Combines `WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON` + `ComposeView.keepScreenOn` with a bounded, auto-renewed `PowerManager` display wake lock (`SCREEN_BRIGHT_WAKE_LOCK or ON_AFTER_RELEASE`, without `ACQUIRE_CAUSES_WAKEUP`) so OEM Android skins that ignore `FLAG_KEEP_SCREEN_ON` on `FLAG_NOT_FOCUSABLE` overlays also keep the display on, while immediately releasing in `0 ms` when the bubble hides, on manual hardware Power-button screen off (`ACTION_SCREEN_OFF`), or in `onDestroy()`.
- **Collapsible On-Device LLM Speed Benchmark — Uncached vs Cached System Prompt (`SpeechRecognitionSettingsSection`, `GemmaTextProcessor`, `SmartPipeline`, `ModelSettings`):**
  - Added a collapsible (**collapsed by default**, expandable on tap) **Speed Benchmark** section at the bottom of *AI Post-Processing & Cleanup* whenever the selected LLM is downloaded on disk.
  - Includes a sample selector dropdown with **5 realistic everyday dictation examples**, **2 complex multi-clause/self-correction/spec stress-test examples**, and a **Custom Text Input** option.
  - Benchmarks the selected model with your active system prompt preset & thinking configuration across **Prompt Uncached** (cold prefill) vs **Prompt Cached** (warm `prefillPrefaceOnInit` KV cache) in **tokens/sec** (end-to-end effective `tok/s` + decode `tok/s` + prefill `tok/s`), **TTFT (`ms`)**, **total latency (`ms`)**, and **KV-cache speedup (`×`)**, and displays the actual cleaned **Model Output** below.

## [2.9.0] - 2026-10-27

### Added & Improved
- **6-Pillar On-Device LLM Speed & Efficiency Engine (`GemmaTextProcessor`, `SmartPipeline`, `StreamingDictationSession`, `ModelSettings`, `SpeechRecognitionSettingsSection`):**
  1. **Zero-LLM Fast Path (`< 1 ms` Clean Utterance Bypass):** Evaluates `canBypassLlmFastPath` *before* unloading `Voz` or loading an unloaded LLM into RAM—completing clean, punctuated concise utterances (`1–18` words, zero fillers/stutters/backtracks/spoken numbers/acronyms/list cues) deterministically in `< 1 ms` with `0 MB` LLM RAM and `0` battery cost, while applying custom vocabulary casing and mid-sentence cursor continuation.
  2. **Adaptive Smart Auto-Thinking (`gemmaAdaptiveThinking = true` by Default) + Tight Reasoning Caps:** Keeps `Disable Model Thinking` OFF by default while adding **Adaptive Smart Thinking** (ON by default): automatically skips `<think>` / `<|channel>thought` reasoning tokens (`0` thought tokens + `promptCache = HIT`) on ~85%+ of everyday dictations (including fillers and spoken numbers) for `2×–4×` faster cleanup, and dynamically enables reasoning *only* on mid-sentence backtracks, spoken list enumerations, structural presets (`STRUCTURED_NOTES`, `CONCISE_DIRECT`, `CUSTOM`), or dense multi-clause blocks—enforcing tight GPU/CPU `thinkingTokenBudgetCap` (`48` / `56` / `88` / `144` tokens) and live streaming NPU thought cutoffs.
  3. **Live Streaming Chunk-by-Chunk LLM Overlap While You Speak (`StreamingDictationSession`):** When `Voz` + LLM co-residency RAM is available and the audio chunk queue is momentarily empty while you speak the next chunk, cleans finalized earlier chunks in the background once the lookahead chunk confirms a closed sentence boundary (`canCommitStreamingPrefixForOverlap`) without a leading backtrack or conjunction—leaving only the final tail chunk after tapping Stop.
  4. **Compact Edit-Patch (`SPAN_PATCH`) Mode (`lhs => rhs` / `NONE`) on Long Prose:** On `>= 45`-word (`>= 250`-char) single-paragraph dictations for `Qwen 2.5 1.5B`, `Qwen 3 1.7B`, and `Gemma 4 E2B`, prompts for `NONE` (1 token!) or localized `exact source phrase => edited phrase` replacements (`3×–8×` fewer output tokens), validates every anchor deterministically via `applyVerifiedSpanEdits`, and falls back seamlessly to full rewrite if any anchor is ambiguous.
  5. **`LiteRT-LM` Engine, Right-Sized KV Windows, Pure Greedy Decoding & Streaming Early-Abort:** Right-sizes `maxNumTokens` per model (`1,536` preferred for `0.6B` & `1.5B Direct`, `2,048` preferred for `1.7B` & `Gemma 4 E2B`, cascading up to `4,096` for static NPU graphs), enables `ExperimentalFlags.filterChannelContentFromKvCache = true`, switches non-NPU built-in presets to pure greedy `SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0)` + `NoRepeatNgramConfig(6, 64)`, and executes turns via streaming `sendMessageAsync` with instant `cancelProcess()` early-abort on runaway length or 3× tail repetition (`hasRunawayTailRepetition`).
  6. **Input-Grounded Sentence Sieve + Drop-In `LoraConfig` Support:** Partitions multi-sentence transcripts (`>= 3` sentences) via `partitionSentenceSieve` so already-clean sentences are preserved 100% verbatim in `0 ms` (`0` tokens) while only dirty sentence spans are routed to the LLM (coupling short fragments and conjunction/repair-leading sentences with their preceding neighbor), and auto-detects optional `<modelId>.lora` / `adapter.lora` adapters in the model directory (`LoraConfig` + ~30-token `buildCompactLoraSystemInstruction` for ~90% faster prefill).

## [2.8.0] - 2026-10-27

### Added & Improved
- **5 Selectable Local AI Post-Processing LLMs — Mainly Smaller & Faster (`LlmModelChoice`, `DesertAntModel`, `ModelDownloadManager`, `GemmaTextProcessor`):**
  - Expanded on-device AI cleanup & reformatting beyond the 2.5 GB `Gemma 4 E2B` with 4 smaller, faster, un-gated, multilingual (all 25 European languages) official Google AI Edge `LiteRT-LM` models:
    - **`Qwen 3 0.6B Lite` (`329 MB`, INT4 dynamic `wi4b32`):** Tiny download & ultra-fast cleanup (`+350 MB` incremental RAM, `4 GB+` phones).
    - **`Qwen 3 0.6B` (`585 MB`, Recommended Default):** Ideal speed-to-accuracy sweet spot across European languages (`+450 MB` incremental RAM, `6 GB+` phones; existing `Gemma 4 E2B` users automatically retain their selection on upgrade).
    - **`Qwen 3 1.7B` (`932 MB`, INT4 dynamic `wi4b32`):** Balanced accuracy & fast cleanup on mid-sentence backtracks, numbers, and lists (`+650 MB` incremental RAM, `6 GB+` phones).
    - **`Qwen 2.5 1.5B Instruct` (`1,524 MB`, INT8 multi-prefill):** Direct non-thinking instruct model with zero reasoning overhead (`+750 MB` incremental RAM, `6 GB+` phones).
    - **`Gemma 4 E2B` (`2,468 MB`, Experimental Flagship):** Maximum accuracy with Qualcomm QNN / MediaTek NeuroPilot / Google Tensor NPU + GPU/CPU MTP support (`+850 MB` incremental RAM, `8 GB+` phones).
- **Zero Unnecessary Multi-Model RAM Loading (`SmartPipeline`, `ModelSettings`, `ModelDownloadManager`):**
  - **Strict Single-LLM Residency:** At most 1 LLM can ever be enabled or loaded into RAM at any instant; switching models or disabling AI post-processing immediately closes and frees the previous `Engine` + KV cache before loading anything else.
  - **Zero `Punct` + LLM Overlap:** Automatically unloads and bypasses `Punct` (~120 MB) whenever the selected LLM is enabled & downloaded (retaining `Punct` purely as an automatic fallback if an LLM fails to load).
  - **Zero-RAM Cold Start & 5-Minute Burst Eviction:** Keeps LLMs at **`0 MB` RAM** during app launch and idle Settings browsing, overlaps loading + system-prompt KV-cache pre-warming inside `onRecordingStartedAsync()` *while you speak* when `canKeepVozAndLlmCoResident(...)` allows, and automatically evicts idle LLMs after `5 minutes` while keeping `Voz` warm for `20 minutes`.
- **Per-Model Prompt, Token-Budget & Sampler Optimization (`GemmaPromptPreset.promptForModel`, `GemmaTextProcessor`):**
  - Tailored system instructions (especially the default **`Wispr Flow Auto-Edit`** preset), role framing, few-shot example density, reasoning-token caps, `SamplerConfig`, and `ModelInfo` capability detection across `COMPACT_0_6B`, `DIRECT_INSTRUCT_1_5B`, `BALANCED_1_7B`, and `FLAGSHIP_GEMMA_4` tiers, plus Qwen `<think>...</think>` / `<|im_end|>` output sanitization.
- **Intuitive AI Post-Processing Selector & Clean Storage UI (`SpeechRecognitionSettingsSection`, `OnboardingScreen`):**
  - Added a clean 5-model selector showing speed, download size, RAM impact, live status badges (**Loaded in RAM** / **Ready on Disk** / **Downloading**), model-aware **`Disable Model Thinking`** state, per-model optimized prompt preview, and streamlined status/storage lists.

## [2.7.2] - 2026-10-26

### Added & Improved
- **System-Prompt KV-Cache Pre-Warming for `Gemma 4 E2B` (`GemmaTextProcessor`, `SmartPipeline`, `FloatingBubbleService`):**
  - Pre-computes and caches a single-slot standby `Conversation` (`ConversationConfig.prefillPrefaceOnInit = true`) containing the ~500-token system prompt + few-shot examples while you speak (`onRecordingStartedAsync()` using non-blocking `pipelineMutex.tryLock()`), during engine warm-up, on settings changes, and asynchronously post-dictation when RAM headroom permits.
  - Decouples dynamic spoken language detection from the cached system prompt by passing resolved `Ear` language metadata via `<transcript lang="..." language="...">` on the user message, achieving near-100% KV-cache hits even on multilingual dictations while strictly closing any previous standby `Conversation` before allocating a new one.
- **Comprehensive End-to-End RAM Awareness & Anti-OOM Hardening (`SmartPipeline`, `GemmaTextProcessor`, `PunctuationRestorer`, `AudioRecordingController`, `StreamingDictationSession`, `FloatingBubbleService`, `OpenFlowApp`):**
  - **Co-Residency OOM Elimination (`canKeepVozAndGemmaCoResident`):** Prevents Android LMKD kills on 4–8 GB devices by safely unloading `Voz` (~1.3 GB) before dynamically loading `Gemma 4 E2B` (~1.9 GB)—and unloading `Gemma` before reloading `Voz`—whenever free physical RAM cannot safely hold both models simultaneously, while keeping both warm and co-resident on high-RAM flagships.
  - **Memory-Tiered Gemma KV Context Window (`GemmaMemoryMode`):** Automatically scales Gemma's KV-cache context window across `HIGH_HEADROOM` (`4,096` tokens), `MODERATE_HEADROOM` (`2,048` tokens — halving KV-cache RAM), and `LOW_MEMORY` (`1,536` tokens, MTP disabled, idle KV-cache disabled), and guarantees child `Conversation` teardown before parent native `Engine.close()`.
  - **Zero-Boxing `CompactTokenIdTable` in `Punct` (`PunctuationRestorer`):** Replaced `HashMap<String, Int>(335_000)` (~500,000 boxed `Integer` + `HashMap$Node` objects) with an open-addressed `Array<String?>` + primitive `IntArray` table and zero-allocation `getRange()` Viterbi substring lookups, saving ~12–16 MB of permanent JVM heap.
  - **Lazy Audio Chunk Slicing & In-Place Conditioning (`SmartPipeline`):** Replaced upfront full-recording chunk copies in `transcribe()` with lazy per-iteration `computeSmartChunkRanges` slicing, early buffer release before post-processing, and in-place speech conditioning (`conditionAudioWhenClearDisabled(..., inPlace = true)`) on freshly padded chunks.
  - **Live Recording & Streaming Backpressure (`AudioRecordingController`, `StreamingDictationSession`):** Added JVM free-heap headroom checks before growing `pcmBuffer`, automatic buffer compaction back to `15 s` once drained, live-poller backpressure (`MAX_IN_FLIGHT_LIVE_CHUNKS = 4`), and bounded failed-chunk retry retention (`MAX_FAILED_RETRY_SAMPLES = 45s`).
  - **Multi-Tier OS `onTrimMemory` Eviction (`OpenFlowApp`, `FloatingBubbleService`, `SmartPipeline`):** Immediately evicts Gemma's standby system-prompt KV cache (~150–250 MB) on `TRIM_MEMORY_RUNNING_MODERATE` / `TRIM_MEMORY_UI_HIDDEN`, evicts optional models on `TRIM_MEMORY_RUNNING_LOW` / `TRIM_MEMORY_BACKGROUND`, and unloads idle `Voz` under `TRIM_MEMORY_RUNNING_CRITICAL` when physical RAM is critically low.

## [2.7.1] - 2026-10-26

### Added & Improved
- **Optional `"Disable Model Thinking"` Toggle for Experimental `Gemma 4 E2B` (`ModelSettings`, `SpeechRecognitionSettingsSection`, `GemmaTextProcessor`, `SmartPipeline`):**
  - Added a **`Disable Model Thinking`** switch (**disabled / OFF by default**, `gemmaDisableThinking = false`) inside the Experimental **Gemma 4 E2B — AI Post-Processing** settings card.
  - **Default (`Disable Model Thinking` OFF):** Enables Gemma 4 E2B's native reasoning channel (`ThinkingConfig(enableThinking = true)` + `extraContext = mapOf("enable_thinking" to true)`) with NPU-compatible unconstrained decoding, an expanded `4,096`-token KV context window (with automatic per-backend `2,048`-token fallback), reasoning-aware output token headroom, and automatic single-turn non-thinking retry if a long reasoning trace exhausts the token cap—delivering maximum accuracy on complex backtracks, numbers, and structural edits.
  - **Fast Mode (`Disable Model Thinking` ON):** Skips Gemma 4's reasoning channel (`ThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)` + `extraContext = mapOf("enable_thinking" to false)`) so tokens stream directly into the cleaned transcript, significantly speeding up post-processing at the potential cost of reduced accuracy on complex edits.

## [2.7.0] - 2026-10-26

### Improved
- **Wispr Flow–Style On-Device Formatting & Auto-Editing Engine (`GemmaTextProcessor`, `GemmaPromptPreset`):**
  - Re-architected the `Gemma 4 E2B` formatting engine exclusively (keeping audio recording, chunking, `Voz`/`Ear`/`Punct`, floating bubble UI, and accessibility injection untouched) to match Wispr Flow's end-to-end auto-editing pipeline:
    - **Mid-Sentence Course-Correction & Backtrack Resolution:** Recognizes verbal repair cues (`"actually"`, `"wait"`, `"no wait"`, `"sorry"`, `"I mean"`, `"scratch that"`, `"make that"`, `"oder nein"`, `"nein warte"`, `"ich meine"`, `"besser gesagt"`) and discards both the retracted phrase and the repair cue while preserving genuine logical contrasts (`"not X, but Y"`).
    - **Context-Aware Disfluency Stripping:** Removes vocal hesitations (`"um"`, `"uh"`, `"er"`, `"ah"`, `"hmm"`, `"äh"`, `"ähm"`), stutters (`"the the"`, `"I I"`), false starts, and discourse fillers (`"like"`, `"you know"`, `"sort of"`) strictly when used as hesitation—never deleting literal verbs or comparisons (*"I really like this"*).
    - **Automatic Implicit & Explicit List Formatting:** Detects spoken enumerations (`"first... second... third..."`, `"one... two... three..."`, `"erstens... zweitens..."`, `"bullet point..."`) and formats them into clean vertical numbered (`1. `, `2. `) or bulleted (`- `) lists with a colon (`:`) on lead-in clauses while keeping casual inline triplets inline.
    - **App-Context Style Adaptation (`AppContextCategory`):** Reads the target focused app package (`Personal Messaging`, `Work Messaging`, `Email`, `Code & Dev`, `Notes & Docs`) to adapt layout automatically—relaxing chat messages in WhatsApp/Signal/Telegram, keeping Slack/Teams crisp with `@mentions`/`#channels`, formatting greeting/sign-off line breaks in Gmail/Outlook/ProtonMail, and preserving `camelCase`/`snake_case`/CLI syntax in Termux/GitHub.
    - **Privacy-Safe Cursor Continuation (`FlowFieldContext`, `applyCursorContinuationCasing`):** Inspects up to 140 characters before the cursor in non-password, non-hint input fields so mid-sentence continuations automatically lowercase ordinary leading words (while preserving `"I"`/`"I'm"`, acronyms like `"NPU"`, Custom Vocabulary terms, English days/months, and capitalized German nouns) and numbered/bulleted lists continue seamlessly from the preceding item (`#N` → `#(N+1)`).
    - **Hybrid Deterministic Pre-Pass (`preNormalizeSpokenConstructs`):** Deterministically normalizes unambiguous spoken email addresses (`"john dot doe at gmail dot com"` → `john.doe@gmail.com`, `"max punkt mustermann at firma punkt de"` → `max.mustermann@firma.de`) and article-guarded layout/dash commands (`"new paragraph"`, `"new line"`, `"em dash"`) without false positives on literal prose (`"wrote a new paragraph"`, `"new line of products"`, `"look at github dot com"`).
    - **Few-Shot Grounding, Multi-Segment Continuity & Anti-Refusal Guard:** Added compact language-matched few-shot examples, cross-segment continuity tails with echo stripping + list-aware segment joining for long dictations, and an unprompted AI assistant-refusal fallback guard in `sanitizeGemmaOutput`.

## [2.6.9] - 2026-10-26

### Improved
- **Smarter Default `Gemma 4 E2B` System Prompt — Numbers, Units & Structural Formatting (`GemmaPromptPreset`, `GemmaTextProcessor`):**
  - Upgraded the default **`Clean & Polish`** system prompt (and number-handling rules across all built-in presets) with explicit **Inverse Text Normalization (ITN)** and formatting directives:
    - **Numbers, Dates & Units:** Converts spoken numbers into natural written digits matching the transcript language's conventions (e.g., `'3.5'` / `'3,5'`, percentages `'25%'`, currencies `'$50'` / `'49,99 €'`, dates, clock times `'14:30'` / `'3:30 PM'`, version numbers `'2.6.9'`, ranges `'10–15'`, and technical/measurement units `'8 GB'`, `'500 ms'`, `'16 kHz'`, `'24 °C'`), while keeping small idiomatic number words spelled out (`'one of the'`, `'a couple of'`, `'ein paar'`).
    - **Acronyms & Symbols:** Properly capitalizes standard technical acronyms (`NPU`, `GPU`, `CPU`, `RAM`, `LLM`, `API`, `USB`, `OK`) and formats clearly dictated email addresses, URLs, and symbols.
    - **Spoken Formatting Cues & Paragraphs:** Repairs false mid-sentence pause periods, converts explicit spoken formatting cues (`'new line'` / `'neue Zeile'`, `'new paragraph'` / `'neuer Absatz'`) into real line/paragraph breaks, groups distinct topics into clean paragraphs, and refines multi-segment joining for long dictations (`\n` for bullet lists, `\n\n` for paragraph-structured passes).

## [2.6.8] - 2026-10-26

### Added
- **Experimental `Gemma 4 E2B` On-Device NPU AI Post-Processing (`GemmaTextProcessor`, `DesertAntModel.GEMMA_4_E2B`, `GemmaPromptPreset`, `ModelSettings`, `ModelDownloadManager`, `SmartPipeline`, `StreamingDictationSession`, `FloatingBubbleService`, `SpeechRecognitionSettingsSection`, `OnboardingScreen`):**
  - Integrated Google's real **`gemma-4-E2B-it`** (`litert-community/gemma-4-E2B-it-litert-lm`, `2,468 MB`, SHA-256 verified, **Experimental & OFF by default**) via **Google AI Edge `LiteRT-LM` (`litertlm-android:0.18.1`)** for 100% offline spoken filler removal (`"um"`, `"uh"`, `"ähm"`, `"like"`, stutters, spoken self-corrections), smart reformatting, and custom prompt transformations.
  - **NPU-First Hardware Cascade:** Bundles Qualcomm QNN (`litert-npu-runtime-qualcomm:2.3.0`), MediaTek NeuroPilot (`litert-npu-runtime-mediatek:2.3.0`), and Google Tensor (`litert-npu-runtime-google-tensor:2.3.0`) LiteRT compiler/dispatch runtimes and prioritizes `Backend.NPU(nativeLibraryDir)` / `Backend.GOOGLE_TENSOR()`, with automatic zero-crash fallback to `Backend.GPU()` + Multi-Token Prediction (`enableSpeculativeDecoding`) and `Backend.CPU(threads)` + MTP.
  - **Selectable System Prompt Presets + Custom System Prompt:** Added 5 curated system prompt presets (**`Clean & Polish`**, **`Strict Filler & Grammar Fix`**, **`Concise & Direct`**, **`Professional Message / Email`**, **`Bullet Points & Action Items`**) plus a **`Custom System Prompt`** mode with a multi-line prompt editor and one-tap **`Copy & Edit as Custom Prompt`** action in Settings.
  - **Zero-Latency Non-Thinking Mode & Anti-Hallucination Guardrails:** Explicitly disables Gemma 4's thinking channel (`ThinkingConfig(enableThinking = false, thinkingTokenBudget = 0)` + `extraContext = mapOf("enable_thinking" to false)`), wraps input transcripts in `<transcript>` delimiters, biases custom vocabulary spellings, locks spoken language (unless a Custom System Prompt requests translation), runs post-processing once over the complete stitched transcript in live-streaming sessions, preserves multi-line paragraphs/bullet lists during text injection, and dynamically stages model sessions on tighter-RAM devices to prevent OOMs.

## [2.6.7] - 2026-10-25

### Added
- **`Punct` — On-Device Neural Punctuation & Casing Restoration Model (`PunctuationRestorer`, `DesertAntModel.PUNCT`, `ModelSettings`, `ModelDownloadManager`, `OnboardingScreen`, `SpeechRecognitionSettingsSection`, `SmartPipeline`):**
  - Integrated the INT8 multilingual `XLMRobertaForTokenClassification` model (`onnx-community/punctuate-all-ONNX` / `kredor/punctuate-all`, `282 MB`, **disabled by default**) for post-stitching punctuation and casing restoration across European languages.
  - **0% Hallucination Guarantee:** Runs a single bidirectional encoder forward pass over the spoken words (`0` = none, `1` = `.`, `2` = `,`, `3` = `?`, `4` = `-`, `5` = `:`) to remove false mid-sentence periods across chunk boundaries, restore missing commas/question marks, and lowercase falsely capitalized continuation words while preserving German noun capitalization, `"I"`, acronyms, and custom vocabulary terms—without ever adding, deleting, or altering any spoken word.
  - **Streaming Unigram SentencePiece Tokenizer (`UnigramSentencePieceTokenizer`):** Parses `tokenizer.json` (`250,002` pieces) via a streaming UTF-8 reader and performs Viterbi maximum-likelihood subword segmentation with `▁` prefixing.
- **Full-Pipeline NPU Acceleration (`NpuHardwareManager`, `PunctuationRestorer`):**
  - Configured ONNX Runtime Android (`onnxruntime-android:1.20.0`) with **Qualcomm QNN HTP (`addQnn`)** and **Android NNAPI (`addNnapi(NNAPIFlags.USE_FP16)`)** execution providers plus **XNNPACK** fallback so `Punct` executes directly on the device NPU alongside `Voz` and `Ear`.

## [2.6.6] - 2026-10-22

### Removed
- **Removed Experimental `Voz` Quantization (`VozTfliteQuantizer`, `ModelSettings`, `SmartPipeline`, `OnboardingScreen`, `SpeechRecognitionSettingsSection`):**
  - Removed the `Voz` quantization selector (`FP16` / `INT8 Hybrid` / `INT8`) and `VozTfliteQuantizer`, keeping the native original `Voz` FP16 model weights for maximum transcription accuracy and native `DAL1` manifest integrity.

## [2.6.5] - 2026-10-22

### Added
- **Selectable `Voz` Model Quantization (`FP16`, `INT8 Hybrid`, `INT8`) (`VozTfliteQuantizer`, `ModelSettings`, `SmartPipeline`, `OnboardingScreen`, `SpeechRecognitionSettingsSection`):**
  - Added selectable weight quantization for the `Voz` Conformer-Transducer model in both Onboarding and Settings:
    - **`FP16 (Original — Best Accuracy)`:** `~1,187 MB` active disk • `~1,400 MB` peak RAM.
    - **`INT8 Hybrid (Recommended Low-RAM)`:** `~605 MB` active disk • `~800 MB` peak RAM (quantizes the 1.17 GB Conformer `encoder.tflite` to symmetric INT8 while keeping `decoder.tflite` and `joiner.tflite` in FP16).
    - **`INT8 (Smallest Footprint)`:** `~598 MB` active disk • `~760 MB` peak RAM (quantizes both `encoder.tflite` and `decoder.tflite` to INT8).
  - Implemented a streaming (< 2 MB heap) on-device TFLite FlatBuffer quantizer/dequantizer (`VozTfliteQuantizer`) that converts `FLOAT16` weight buffers to symmetric `INT8` (updating tensor `QuantizationParameters` scales in the FlatBuffer header) and restores exact `FP16` bit-for-bit offline without re-downloading.

### Removed
- **Removed `Clear` and `Uhm` Models (`app/build.gradle.kts`, `SmartPipeline`, `ModelSettings`, `ModelDownloadManager`, `OnboardingScreen`, `SpeechRecognitionSettingsSection`):**
  - Completely removed the `Clear` neural denoiser and `Uhm` acoustic filler classifier dependencies, JNI libraries (`libClearAndroid.so`), and UI toggles, streamlining the pipeline to `Voz` (required speech recognition) and `Ear` (optional language detection) with lightweight zero-RAM speech conditioning (`conditionAudioWhenClearDisabled`) and lexical hesitation stripping (`reconcileTranscript`).
  - Automatically cleans up any leftover `clear` or `uhm` model directories on disk to reclaim up to 70 MB of device storage.

### Fixed
- **Floating Bubble Visibility When On-Screen Keyboard Is Open (`TextInjectionAccessibilityService`, `FloatingBubbleService`):**
  - Fixed a critical bug where calling `window.recycle()` on cached `AccessibilityWindowInfo` instances returned by `AccessibilityService.getWindows()` invalidated Android's internal `AccessibilityCache` (`window.type = -1`, `bounds = (0,0,0,0)`), causing `TYPE_INPUT_METHOD` keyboard detection to fail permanently after the first check.
  - Removed the `window.root` (`imeRoot.isVisibleToUser`) requirement on `TYPE_INPUT_METHOD` windows (which returned `null` or `false` on Android 14/15 Gboard & Samsung Keyboard when `flagIncludeNotImportantViews` was active), added Android 11+ (`API 30+`) `WindowManager.currentWindowMetrics.windowInsets.isVisible(WindowInsets.Type.ime())` fallback detection, and restored `TextInjectionAccessibilityService.refreshNow()` inside `FloatingBubbleService`'s 200 ms screen-on heartbeat so the bubble reliably appears whenever a keyboard is open.

## [2.6.4] - 2026-10-22

### Improved & Fixed
- **NPU & Native Runtime Stability (`NpuHardwareManager`, `SmartPipeline`):**
  - **Qualcomm Hexagon HTP Sustained Performance & CDSP Recovery (`NpuHardwareManager`):** Configured `QNN_HTP_PERF_MODE=sustained_high_performance` (replacing `"burst"`), `QNN_HTP_ENABLE_PDR=1` (Process Domain Restart recovery), `FASTRPC_PERF_KERNEL=1`, and persistent compiled-graph cache directories (`LITERT_CACHE_DIR`, `TFLITE_CACHE_DIR`, `OPENCL_CACHE_DIR`) so back-to-back live chunks do not trigger Hexagon HTP thermal/voltage throttling, CDSP FastRPC watchdog resets, or repeated graph recompilation.
  - **Pre-Compiled SoC Detection Regex (`NpuHardwareManager`):** Pre-compiled `QUALCOMM_SOC_REGEX` once as a constant (including Snapdragon 8 Elite `pakala`/`canoe`) instead of recompiling a `Regex` on every classification call.
  - **Idempotent Native Env Var Application & Rate-Limited FFI GC (`SmartPipeline`):** `applyHardwareAcceleratorSettingsLocked` now skips redundant `Os.setenv` calls when `(accelerator, lowMemoryPressure)` has not changed, and `ensureMemoryHeadroomForFfiLocked` rate-limits non-critical `System.gc()` + `System.runFinalization()` calls across sequential `Clear` windows and live chunks to eliminate stop-the-world GC pauses during dictation.
  - **Native Session Fault Recovery & Coroutine Cancellation Safety (`SmartPipeline`):** Re-throws `CancellationException` in `runClearStageLocked`, `resolveLanguageLocked`, and warm-up stages so cancelled coroutines never trigger unnecessary native session teardowns, and resets `Uhm` (`closeUhmLocked()`) if `uhmInstance.detect` throws a native error so subsequent chunks recover cleanly.
  - **Zero-Boxed-Allocation Speech Conditioning (`conditionAudioWhenClearDisabled`) & Cached Model Directory Checks (`DesertAntModelStorage`):** Replaced boxed `List<Float>` allocations in `conditionAudioWhenClearDisabled` with primitive `FloatArray` operations and added an in-memory directory timestamp cache in `isModelDirectoryComplete` to avoid redundant per-chunk disk `stat()` syscalls.

## [2.6.3] - 2026-10-22

### Fixed & Improved
- **Eliminated End-of-Dictation & End-of-Chunk Word Cutoffs (`AudioRecordingController`, `AudioChunking`, `SmartPipeline`, `StreamingDictationSession`):**
  - **Post-Stop Hardware Tail Capture (`AudioRecordingController`):** Added a `180 ms` post-stop tail grace window (`POST_STOP_TAIL_GRACE_MS = 180L`), finer `40 ms` (`640`-sample) capture reads, and a non-blocking `AudioRecord.READ_NON_BLOCKING` hardware buffer drain before stopping `AudioRecord` so the final syllable or consonant still in flight when tapping Stop is never cut off.
  - **Stop-Closure & Plosive-Release Bridging (`AudioChunking.buildSilenceMask`):** Words ending in stop consonants (`/p/`, `/t/`, `/k/`, `/b/`, `/d/`, `/g/`) have a `40–100 ms` (`2–5` frame) silent vocal-tract occlusion followed by a `20–40 ms` (`1–2` frame) plosive release burst or short unstressed syllable. Short bursts within `100 ms` (`5` frames) of a confirmed speech run are now bridged across the stop closure into the word rather than suppressed as clicks, and trailing speech hangover is extended to `100 ms` (`5` frames at `0.45x` threshold).
  - **Conformer-Transducer Lookahead Runway (`SmartPipeline.prepareChunkForInference`):** Expanded leading silence runway to `320 ms` (`5,120` samples = 4 Conformer frames), trailing silence runway to **`640 ms` (`10,240` samples = 8 Conformer frames)**, and minimum chunk length to `1.60 s` (`25,600` samples = 20 Conformer frames) so `Voz`'s Token-and-Duration Transducer (TDT / RNN-T) always has full right-context lookahead to flush the final word of every chunk and short tail.
  - **Sensitive Final Tail Retention (`AudioChunking.hasAnyTailSpeech`, `StreamingDictationSession.finish`):** Preserves any post-pause tail containing even a single soft `60 ms` (`3`-frame) spoken word (`"it"`, `"on"`, `"ok"`) while still skipping pure dead air and isolated button-tap clicks.
- **Default Configuration Optimization When `Clear` & `Uhm` Are Disabled (`SmartPipeline`):**
  - **Lightweight Speech Conditioner (`conditionAudioWhenClearDisabled`):** Whenever the `Clear` neural enhancer is disabled (the default configuration), applies fast (< 0.4 ms), zero-RAM DC-offset removal and 400 ms windowed speech-envelope leveling (boosting quiet sentence-final words up to `3.0x` with soft-knee limiting at `0.85f` while keeping silence at unity gain) so prosodic volume drop-off at the end of a sentence or chunk never causes words to fade out.
  - **Direct Detokenized Text Preservation (`reconcileTranscript`):** When `Uhm` filler removal is disabled, preserves `Voz`'s full detokenized `transcription.text` directly (while still stripping unambiguous hesitation noises `"uh"`, `"uhm"`, `"äh"`, `"ähm"`, `"hm"`, `"hmm"`) so boundary words omitted from `transcription.words` timestamp alignment are never lost.
- **Settings UI (`DictationChunkingSettingsSection`, `MainActivity`):**
  - Hid the `"Detect language once per dictation (faster)"` checkbox whenever `Ear` (spoken language identification) is deactivated.

## [2.6.2] - 2026-10-22

### Improved
- **Seamless Cross-Chunk Transcript Stitching (`stitchChunkTranscripts` in `SmartPipeline`, `StreamingDictationSession`):**
  - Reconciles synthetic periods (`.`) and mid-sentence capitalization that `Voz` inserts when a single spoken sentence is split across multiple live or offline chunks.
  - Repairs dangling non-terminal chunk endings (articles, prepositions, conjunctions, and degree adverbs such as `"the."`, `"to."`, `"that."`, `"and."`, `"der."`, `"die."`, `"weil."`) and reconnects coordinating, subordinating, and relative clause continuations (`and`, `or`, `because`, `which`, `but`, `that`, `und`, `weil`, `dass`, `aber`, etc.) while preserving German noun capitalization and genuine multi-sentence boundaries.
  - Deduplicates 1- and 2-word stutters/overlaps across chunk boundaries.
- **Hesitation & Filler Cleanup (`reconcileTranscript`, `normalizeTranscriptText`):**
  - Automatically removes unambiguous vocal hesitation tokens (`"uh"`, `"uhm"`, `"erm"`, `"äh"`, `"ähm"`, `"hm"`, `"hmm"`) and cleans up filler-induced commas on preceding function words (`"so that, uh, the"` -> `"so that the"`), even when the optional `Uhm` model is disabled.
- **Acoustic Boundary Protection (`AudioChunking`, `AudioRecordingController`, `SmartPipeline`):**
  - Added dual-threshold hysteresis speech hangover in `buildSilenceMask` so soft word-initial consonants and word-final fricative/nasal tails (`s`, `t`, `f`, `k`, `n`, `m`) are never classified as silence or clipped by a split.
  - Added both-sided silence cushioning on live cuts (`240 ms` trailing silence on the outgoing chunk and `200 ms` leading silence retained inside the pause for the next chunk without duplicating any speech samples), plus `prepareChunkForInference` (`200 ms` silence runway and `10 ms` linear edge tapers) to eliminate STFT window boundary clicks.
  - Skips post-pause silent or button-tap-only tail buffers in `StreamingDictationSession.finish()` (`hasUsableSpeech`), eliminating stop-tap hallucinations and post-stop delay.
- **Tuned Default Chunking Settings (`DictationChunkSettings`):**
  - Updated default pause to **650 ms** (with fine 50 ms slider steps) and minimum live chunk length to **5 s** so brief mid-clause hesitations stay inside a single phrase window.

## [2.6.1] - 2026-10-22

### Added
- **Enable audio chunking option (`DictationChunkSettings`, Settings):** new master switch, **on by default**. When off, dictations are processed in one piece and live transcription is unavailable; audio is only split past a 60 s safety ceiling (or when memory is very low) so the native models are never fed multi-minute inputs.
- **Smart pause (adaptive pause length):** the longer a live chunk has been growing without a clear pause, the shorter a gap has to be to count as a cut point (down to half the configured pause at 75% of the maximum length). Natural gaps are now used before a hard forced cut mid-phrase. Can be turned off.

### Improved
- **Better chunking (`AudioChunking`):** clicks, taps and lip smacks (< 60 ms loud bursts surrounded by silence) no longer split a pause into two runs that are each too short to qualify; real short words still do.
- **Tuned defaults:** pause 600 ms -> **500 ms** (phrase ends are typically 400-800 ms, gaps between words almost always < 300 ms) and minimum live chunk 4 s -> **3 s** (enough context for accuracy, starts transcribing earlier). Users who never changed these two sliders are migrated automatically; customised values are kept.

## [2.6.0] - 2026-10-22

### Added
- **Transcribe while still recording (`StreamingDictationSession`, `AudioChunking`, `AudioRecordingController`):** a live pause detector watches the microphone buffer; as soon as a pause is detected the finished chunk is cut out of the recording buffer and sent to the pipeline right away. After you stop, only the final chunk is left to process, so long dictations feel almost instant. Chunks are transcribed strictly in order by a single worker, finished audio is removed from the live buffer (no extra RAM, and recordings are no longer capped by the 5-minute buffer), language identification runs once per dictation, and a chunk that fails is retried once after the tail instead of being lost.
- **Dictation Chunking settings (`DictationChunkingSettings`, Settings screen):** toggle live transcription, pause length (0.25-2 s), minimum live chunk length (2-15 s), maximum chunk length (8-30 s, also used by offline auto-chunking), silence level, and "detect language once per dictation". Takes effect on the next dictation, with a reset-to-defaults button.

### Improved
- **Better auto-chunking (`splitAudioIntoSmartChunks`):** cuts now use an adaptive noise-floor silence threshold, prefer the longest real pause (latest of the comparably long ones for bigger chunks) and cut at the centre of the pause; previously the first quietest 80 ms window was used, which on digital silence always cut at the start of the pause. Falls back to the quietest window only when no pause exists.
- Wake lock for a dictation raised from 3 to 10 minutes to match long live dictations.

## [2.5.9] - 2026-10-22

### Fixed
- **Audio capture busy-loop (`AudioRecordingController`):** `AudioRecord.read()` error codes (`ERROR_DEAD_OBJECT`, `ERROR_INVALID_OPERATION`, ...) were ignored, so a lost microphone (e.g. taken over by another app) made the capture coroutine spin a CPU core at 100% until the user stopped dictation. The loop now logs the error and exits cleanly.
- **Cancelled dictation triggered full model teardown (`SmartPipeline`):** `CancellationException` was swallowed by the broad `catch (Throwable)` around `Voz.transcribe`, which caused the expensive "shed all native sessions, GC and reload Voz" recovery path on a plain cancel. Cancellation is now always rethrown (Voz inference, Voz warm-up, Uhm stage).
- **Orphan trailing audio chunk (`splitAudioIntoSmartChunks`):** Recordings slightly longer than the chunk limit could end with a sub-second tail (a few hundred samples) that was fed to `Clear`/`Voz` and produced empty or hallucinated text. Splits now always leave a tail of at least 0.5 s.
- **Dictated text left in the clipboard (`TextInjectionAccessibilityService`):** When the previous clipboard could not be read (Android 10+ background restriction), the pasted dictation stayed in the clipboard afterwards. It is now cleared after a successful paste, and the temporary clip is flagged sensitive on Android 13+ so it is hidden from clipboard previews.

### Improved
- **Lower idle CPU / battery use:** the bubble heartbeat now runs every 200 ms only while the screen is on (1 s while off) and no longer re-enumerates accessibility windows on the main thread; the accessibility keyboard poller backs off to 1 s while the display is off and tracks the screen state itself.
- **Fewer allocations per dictation:** custom-vocabulary regexes are compiled once and cached, and post-processing regexes in `FloatingBubbleService` are hoisted into constants.

## [2.5.8] - 2026-10-20

### Changed
- **Hide Notification Icon from Top Status Bar (`FloatingBubbleService`):** Migrated the foreground service notification channel to `NotificationManager.IMPORTANCE_MIN` (`NotificationCompat.PRIORITY_MIN`, `setSilent(true)`) and deleted the legacy `IMPORTANCE_LOW` channel so the microphone notification icon no longer clutters the top status bar while keeping the service notification active in the notification shade.

## [2.5.7] - 2026-10-20

### Changed
- **Material Design 3 Microphone Icon (`ic_notification`, `ic_launcher`, `AndroidManifest.xml`):** Updated both the notification icon and the adaptive app launcher icon (including Android 13+ Material You monochrome themed icon support) to the Material Design 3 rounded microphone (`Icons.Rounded.Mic`).

## [2.5.6] - 2026-10-20

### Changed
- **Minimal Foreground Service Notification (`FloatingBubbleService`):** Simplified the ongoing status-bar notification to display only `"OpenFlow Service Active"` as the title with no subtitle/body text.

## [2.5.5] - 2026-10-20

### Fixed
- **Floating Bubble Re-Appearance After Screen Off / Screen On (`FloatingBubbleService`, `TextInjectionAccessibilityService`, `BubbleOverlayComponent`):**
  - Moved the authoritative floating bubble visibility & `WindowManager.LayoutParams` (`alpha`, `FLAG_NOT_TOUCHABLE`) controller out of `@Composable LaunchedEffect` (which depends on `Choreographer` VSYNC frames and skipped `true -> false -> true` state transitions across `Display.STATE_OFF`) and directly into `FloatingBubbleService.serviceScope` (`Dispatchers.Main` via `Looper.getMainLooper()`) with a `200 ms` main-thread heartbeat and staggered wake-up refreshes.
  - Fixed a lock-state race condition where `KeyguardManager.isKeyguardLocked` remained `true` during `ACTION_SCREEN_ON` / `ACTION_USER_PRESENT` keyguard exit animations (or when keyguard was occluded), preventing `TextInjectionAccessibilityService` and `FloatingBubbleService` from detecting the on-screen keyboard after waking the screen.
  - Ensured `BubbleOverlayComponent` renders at `alpha = 1.0f` immediately on the first visible frame so interrupted `Choreographer` animation frames during display sleep can never leave the bubble transparent.

## [2.5.4] - 2026-10-20

### Fixed
- **Screen-Off & Lockscreen Floating Bubble Persistence Bug (`FloatingBubbleService`, `TextInjectionAccessibilityService`):**
  - Registered a real-time screen-state `BroadcastReceiver` (`ACTION_SCREEN_OFF`, `ACTION_SCREEN_ON`, `ACTION_USER_PRESENT`) and `PowerManager.isInteractive` / `KeyguardManager.isKeyguardLocked` checks in both `FloatingBubbleService` and `TextInjectionAccessibilityService`.
  - When the screen turns off or the lockscreen engages, the floating bubble surface is now hidden synchronously with `0 ms` delay (bypassing Compose `Choreographer` VSYNC, which stops ticking when the display powers off) and any active recording is cleanly stopped.
- **Notification Dismissal & Task Removal Disappearance Bug (`FloatingBubbleService`, `AndroidManifest.xml`):**
  - Added a `deleteIntent` (`ACTION_RESTORE_NOTIFICATION`) and a 4-second `NotificationManager.activeNotifications` + `composeView.isAttachedToWindow` self-healing watchdog so swiping away the ongoing foreground notification on Android 13–15 immediately restores the notification and keeps the floating bubble alive.
  - Set `android:stopWithTask="false"` and implemented `onTaskRemoved` recovery so swiping OpenFlow away from Recent Apps does not kill the floating bubble.

### Added
- **Auto-Start on Phone Boot & Automatic Crash Recovery (`BootAndRestartReceiver`, `OpenFlowApp`, `FloatingBubbleService`, `TextInjectionAccessibilityService`, `MainActivity`):**
  - Added `BootAndRestartReceiver` (`BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED`, `QUICKBOOT_POWERON`, `MY_PACKAGE_REPLACED`) with Direct Boot storage support and Android 14/15 `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` boot fallback so the floating bubble starts automatically when the phone boots.
  - Added multi-layered automatic crash recovery via `OpenFlowApp`'s `UncaughtExceptionHandler` (`AlarmManager` wakeup with a 3-in-60s crash-loop guard), `FloatingBubbleService.onDestroy()` self-healing, and an `AccessibilityService` watchdog (`TextInjectionAccessibilityService`), plus a new **"Auto-start on phone boot & auto-restart after crash"** toggle in Settings.

## [2.5.3] - 2026-10-20

### Removed
- **Removed Experimental Gemma 3 270M SLM Formatting Engine:** Reverted the experimental Stage 5 SLM post-processing engine and restored the clean 4-model Desert Ant Labs audio pipeline (`Voz`, `Ear`, `Clear`, `Uhm`) with native `Voz` punctuation, capitalization, and custom vocabulary biasing.

## [2.4.1] - 2026-10-19

### Fixed
- **Audio Recording Startup & Resource Leak Hardening (`AudioRecordingController`, `FloatingBubbleService`):**
  - Fixed a native `AudioRecord` and 960 KB PCM buffer leak when `AudioRecord` fails to initialize or enter `RECORDSTATE_RECORDING` (e.g., when another app holds an exclusive microphone lock).
  - `AudioRecordingController.startRecording()` now returns a `Boolean` status so `FloatingBubbleService` immediately resets the bubble from `RECORDING` to `IDLE`, clears `FLAG_KEEP_SCREEN_ON`, releases the `WakeLock`, and notifies the user instead of leaving the bubble stuck in a recording state.
- **Custom Vocabulary Punctuation Boundary & Replacement Escaping Bug (`SmartPipeline`):**
  - Fixed `applyCustomVocabulary` failing to match custom vocabulary terms that start or end with non-word characters (such as `C++` or `.NET`) due to `\b` word-boundary assertions, and escaped replacement strings via `Regex.escapeReplacement`.
- **Single-Window `Clear` Slice NaN & Truncation Guard (`SmartPipeline`):**
  - Hardened `enhanceAudioInSingleWindowSlices` to fall back to the corresponding original raw PCM sample (instead of repeating the last sample or propagating `NaN`/`Infinite` GPU shader glitches) if a slice is shorter than expected or contains non-finite floats.
- **Low-Memory Native Device ID Fallback (`NpuHardwareManager`):**
  - Fixed `NpuHardwareManager.resolveNativeDeviceId` so `lowMemoryPressure = true` reliably resolves to `"cpu"` regardless of the requested accelerator mode.
- **Disappear Delay Range Alignment (`FloatingBubbleService`):**
  - Aligned the `disappearDelayMs` clamp range (`0L..5_000L`) in `FloatingBubbleService` with the slider in `MainActivity`.

### Changed / Optimized
- **Zero-Allocation Single-Edit Distance & Pre-Compiled Regexes (`SmartPipeline`):**
  - Replaced the $O(N \times M)$ `IntArray`-allocating `levenshteinDistance` in `biasWordWithCustomVocabulary` with an $O(N)$ zero-allocation `isSingleEditDistanceIgnoreCase` check, and pre-compiled all text-normalization `Regex` instances in `normalizeTranscriptText`.
- **Single-Pass Filler Span Merging (`Uhm`):**
  - Optimized `mergeFillerFrames` to iterate `FrameClassification` lists in a single pass without allocating an intermediate filtered list.
- **Bounded Log Tail Reading & Newline-Aligned Log Truncation (`DebugLogManager`):**
  - Optimized `readTailText` to seek and read only the tail bytes via `RandomAccessFile` instead of loading entire multi-hundred-KB log files into JVM heap memory, aligned `trimLogFileInPlace` to newline boundaries so multi-byte UTF-8 sequences are never split mid-character, and cached `SimpleDateFormat` in a `ThreadLocal`.
- **Eliminated Redundant Pipeline Reloads on UI Settings Changes (`FloatingBubbleService`):**
  - Stopped `ACTION_REFRESH_SETTINGS` from triggering a redundant `smartPipeline.reloadSettings(...)` pass when only bubble UI preferences (size, haptic feedback, disappear delay) are adjusted.

## [2.4.0] - 2026-10-19

### Fixed
- **`Clear` Noise Suppression Native Crash (`SIGSEGV` / `libLiteRt.so` / OpenCL) on Snapdragon 8 Elite & Adreno GPUs (`SmartPipeline`, `NpuHardwareManager`):**
  - **Single-Window Sequential `Clear.enhance` Execution (`enhanceAudioInSingleWindowSlices`):** Native `libClearAndroid.so` (`clear-studio.tflite`) uses a `200`-frame (`2.00s`) STFT window and spawns 2 concurrent Swift `TaskGroup` threads (`ParallelRuns.run` across `session0` and `session1`) whenever audio exceeds `200` frames (`> 1.97s`), triggering concurrent `eglMakeCurrent` + `LiteRtRunCompiledModel` OpenCL calls that crash with `SIGSEGV (status=11)` when `Voz` also holds an OpenCL context. Feeding `Clear.enhance` in sequential `<= 1.90s` (`30,400` sample) windows with a smooth `20 ms` (`320` sample) linear crossfade guarantees `numWindows == 1` on every native invocation so `Clear` runs strictly sequentially on a single worker thread (`DAL_RUN_DEPTH=1`).
  - **Fixed False-Positive `isNativeHeapHigh` Memory Pressure on 64-Bit OpenCL/QNN Virtual Address Mappings (`MemoryPressureReport`):** On Qualcomm Snapdragon 8 Elite (`SM8750` / Samsung Galaxy S25 `SM-S931B`), OpenCL/QNN maps ~4.6 GB of virtual GPU/DSP address space into `Debug.getNativeHeapAllocatedSize()` even when actual RSS is ~1.8 GB and >2 GB of physical RAM is free. Excluded `isNativeHeapHigh` from `isAnyMemoryTight` so `Clear` is pre-loaded and warmed up in RAM (`4/4 models ready`) instead of tearing down `Ear`/`Clear` `LiteRtEnvironment` / `EGLContext` sessions mid-pipeline.
  - **Deduplicated `reloadSettings` Calls (`SmartPipeline`):** Prevented redundant back-to-back `reloadSettings` runs when `SharedPreferences` listeners and UI toggles fire simultaneously.

## [2.3.9] - 2026-10-19

### Added
- **Qualcomm Hexagon & Universal Mobile NPU Hardware Support (`NpuHardwareManager`, `SmartPipeline`, `SpeechRecognitionSettingsSection`):**
  - Added SoC and vendor NPU detection and native runtime dispatch configuration (`LITERT_DISPATCH_LIBRARY_DIR`, `ADSP_LIBRARY_PATH`, `CDSP_LIBRARY_PATH`, `QNN_HTP_PERF_MODE`, `DAL_LITERT_THREADS`, `NNAPI_ALLOW_FP16`, etc.) across:
    - **Qualcomm Hexagon NPU** (QNN HTP / FastRPC CDSP across Hexagon V79 / Snapdragon 8 Elite, V75 / 8 Gen 3, V73 / 8 Gen 2, V69 / 8+ Gen 1, V68 / 888, V66 / 865, and Snapdragon 7-series)
    - **MediaTek NeuroPilot APU** (Dimensity 9400 / 9300 / 9200 / 9000 / 8300 / 8200, `libneuron_adapter.so`, `libapusys.so`)
    - **Google Tensor TPU** (Tensor G1–G5, DarwiNN / EdgeTPU runtime)
    - **Samsung Exynos NPU** (Exynos 2500 / 2400 / 2200 / 2100, ENN / EDEN runtime)
    - **HiSilicon Kirin NPU** (`libhiai.so`), **Rockchip RKNN** (`librknnrt.so`), and **Android NNAPI** (`libneuralnetworks.so`)
  - Exposed live detected NPU hardware profile telemetry (`NPU Hardware`) in the Speech Recognition Settings summary card.

### Fixed
- **Core Speech Engine Anti-OOM Stability & Dynamic Model Staging (`SmartPipeline`, `AudioRecordingController`, `Uhm`):**
  - **Prevented 3× Audio Upsampling in `Clear`:** Explicitly configured `ai.desertant.clear.Options(sampleRate = 16000.0, mastering = Mastering.BYPASS)` so `Clear` never defaults to `48000.0 Hz` and triples downstream JNI/FFI and Conformer tensor allocations.
  - **JVM + Native + System RAM Pressure Tracking (`MemoryPressureReport`):** Monitors ART JVM heap headroom (`jvmFreeHeadroomMb`), native heap (`Debug.getNativeHeapAllocatedSize()`), and OS `ActivityManager.MemoryInfo` simultaneously, preventing `java.lang.OutOfMemoryError` during `FfiWriter.floats()` serialization even on devices with 8–16 GB of physical RAM.
  - **Silence-Aware Smart Audio Chunking (`splitAudioIntoSmartChunks`):** Automatically segments long dictations at natural 80 ms speech pauses (`<= 20s` normal, `<= 14s` under tight memory) so Conformer attention tensors and JNI buffers stay bounded regardless of dictation length.
  - **Dynamic On-Demand Stage Loading & Automatic Low-Memory Retry:** Dynamically loads and releases auxiliary models (`Ear`, `Clear`) between pipeline stages when multiple models are active or memory is tight, and automatically sheds auxiliary sessions, switches to low-memory runtime flags, and splits >10s chunks on retry if `Voz` encounters a native driver error.
  - **Zero-Fragmentation Audio Recording Buffer (`AudioRecordingController`):** Replaced `MutableList<FloatArray>` chunk lists with a single contiguous primitive `FloatArray` accumulator.

## [2.3.8] - 2026-10-19

### Added
- **Secret Developer Mode & Persistent OOM / Crash / Debug Logger (`DebugLogManager`, `DeveloperModeSection`, `MainActivity`, `OpenFlowApp`, `SmartPipeline`):**
  - Added a version subtitle (`Version 2.3.8`) directly under the **OpenFlow Settings** title. Tapping the version number **5 times fast** secretly unlocks **Developer Mode** (with countdown toast hints on taps 3 and 4).
  - **OOM & Native Crash Detection (`ApplicationExitInfo` + `UncaughtExceptionHandler`):** Inspects Android 11+ `ActivityManager.getHistoricalProcessExitReasons` on startup to capture silent OS Out-Of-Memory kills (`REASON_LOW_MEMORY` / LMKD), native `libLiteRt.so` / OpenCL crashes (`REASON_CRASH_NATIVE` SIGSEGV/SIGABRT), and ANRs alongside last recorded PSS/RSS memory usage, plus uncaught JVM exceptions and `OutOfMemoryError` traces with live heap snapshots.
  - **Persistent Rolling Debug & Memory Telemetry (`debug_log.txt` & `crash_log.txt`):** Logs JVM heap, native heap (`Debug.getNativeHeapAllocatedSize()`), and system available RAM (`ActivityManager.MemoryInfo`) before/after model loads, inference stages (`Clear`, `Ear`, `Uhm`, `Voz`), and `onTrimMemory` callbacks directly to disk so logs survive sudden OOM process termination.
  - **Developer Mode Panel (`DeveloperModeSection`):** Provides live auto-refreshing heap/RAM telemetry, a toggle to enable/pause disk debug logging, filter chips (`All Logs`, `Crash & OOM Only`, `Debug & Memory Only`), an in-app scrollable monospace log viewer, **Copy Logs**, **Share**, **Log RAM Now**, **Clear Logs**, and **Hide Dev Mode** controls.

## [2.3.7] - 2026-10-19

### Fixed
- **Adaptive Status Bar & System Bar Icon Appearance (`Theme`, `MainActivity`):**
  - Updated status bar and navigation bar appearance logic (`WindowCompat.getInsetsController` with `isAppearanceLightStatusBars = !darkTheme` and `enableEdgeToEdge` with `SystemBarStyle.auto`) so status bar icons automatically switch between dark icons in light mode and light icons in dark mode.

## [2.3.6] - 2026-10-19

### Fixed
- **System Inset & Safe Drawing Padding (`MainActivity`, `OnboardingScreen`):**
  - Applied `Modifier.safeDrawingPadding()` (`WindowInsets.safeDrawing`) to the UI containers in `MainActivity` and `OnboardingScreen` so content respects status bar, navigation bar, display cutout, and IME insets on Android edge-to-edge displays.

## [2.3.5] - 2026-10-18

### Fixed
- **Accurate Storage & RAM Consumption Figures (`ModelSettings`, `OnboardingScreen`, `SpeechRecognitionSettingsSection`, `README.md`):**
  - Updated `DesertAntModel` storage sizes (`sizeMb` and `expectedBytes`) to match the exact on-disk LiteRT v4.0.0 model artifacts: **`Voz` (`1,187 MB` / `1,244,258,225 B`)**, **`Ear` (`10 MB` / `10,738,698 B`)**, **`Clear` (`47 MB` / `49,285,108 B`)**, and **`Uhm` (`23 MB` / `23,919,709 B`)** — yielding `1,197 MB` for the default `Voz + Ear` configuration and `1,267 MB` with all 4 models enabled.
  - Updated `estimatedPeakRamMb` across all 8 model combinations (`1,400 MB` for `Voz` only, `1,450 MB` for default `Voz + Ear`, up to `1,680 MB` with all 4 models enabled) to reflect actual loaded LiteRT model weights and runtime buffers.

## [2.3.4] - 2026-10-18

### Fixed
- **Centered Checkmark Fade-In & Content Alignment During Bubble Morphing (`BubbleOverlayComponent`, `FloatingBubbleService`):**
  - Removed the nested `SizeTransform` on `AnimatedContent` and set `contentAlignment = Alignment.Center` + `Modifier.fillMaxSize()` so `AnimatedContent` no longer lags behind the outer `Surface` width animation and pulls the completion checkmark (`Icons.Rounded.Check`) to the left while shrinking into a circle.
  - Replaced scale/size transitions inside `AnimatedContent` with a centered crossfade (`fadeIn` / `fadeOut` with `SizeTransform = null`) and preserved `processingProgress` until returning to `IDLE` so the green checkmark fades in directly in the center of the bubble.
- **GitHub `README.md` Formatting & Installation Guide:**
  - Cleaned up `README.md` formatting for GitHub (removed raw LaTeX math tags, added direct APK installation instructions linking to GitHub Releases alongside source build instructions, and updated floating bubble documentation).

## [2.3.3] - 2026-10-18

### Changed
- **Green Success Confirmation & Exact-Fit Stage Pill Width (`BubbleOverlayComponent`):**
  - Restored the dedicated Material Green (`#00C853`) bubble surface with a crisp white checkmark icon for `OverlayBubbleState.SUCCESS` instead of Material You `tertiaryContainer` (which could render pink depending on wallpaper palette).
  - Replaced estimated character-count width calculation with exact `rememberTextMeasurer()` pixel measurement (`measuredTextWidthDp + 45.dp`) so the expanding pill during `Ear`, `Clear`, `Uhm`, and `Voz` stages is only as wide as the spinner and text require with snug `12.dp` horizontal padding.

## [2.3.2] - 2026-10-18

### Changed
- **Minimalistic Google Material Design 3 Floating Bubble (`BubbleOverlayComponent`):**
  - Removed outlines/borders, glossy inner gradients, corner dots, and container pulsing during dictation for a clean, flat Google Material 3 aesthetic.
  - Kept the tonal Material 3 color palette (`primaryContainer`, `errorContainer`, `secondaryContainer`, `tertiaryContainer`) and dynamic spring-expanding pill that adapts its width to display the full active pipeline stage text (`Denoising...`, `Detecting Lang...`, `Filtering Fillers...`, `Transcribing...`) without truncation.
  - Simplified the recording equalizer to a steady 3-bar voice indicator that reacts strictly to real microphone voice amplitude (`rms`) alongside a clean `Stop` icon.

## [2.3.1] - 2026-10-18

### Added
- **Configurable Bubble Disappear Delay (`0.0s` – `5.0s`):**
  - Added a **Bubble Disappear Delay** slider in **Floating Bubble Settings** (`KEY_BUBBLE_DISAPPEAR_DELAY_MS`, default `0.5s` / `500 ms`, adjustable from `Instant (0.0s)` to `5.0s` in `0.25s` increments) controlling how long the floating bubble remains on screen after the keyboard closes.

### Fixed
- **Strict On-Screen Keyboard (`TYPE_INPUT_METHOD` & `WindowInsets.Type.ime()`) Visibility Enforcement:**
  - Removed the false-positive hardware keyboard fallback (`Configuration.keyboard`) and `else -> true` Accessibility Service bypass that previously caused the bubble to stay visible when no keyboard was open.
  - Required a visible `TYPE_INPUT_METHOD` root hierarchy (`imeRoot.isVisibleToUser && imeRoot.childCount > 0`) or active `WindowInsetsCompat.Type.ime()` inset, bumped the preference key to `show_only_on_inputs_v3` (default `true`), and set `WindowManager.LayoutParams.alpha = 0f` + `FLAG_NOT_TOUCHABLE` after the exit animation so `SurfaceFlinger` never leaves a frozen surface frame on screen when the keyboard closes.

## [2.3.0] - 2026-10-18

### Added
- **Material Design 3 Floating Bubble with Expressive Spring UI Physics (`BubbleOverlayComponent` & `Theme`):**
  - Redesigned the floating overlay bubble around Material Design 3 semantic color roles (`primaryContainer`/`onPrimaryContainer`, `errorContainer`/`onErrorContainer`/`error`, `secondaryContainer`/`onSecondaryContainer`, `tertiaryContainer`/`onTertiaryContainer`) with Material You dynamic color support and a custom M3 Indigo/Teal fallback palette.
  - Added M3 Expressive shape morphing from a `32%` squircle FAB in `IDLE` into a `50%` Stadium Pill during `RECORDING` and `PROCESSING`, driven by `Spring.DampingRatioLowBouncy` physics.
  - Added interactive touch-press squish (`0.90×`), drag-lift (`1.08×` scale + `12.dp` elevation), voice-reactive breathing pulse, `AnimatedVisibility` spring entrance/exit transitions, and a 4-bar spring-driven audio equalizer with a filled M3 stop button badge.

### Changed
- **Default Model Selection (`Voz` + `Ear` Only):**
  - Updated `ModelSettings` defaults so only **`Voz`** (required speech recognition) and **`Ear`** (auto language detection) are enabled by default (`359 MB` download, `~650 MB` peak RAM), while **`Clear`** and **`Uhm`** remain available as optional toggles.
- **On-Screen Keyboard (`TYPE_INPUT_METHOD`) Visibility Detection for Bubble Auto-Show/Hide:**
  - Updated `TextInjectionAccessibilityService` and `accessibility_service_config.xml` (`typeWindowsChanged`) to detect on-screen soft keyboard (`AccessibilityWindowInfo.TYPE_INPUT_METHOD`) visibility across all apps (native `EditText`, Jetpack Compose, Chrome/WebViews, Flutter) alongside hardware keyboard input focus, and automatically toggle `FLAG_NOT_TOUCHABLE` when the bubble is hidden.

## [2.2.0] - 2026-10-18

### Added
- **Hardware Acceleration Selector (`Auto`, `NPU`, `GPU`, `CPU`):**
  - Added `HardwareAccelerator` configuration in Settings allowing users to choose between `Auto (NPU / GPU / CPU)`, `NPU / AI Accelerator`, `GPU (OpenCL)`, and `CPU (Multi-Thread XNNPACK)` with automatic `DAL_LITERT_THREADS` thread-pool tuning and live active-delegate reporting.
- **Live Model Load Status & Performance Telemetry:**
  - Exposed real-time `PipelineStatus` (`StateFlow`) tracking overall pipeline phase (`Models Loaded & Ready`, `Loading Models...`, `Warming Up Accelerator...`, `Transcribing...`) and per-model RAM states (`Loaded in RAM`, `Loading...`, `Running Inference`, `Standby (On Disk)`, `Not Downloaded`, `Disabled`) across Settings, the Floating Bubble badge, and the Foreground Service notification.
  - Added transcription latency and real-time speedup telemetry (`Last dictation: X ms for Ys audio (Z× real-time)`) and a manual **Load & Warm Up Models in RAM** action button.
- **Streaming 1 MB SHA-256 Verification & `.openflow_verified` Stamps:**
  - `ModelDownloadManager` now streams SHA-256 verification on `Dispatchers.IO` with a 1 MB buffer, live percentage progress (`Verifying 0%..100%`), dynamic queue appending when enabling multiple optional models, and bounded integrity retries (`MAX_INTEGRITY_RETRIES = 3`).
  - Persisted `.openflow_verified` stamps (`size:mtime:sha256`) allow already-verified artifacts to be skipped in O(1) time without re-hashing the 1.2 GB `encoder.tflite` on subsequent checks or resumed sessions.

### Fixed
- **Multi-Model Loading & Native Memory Crashes (`Clear` + `Ear` + `Uhm` + `Voz`):**
  - Eliminated native 1.2 GB `POSIXFileSystem.read` + pure-Swift `SoftwareSHA256` memory spikes and UI freezes by passing explicit verified revision directories (`DesertAntModelStorage.modelRevisionDir`) directly to `Voz(context, directory)`, `Ear(context, directory)`, `Clear(context, directory)`, and `Uhm(context, directory)`, routing through `ModelDistribution.load(from: directory)` instead of `ModelStore`.
  - Replaced JNI `Voz(context).isDownloaded()` calls in `DesertAntModelStorage.isModelDownloaded()` with an O(1) non-JNI file size, `.part` absence, and `.openflow_verified` stamp check.
  - Changed `SmartPipeline.transcribe()` to execute all 4 native LiteRT stages (`Clear` $\rightarrow$ `Ear` $\rightarrow$ `Uhm` $\rightarrow$ `Voz`) strictly sequentially under `pipelineMutex` and keep `Clear` warm in RAM across dictations (avoiding mid-pipeline `eglTerminate` on the shared `EGLDisplay`), preventing concurrent OpenCL / `libLiteRt.so` driver race crashes.
  - Enabled `android:largeHeap="true"` and extended warm model retention in RAM to 30 minutes.
- **Inference Latency Optimization:**
  - Added background LiteRT session pre-warming (`initializeAsync(warmUp = true)`) on app launch and service start so the first dictation runs without lazy graph compilation lag.
  - Added `trimLeadingAndTrailingSilence()` to strip dead air before running `Clear`, `Ear`, `Uhm`, and `Voz`, and bounded `Ear` language identification to a 5.5-second window (`windows = 2`).
- **Floating Bubble & Background Service Stability:**
  - Configured `FloatingBubbleService` with `microphone|specialUse` foreground service types and immediate `startForeground()` in `onCreate()` with Android 14+ `SecurityException` fallback so the service starts reliably even when launched before microphone focus is active.
  - Fixed the `stopService()` + `startForegroundService()` race condition in `MainActivity` by refreshing the running service in-place via `ACTION_REFRESH_SETTINGS`, and removed `smartPipeline.shutdown()` from `FloatingBubbleService.onDestroy()`.
  - Changed the default of "Only show bubble when a text field is focused" (`show_only_on_inputs_v2`) to `false`, ensured the bubble never hides when `TextInjectionAccessibilityService` is disconnected, and added a 2-second focus grace period plus multi-window `TYPE_APPLICATION` focus search so tapping the overlay never hides the bubble or loses the target input field.
  - Added screen-bounds clamping (`coerceIn(0, maxX/maxY)`) and `NaN` drag guards so the bubble can never be dragged off-screen, and acquired a partial `WakeLock` during recording and transcription.

## [2.1.0] - 2026-10-18

### Added
- **Desert Ant Labs 4-Stage On-Device Audio AI Pipeline (`SmartPipeline`):**
  - **Stage 1 (`Clear` v4.0.0, `clear-studio` profile, 24 MB):** Optional neural speech enhancement and room-noise suppression operating directly on in-memory 16 kHz mono PCM samples.
  - **Stage 2 (`Ear` v4.0.0, 22 MB $\parallel$ `Uhm` v4.0.0, 24 MB):** Concurrent coroutine execution of spoken language identification (across 107 languages, routing to `Voz` when reliable and supported, or falling back to `ModelSettings.preferredLanguage`) and 20 ms acoustic filler frame classification (`uh`, `um`, `hmm`, `and`, `other`).
  - **Stage 3 (`Voz` v4.0.0, 337 MB):** Multilingual speech-to-text across 25 European languages powered by LiteRT 2.2.0 (with built-in GPU/OpenCL acceleration and automatic CPU XNNPACK fallback), word-level timestamps ($80\text{ ms}$ resolution), custom vocabulary biasing, and automatic single-retry recovery.
  - **Stage 4 (Temporal Filler Subtraction & Text Normalization):** Merges contiguous/near-contiguous non-zero filler frames separated by $\le 40\text{ ms}$, expands filler spans by $\tau = 80\text{ ms}$ boundary tolerance, removes `Voz` word tokens whose overlap ratio is $\ge 50\%$ of word duration, re-capitalizes sentence-initial words when leading fillers are stripped, and cleans up orphaned punctuation.
- **Resumable Background Model Download Manager (`ModelDownloadManager` & `ModelDownloadService`):**
  - Byte-exact HTTP Range (`Range: bytes=<offset>-`) resumable downloads into `.part` files using `RandomAccessFile`, preserving progress across manual pauses, connection drops, and app restarts.
  - Slow-internet resilience with 16 KB streaming buffers, generous socket timeouts (45s connect, 90s read), and up to 15 automatic exponential-backoff retries per stall (resetting whenever $\ge 64\text{ KB}$ of forward progress is made).
  - Live download telemetry in both Onboarding and Settings: 4-second rolling window download speed (`MB/s` or `KB/s`), estimated time remaining (`~Xm Ys left`), active file name, and `downloaded MB / total MB` counters with **Pause** and **Resume** controls.
  - Foreground service (`ModelDownloadService`, `dataSync`) with partial `WakeLock` and live status-bar progress notification so downloads continue when switching apps or locking the screen.
- **Thread-Safe Lifecycle & Memory Management:**
  - Single coroutine `Mutex` serializing `initialize()`, `transcribe()`, `reloadSettings()`, `evictOptionalModels()`, and `shutdown()`.
  - Warm-session retention with a 180-second inactivity timer and `ComponentCallbacks2.onTrimMemory(TRIM_MEMORY_RUNNING_LOW)` callback to evict optional models (`Clear`, `Ear`, `Uhm`) while keeping `Voz` resident.
- **First-Launch Onboarding Flow (`OnboardingScreen`):**
  - Pre-download model customization (`Voz` required; `Ear`, `Clear`, `Uhm` optional and enabled by default) with dynamic download size and peak RAM estimates.
  - Sequential download queue on `Dispatchers.IO` with SHA-256 and `isDownloaded()` post-download integrity verification, and automatic bypass on subsequent launches.
- **Speech Recognition Settings & Storage Management (`SpeechRecognitionSettingsSection`):**
  - Resource Summary Card displaying active disk footprint (`337 MB`–`407 MB`), estimated peak RAM (`~550 MB`–`~850 MB`), and downloaded model count (`X / 4`).
  - Per-model toggles with resumable background download progress when enabling uncached optional models.
  - Always-visible Manual / Fallback Language selector chips across all 25 `Voz.supportedLanguages`.
  - Custom Vocabulary chip editor persisted in `SharedPreferences`.
  - Storage management controls to delete individual or all inactive optional models from disk.

### Changed
- **Unified English UI & Documentation:**
  - Standardized all application screens, notifications, permission prompts, toast messages, accessibility service descriptions, and documentation in English.
- **License Migration (`GPL-3.0` $\rightarrow$ `Apache-2.0`):**
  - Migrated the OpenFlow repository license from `GPL-3.0` to `Apache-2.0` across `LICENSE`, `README.md`, `app/build.gradle.kts`, and source headers to ensure legal compatibility with the **Desert Ant Labs Source-Available License v1.0** (`https://license.desertant.com/1.0`).
  - **Commercial Threshold Notice:** Under the Desert Ant Labs Source-Available License v1.0, each model (`Voz`, `Ear`, `Clear`, `Uhm`) is free for personal, academic, and commercial use up to **100,000 Monthly Active Users / Devices (MAU/MAD)** per model, per platform. Commercial deployments exceeding 100,000 MAU/MAD on Android require a separate commercial license from Desert Ant Labs.

### Removed
- Purged legacy speech recognition binaries, `.aar` archives, bundled model assets, legacy speech engine wrapper, and `setup_project.sh`, producing a slim ~73 MB `arm64-v8a` release APK with in-app model delivery.
