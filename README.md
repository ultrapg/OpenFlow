# OpenFlow

Welcome to **OpenFlow**, an offline-capable, high-accuracy Speech-to-Text (STT) dictation app for Android with a system-wide floating bubble and automatic accessibility text injection.

## 🚀 Features

- **100% On-Device Audio AI Pipeline & Optional Remote Transcription Endpoints:** All audio inference runs locally on your smartphone via **LiteRT** with selectable **Hardware Acceleration (`Auto`, `NPU`, `GPU (OpenCL)`, or `CPU (XNNPACK)`)** and automatic SoC NPU configuration for **Qualcomm Hexagon NPU (QNN HTP / FastRPC CDSP V66–V79)**, **MediaTek NeuroPilot APU**, **Google Tensor TPU**, **Samsung Exynos ENN/EDEN**, **HiSilicon Kirin HiAI**, **Rockchip RKNN**, and **Android NNAPI**. Optionally, you can route **`Voz`** and/or **`Ear`** remotely to any **OpenAI-compatible `/audio/transcriptions` endpoint** (on the same endpoint or two separate endpoints) via the collapsible **Remote Voz & Ear** section in Settings.
- **Streamlined Audio & Text AI Ecosystem (`Voz` + `Ear` + optional `Punct` + `Gemma 4 E2B` + Cloud API):**
  - **`Voz` (1,187 MB local or Remote API — Enabled by Default):** High-accuracy multilingual transcription across 25 European languages with automatic punctuation, capitalization, word-level timestamps (`80 ms` resolution), and custom vocabulary biasing.
  - **`Ear` (10 MB local or Remote API — Enabled by Default):** Spoken language identification (107 languages) that automatically routes dictation across supported European languages or falls back to your preferred language.
  - **`Punct` (282 MB — Optional, Off by Default):** Non-generative INT8 `XLMRobertaForTokenClassification` neural punctuation & casing restorer (`onnx-community/punctuate-all-ONNX`) running on the NPU via QNN HTP / NNAPI (`USE_FP16`) / XNNPACK. Automatically bypassed & kept out of RAM whenever an AI Post-Processing LLM is active.
  - **Parakeet Ultra 0.6B (`moondream/parakeet-ultra` — Selectable via Top Engine Dropdown):** Multilingual (25 European languages) Parakeet TDT 0.6B with **8 selectable runtimes/quantizations**: **LiteRT** (**`NPU`** with precompiled AOT NPU binaries for Snapdragon 8 Gen 2 / 8 Gen 3 / 8 Elite / 8 Elite Gen 5, Dimensity 9400 / 9500, Tensor G5 on Android 17+, and Tensor G6, plus **`GPU/F16`** and **`LRT I8`**) and **ONNX Runtime** (**`W4A8`** 4-bit smallest `~384 MB` download, **`INT8`**, **`Q4F16`**, **`FP16`**, **`FP32`**); supports live chunking, Custom Vocabulary, optional `Punct`, and **Gemma 4 E2B / Cloud API / Instant Cleanup** formatting.
  - **Experimental Nemotron 3.5 Live Mode (`651 MB` — Selectable via Top Engine Dropdown):** CPU-only ONNX streaming ASR (`Nemotron 3.5 ASR Streaming 0.6B INT8`, configurable **`80ms` / `160ms` / `320ms` / `560ms` / `1120ms`** chunk windows sharing decoder/joiner/tokens, 40 locales with optional auto language detection); streams audio live while recording (or batch-decodes in pause-split chunks on Stop), keeps the recording pill compact by default (optional live bubble preview toggle), supports **Gemma 4 E2B / Cloud API / Instant Cleanup** formatting, and pastes the full accumulated transcript once when stopped.
  - **Selectable AI Post-Processing Backends (Local Offline `Gemma 4 E2B` or OpenAI-Compatible API — Works with `Voz + Ear`, `Parakeet Ultra` & `Nemotron 3.5 Live`, Off by Default):** Switching to `Local AI` never auto-downloads weights — pick **`Gemma 4 E2B`** (`2.41 GB` LiteRT-LM with explicit download trigger, `0 MB` in RAM until dictation, auto-unloading after idle timer), OR point OpenFlow at any **OpenAI-compatible `/chat/completions` API** (`OpenAI`, `OpenRouter`, `Groq`, `Gemini`, `Ollama / Local`, LM Studio, vLLM):
    - **`Gemma 4 E2B` (`2.41 GB`, Default LiteRT-LM Model):** Recommended pure-Transformer Apache-2.0 auto-editor with pinned SHA-256 verification, Adaptive Smart Thinking, dynamic KV cache, and NPU/GPU/CPU + MTP support.
  - **6-Pillar On-Device LLM Speed & Efficiency Engine:**
    - **Zero-LLM Fast Path (`< 1 ms` Clean Utterance Bypass):** Instantly completes already-clean concise utterances (`1–28` words) without waking the NPU/GPU or loading an unloaded LLM into RAM.
    - **Adaptive Smart Auto-Thinking:** Defaults **`Disable Model Thinking`** to **OFF** (with **Adaptive Smart Thinking** enabled) on **`Gemma 4 E2B`** so reasoning activates only on mid-sentence backtracks, spoken lists, and structural rewrites. An unspoken-content guard rejects generations that answer a dictated question or invent text and falls back to the deterministically normalized transcript.
    - **Live Streaming Chunk-by-Chunk LLM Overlap:** Cleans closed earlier chunks in the background *while you continue speaking* when RAM co-residency permits, leaving only the short tail chunk after you tap Stop.
    - **Compact Span-Patch Mode & Input-Grounded Sentence Sieve:** Emits minimal `lhs => rhs` / `NONE` span diffs on long prose (`3×–8×` fewer tokens) and preserves clean sentences verbatim (`0` tokens) in multi-sentence dictations while sending only dirty sentence spans to the LLM.
    - **LiteRT-LM KV & Greedy Decoding Tuning + Drop-In Task LoRA Support:** Right-sizes `maxNumTokens` (`1,536` / `2,048`), strips reasoning channel tokens from KV cache (`filterChannelContentFromKvCache`), uses pure greedy argmax decoding (`topK = 1, temp = 0.0`) on built-in presets, streams via `sendMessageAsync` with instant runaway/loop `cancelProcess()` early-abort, pre-warms system prompts (`prefillPrefaceOnInit`), and auto-detects optional `<modelId>.lora` / `adapter.lora` adapters for ~30-token zero-example prefill.
    - **Built-In On-Device LLM Speed Benchmark (Uncached vs Cached System Prompt):** Collapsible benchmark tool inside the collapsible *AI Post-Processing & Formatting* section (for any downloaded local model) with 5 everyday dictation examples, 2 complex multi-edit stress tests, custom text input, side-by-side Uncached vs KV-Cached tokens/sec & TTFT comparison, and live formatted output preview.
- **Configurable Auto-Unload Battery Saver, Parallel On-Tap Loading & Screen-Off Deep Sleep:**
  - **0 MB Standby, `t = 0 ms` Parallel On-Tap Load & Screen-Off Deep Sleep (`Immediately`, `1m`, `2m`, `5m` [default], `10m`, `15m`, `30m`, `Never`):** Keeps **all** models (`Voz`, `Ear`, `Punct`, and the selected `LiteRT-LM` LLM) unloaded at **`0 MB` in RAM** on startup, starts loading `Ear` + `Voz` at `t = 0 ms` in parallel with `AudioRecord` init when you tap the bubble (with lock-free preemption and `2.0s` deferred LLM overlap), unloads within **`45s`** when the display turns off for deep sleep, and unloads after your configured idle timer while interactive.
  - **Event-Driven 0%-CPU Screen-Off Background Services:** Both `FloatingBubbleService` and `TextInjectionAccessibilityService` suspend completely (`0` CPU wakeups) while the display is off, deduplicate `getWindows()` polling with an adaptive Main-Looper heartbeat while interactive, and hide the overlay via zero-cost `alpha = 0.0f` + `FLAG_NOT_TOUCHABLE` surface compositing skip.
  - **Zero Unnecessary Multi-Model RAM Loading:** Strictly enforces single-LLM residency, automatically bypasses `Punct` when an LLM is active, scales `Voz` + LLM co-residency thresholds per model size (`canKeepVozAndLlmCoResident`), scales KV context windows (`4,096` / `2,048` / `1,536` tokens), and accurately classifies Android's two-band OS `onTrimMemory` callbacks (`classifyTrimMemoryAction`).
  - **Boundary-Transparent Audio Chunking, `1.20 s` Valley Overlap & Word-Timestamp Alignment:** Keeps short dictations (`< 6–18 s`) in a single unchunked pass and splits long dictations at verified clause pauses (`650 ms` pause, `6.0s` min live chunk, `18.0s` max chunk, with early `300 ms` room noise calibration and rapid-cadence breath protection) or across smooth inter-word prosodic valleys with **`1.20 s` (`15` Conformer frames)** of bilateral speech overlap on non-stop speech. `ChunkTimestampAligner` projects `Voz`'s 80 ms word timestamps into 1-sample-exact global stream time to align lexical anchors, strip synthetic chunk-final periods via revisable tails, hold unclosed sentence groups for the LLM, and verify whole-dictation completeness without ever dropping or duplicating boundary words.
  - **Transcribe While Still Recording + Live Language Pre-Detection:** Peeks at the first `~1.2s` of live speech to pre-detect spoken language via `Ear` mid-sentence before the first pause, coalesces speech during cold `Voz` loads, and sends each finished chunk to `Voz` immediately while you keep speaking (overlapping closed sentence-group cleanup with `LiteRT-LM` or `Punct`). After you tap Stop, only the final tail remains, making even long multi-paragraph dictations finish nearly instantly.
  - **Live Model & NPU Telemetry:** Real-time indicators in Settings and on the Floating Bubble show detected NPU hardware, per-model RAM states (**Loaded in RAM**, **Loading**, **Running Inference**, **Standby**), last dictation latency, and real-time speedup (`× real-time`).
- **Built-In Developer Mode & Persistent Crash / OOM Logger:** Tap the version number (`Version 2.29.0`) under the Settings title **5 times fast** to unlock **Developer Mode** with live JVM/Native/System RAM gauges and persistent rolling `debug_log.txt` and `crash_log.txt` writers (including Android 11+ `ApplicationExitInfo` LMKD/native crash diagnostics).
- **Resumable Background Model Downloads, Instant Streaming SHA-256 & Granular Model Storage Manager:**
  - **Lightweight APK:** Speech and AI models are downloaded in-app on first launch (or when toggled on in Settings) with visual storage breakdown, one-tap unused model cleanup, optional 1-tap model removal, and per-variant switching/deletion for **Parakeet Ultra** quantizations and **Nemotron Streaming Chunk Windows**.
  - **Zero-Wait Streaming SHA-256 Verification:** SHA-256 digests are computed incrementally while chunks stream over HTTP and persisted in `.openflow_verified`, eliminating post-download freezes and native memory spikes.
  - **Background Execution & HTTP Range Resume:** Runs in a foreground service with a live status-bar progress notification, real-time speed/ETA telemetry, and `Range: bytes=<offset>-` support so downloads continue when switching apps and survive unstable connections.
- **Dictate Everywhere — Widget-Native Focused Text-Field Injection & Single-Copy Clipboard Backup:** Automatically injects transcribed text into the focused input field across native `EditText`, Material `TextInputLayout`, Jetpack Compose `TextField`/`BasicTextField`, and Chrome/WebView `<input>` & `contenteditable` editors using verified widget-native `ACTION_PASTE` first (with disguised placeholder/hint sanitization, smart back-to-back & mid-sentence spacing, URL/email spacing awareness, and sanitized `ACTION_SET_TEXT` fallback), while copying every transcript to the clipboard strictly once.
- **Minimalistic Material Design 3 Floating Pill & Chunked Progress:** Clean Google Material 3 tonal bubble & expandable pill that automatically appears when an input field focuses, smoothly spring-morphs with a 4-bar equalizer while recording, animates stage transitions (`Listening`, `Detecting language`, `Transcribing`, `Formatting`), shows a subtle compact chunk indicator (`11/13` counter + micro ring + hairline bar) on long multi-chunk recordings, confirms completion with a green pop checkmark, and hides after a configurable delay (`0.0s` – `5.0s`).

## 📦 Installation

### Download APK (Recommended)
Download the latest signed `openflow-release.apk` directly from [**GitHub Releases**](https://github.com/ultrapg/OpenFlow/releases/latest) (or from [`release/openflow-release.apk`](release/openflow-release.apk)) and install it on your Android device (`arm64-v8a`, Android 8.0+).

On first launch, OpenFlow enables **`Voz`** (speech recognition) and **`Ear`** (auto language detection) by default (`1,197 MB` total — or `0 MB` when configured with Cloud APIs), with **`Punct`** (`282 MB` neural punctuation & casing cleanup) and **`Gemma 4 E2B`** (`2.41 GB` LiteRT-LM local LLM) available as optional toggles.

### Build from Source
Clone the repository and build directly with Gradle or Android Studio—no manual model download scripts required:

```bash
# Build debug APK
./gradlew assembleDebug

# Build signed arm64-v8a release APK
./gradlew assembleRelease
```

## 🛠️ Built With
- **Powered by [Desert Ant Labs](https://desertant.com)** (`Voz`, `Ear` v4.0.0 on LiteRT)
- Android Jetpack Compose & Material Design 3
- Kotlin Coroutines & Room

## 📜 License & Attribution
- **OpenFlow Source Code:** Licensed under the **Apache License, Version 2.0** (`Apache-2.0`). See [`LICENSE`](LICENSE) for full terms.
- **Desert Ant Labs SDKs & Model Weights:** Provided under the [Desert Ant Labs Source-Available License v1.0](https://license.desertant.com/1.0). Free for personal, academic, and commercial products up to **100,000 Monthly Active Users / Devices (MAU/MAD)** per model, per platform (`Voz`, `Ear`). Commercial deployments exceeding 100K MAU/MAD require a commercial license from Desert Ant Labs.

---
Developed by [@ultrapg](https://github.com/ultrapg)
