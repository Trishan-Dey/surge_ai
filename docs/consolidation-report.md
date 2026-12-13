# Surge.AI — Jarvis consolidation final report

Date: 2026-12-06
Scope: integration of the `Jarvis-master/` (Flutter/Dart) assistant into the
Surge.AI Android app (`android/`, Kotlin/Compose), under a single Surge.AI
identity. The Next.js project at the repository root is unrelated to this
consolidation and is unchanged by it.

## 1. Identity and naming

- Product name: **Surge.AI** (`android/app/src/main/res/values/strings.xml`
  `app_name` = `Surge.AI`; application id `com.aistudio.surgeai.xwvtrq`).
- All integrated Kotlin sources use the `com.example.*` package and `Surge*`
  class names (`SurgeApplication`, `SurgeViewModel`, `SurgeVoice`, `SurgeVoiceSession`,
  `SurgeTtsEngine`, `SurgeControlEngine`, `SurgeAccessibilityService`,
  `SurgeSyncScheduler`, `SurgeLogoComponents`, `SurgeIntelligenceSheet`).
- No runtime code retains a "Jarvis" user-facing name. Remaining "Jarvis"
  references are historical provenance comments only (agent/wake/voice
  provenance) and a dictionary entry (`lexicon_us_en.txt`), none of which are
  user-facing or functional dependencies.

## 2. Jarvis functionality now native in Surge.AI

Voice and wake
- Discrete voice phase state machine (`SurgeVoicePhase`: idle/listening/thinking/
  speaking) in `voice/SurgeVoiceSession.kt`.
- Wake-word extraction from STT hypotheses, including the "phrase + command"
  shape, and common STT variants: `SurgeWakeExtractor`.
- Affirmative/negative confirmation parsing: `SurgeVoiceConfirmation`
  (`isAffirmative` / `isNegative`).
- Proactive confirmation window + follow-up continuous-listening window after a
  reply: `SurgeVoiceSession.wake()` / `standDown()` / `followUpWindow()`.
- ChatScreen now surfaces continuous-listening mode with a Stop control wired to
  `SurgeViewModel.cancelVoiceListening()` (which also stands down the session).
- Five Microsoft Edge neural voice ids carried over verbatim: `en-GB-RyanNeural`
  (default), `en-GB-ThomasNeural`, `en-US-GuyNeural`,
  `en-US-ChristopherNeural`, `en-IE-EmilyNeural` — exposed as `SurgeVoice`
  entries `RYAN`/`THOMAS`/`GUY`/`CHRISTOPHER`/`EMILY` in `voice/SurgeVoice.kt`.
- Edge TTS isolated behind `voice/neural/{EdgeTtsClient,EdgeProtocol,
  EdgeNeuralTtsEngine,NeuralAudioCache,NeuralAudioPlayer}.kt`.
- On-device TTS: Kokoro-82M ONNX engine (`voice/KokoroTtsEngine.kt`) with
  pure-Kotlin G2P and platform Android TTS fallback, unified by
  `voice/SurgeTtsEngine.kt` and `voice/VoiceManager.kt`.
- "Hey Surge" wake-word detector implemented natively in Kotlin + ONNX Runtime
  1.20.0 (no third-party pretrained wake model): `wake/*` (detector, bundle,
  coordinator, relay, service, smoother, contract, front-end DSP/features).
- Wake model contract + sha256 verification: `android/docs/wake-model-contract.md`,
  `android/docs/wake-validation.md`, `wake/WakeContract.kt`.

Agent and control
- Agent orchestration: `agent/{AgentOrchestrator,AgentEnvironment,AgentStep,
  RiskPolicy,ToolRegistry,SkillMemory,RoomSkillStore}.kt`.
- Device control: `control/{SurgeControlEngine,SurgeAccessibilityService,
  ActionValidator,AndroidAction,IntentClassifier,ScreenContext}.kt`.
- Device tools: `device/{AndroidDeviceTools,DeviceTools,DevicePermissionBridge}.kt`.

Memory, data, and utilities in Surge form
- Conversational memory: `memory/MemoryRetriever.kt`.
- Local AI / model management: `localai/{LocalLlmProvider,LocalModelManager}.kt`.
- Creative generation: `creative/*`.
- Math typesetting: `math/MathTypesetter.kt`.
- Account/auth/cloud sync: `account/*` (incl. `SupabaseAuthProvider`,
  `SyncManager`, `MergeEngine`, `SurgeSyncScheduler`).
- Security: `security/{PinHasher,PinLockoutPolicy,BiometricAuthHelper}.kt`.

## 3. Reorganized / renamed sources

- Jarvis Flutter services (`Jarvis-master/lib/services/*.dart`) were **not**
  copied verbatim. Only surviving voice/wake/agent/control concepts were
  reimplemented in Kotlin and renamed to `Surge*`.
- `SurgeVoiceSession`/`SurgeWakeExtractor`/`SurgeVoiceConfirmation`/
  `SurgeVoicePhase` sit on top of the existing `VoiceManager` + wake path
  rather than replacing it.
- Wake training pipeline lives under `android/tools/wake/train/`, aligned to
  the on-device contract.
- Documentation under `android/docs/` (`wake-model-contract.md`,
  `wake-validation.md`, `consolidation-report.md`).

## 4. Removed

- `Jarvis-master/` source tree deleted from the workspace after confirming all
  required functionality and assets were migrated natively (no remaining code
  references to its paths; its themed images were not used by Surge).
- No Flutter/Dart dependencies or Jarvis packages remain in the Gradle build.
- No duplicate wake detectors or TTS clients remain; single implementations in
  `wake/` and `voice/`.
- `ChatScreen.kt` voice-session UI wiring restored and completed (continuous-
  listening indicator) after the earlier corrupted-copy repair; underlying
  `SurgeViewModel` integration retained.

## 5. Machine-verified checks (this machine)

Environment: Windows, JDK = `C:\Program Files\Android\Android Studio1\jbr`,
Gradle `--offline --no-daemon`, working dir `android/`.

- `./gradlew :app:compileDebugKotlin --no-daemon --offline`
  → BUILD SUCCESSFUL.
- `./gradlew :app:testDebugUnitTest --no-daemon --offline` (all 39 unit-test
  files) → BUILD SUCCESSFUL.
- `./gradlew :app:assembleDebug --no-daemon --offline`
  → BUILD SUCCESSFUL.
- `./gradlew :app:lintDebug --no-daemon --offline`
  → BUILD SUCCESSFUL (one `MissingPermission` finding resolved via
  `@SuppressLint` with permission verified in `availability()`).

Targeted suites included and green: `com.example.wake.*`, `com.example.voice.*`,
`com.example.agent.*`, `com.example.control.*` (plus creative, data, math,
memory, security, account, ui).

Wake asset verification:
- `assets/wake/hey_surge.onnx` present.
- `assets/wake/wake.json` present; sha256
  `7d620cba40ab0f9f1ea7283e40ff9a340ceff3bc899a2f12f346e81a0c502afe`.

## 6. Still requires physical device or external credentials

- Stage 2D wake validation (recall, FAPH, latency, CPU, memory, battery, noise
  robustness) defined but **unmeasured**: requires real "Hey Surge" recordings
  and a Motorola Edge 70 (or arm64-v8a Android 14+ device). No numbers
  fabricated; see `android/docs/wake-validation.md`.
- The committed `hey_surge.onnx` is a **smoke-test model** (synthetic data,
  val_acc 0.708). Must be replaced with a real multi-speaker model before
  release.
- No on-device / emulator end-to-end run of microphone, TTS, or wake triggering
  was performed in this session.
- External credentials not exercised: `GEMINI_API_KEY`, Supabase (auth/cloud),
  Edge TTS network path, image/video generation backends.
- No device-level functionality is claimed as verified here; only host-side
  compile, unit tests, lint, and APK assembly were verified.

## 7. Known limitations to report alongside results

- `WakeWordService` uses `START_NOT_STICKY`: no boot autostart, no restart after
  process death.
- Background detection holds the microphone foreground slot continuously.
- Smoke-test wake model must not be benchmarked as a real wake word.
- OpenWakeWord pretrained files are intentionally not used (non-commercial
  licence).
- Kokoro model files (`assets/tts/model.onnx`, voice `.bin`) are optional; the
  app falls back to platform Android TTS when absent.
