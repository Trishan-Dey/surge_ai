# Surge.AI → JARVIS-Class Assistant
## Phase 0 Audit & Implementation Plan

Status: **Audit complete, no production code modified.**
Baseline build: `:app:compileDebugKotlin` being verified with JDK 25 (`Android Studio1\jbr`) + Gradle 9.4.1.

---

## 1. Executive Summary

Surge.AI is already a complete, production-shaped Android assistant: five cloud
providers with streaming and failover, a Surge Account/sync stack, Room-backed
chat history and memory, twelve theme packs, document analysis, image generation,
notifications, PIN lock, and a local Kokoro ONNX TTS pipeline with Android TTS
fallback.

What it does **not** have is the JARVIS layer:

| Missing capability | Current Surge state |
|---|---|
| Edge Neural TTS (Ryan/Thomas/Guy/Christopher/Emily) | No Edge client; only local Kokoro + platform TTS |
| Wake word | Manual `RecognizerIntent` only |
| Agentic intent → plan → act → verify loop | Single-shot chat; a dormant canned device classifier |
| Validated tool registry / multi-step workflows | None |
| Device control | `DeviceControlService` written but unreferenced and undeclared |
| Risk-based confirmations | Only `TypeText` has a confirm flag |
| Task/profile/skill memory | Long-term memory only |
| Proactive opt-in behaviour | Notification preferences only |
| Voice Studio | Simple voice/speed/pitch/volume settings |
| JARVIS HUD / reactor / voice-state visuals | Existing logo/glow components, no reactive HUD |

The plan below adds that layer **beside** the existing architecture. No provider,
account, database, theme, or chat path is rewritten.

---

## 2. Verified Baseline (source facts)

### 2.1 App identity and toolchain
- Namespace `com.example`; applicationId `com.aistudio.surgeai.xwvtrq`
- `minSdk 24`, `compileSdk/targetSdk 36`, `versionName 1.00`
- AGP 9.2.1, Kotlin 2.2.10, Compose BOM, Room 2.7.0 + KSP, OkHttp 4.10.0,
  ONNX Runtime 1.20.0, PdfBox-Android, security-crypto, WorkManager
- Debug/release builds; release signing reads env/`.env`; **no hardcoded keys**
- JDK 25 (`C:\Program Files\Android\Android Studio1\jbr`) + Gradle 9.4.1
  confirmed usable by a sibling project; Gradle wrapper distribution is cached.

### 2.2 Feature inventory (existing, must be preserved)
- **AI**: Gemini, OpenAI, Claude, Groq, OpenRouter. Unified
  `generateContent` / `generateContentStream`, SSE parsing, provider error
  classification, automatic failover.
- **Account**: Supabase and local backends, auth providers, merge engine,
  cloud repository, sync scheduler, local data store.
- **Data**: Room DB v10 with real migrations — conversations, chat messages,
  settings, long-term memories, notes, saved responses, library files, sync ops.
- **UI**: Chat, Dashboard, Library, Document, Memories, Search, Settings,
  About You, Account, Diagnostics, Intelligence sheet, PIN lock.
- **Voice (current)**: `VoiceManager` → `SpeechBatcher` → Kokoro ONNX or Android
  TTS; streaming text→speech; interrupt/stop; manual mic; `VoiceCommands`
  (stop, read aloud, web search, image, clear chat, settings, cancel).
- **Device module (dormant)**: `DeviceAction` vocabulary, `ActionValidator`,
  `DeviceControlService` (AccessibilityService) — not in manifest, not wired.
- **Other**: web search setting, memory setting, image generation, document
  analysis, notifications, Easter eggs, system monitor.

### 2.3 Verified JARVIS reference assets
- `edge_tts_service.dart`: WSS client, Sec-MS-GEC v2 token, SSML, MP3 cache,
  streaming playback, stop.
- `voice_service.dart`: neural-vs-local voice selection, sanitisation,
  speak/stop, wake/continuous session hooks.
- `task_executor.dart` / `workflow_service.dart`: observe→think→act→verify,
  step history, recovery.
- `jarvis_service.dart` / `ai_service.dart`: intent routing.
- Memory services (conversational, skill, notes/knowledge).
- Android accessibility/speech method-channel bridge, HUD widgets.

Reference only. Flutter code is **not** copied; its protocols and state design
are re-expressed in Kotlin.

### 2.4 Verified Edge TTS protocol (working on this machine)
- Endpoint:
  `wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1`
- Query: `TrustedClientToken`, `ConnectionId`, `Sec-MS-GEC`, `Sec-MS-GEC-Version`
- `TrustedClientToken = 6A5AA1D4EAFF4E9FB37E23D68491D6F4`
- `Sec-MS-GEC-Version = 2-143.0.3650.75`
- Token: Windows ticks = `floor(utcUnix + 11644473600) / 300 * 300 * 1e7`;
  `CS64-SHA256` digest of `"<ticks><token>"` → `"<16 hex>-<64 hex>"`
- Output format: `audio-24khz-48kbitrate-mono-mp3`
- SSML voice form: `Microsoft Server Speech Text to Speech Voice (en-GB, RyanNeural)`
- Frames: text `Path:speech.config` → JSON audio config; `Path:ssml` → SSML;
  binary frames have a 2-byte big-endian header length + `Path:audio`; finish on
  `Path:turn.end`; retry on 403/clock-skew.

**Evidence**: `edge-tts` 7.4.2 generated MP3s for all five required voices
(`en-GB-RyanNeural`, `en-GB-ThomasNeural`, `en-US-GuyNeural`,
`en-US-ChristopherNeural`, `en-IE-EmilyNeural`).

---

## 3. Architecture Map

### 3.1 Current Surge (unchanged)

```
MainActivity
  └─ SurgeViewModel ──────────────┐
       ├─ ApiService (5 providers, streaming/failover)
       ├─ Room (conversations, messages, memory, notes, library, sync)
       ├─ SettingsRepository (keys + encrypted secrets)
       ├─ AccountManager / SyncManager
       └─ VoiceManager
            ├─ SpeechBatcher
            ├─ KokoroTtsEngine (ONNX, offline)
            └─ AndroidTtsEngine (fallback)

Screens (Compose) ── Chat / Dashboard / Library / Document / Memories /
                     Search / Settings / Account / AboutYou / Diagnostics

devicecontrol/ (dormant): DeviceAction, ActionValidator,
                          DeviceControlService (AccessibilityService)
```

### 3.2 Target additions

```
com.example.agent
  IntentRouter        classify user turn → Chat | Command | Task | Device
  ToolRegistry        allow-listed tools, schemas, risk, capability checks
  Planner             LLM or deterministic plan → typed steps
  AgentExecutor       observe → think → act → verify loop
  Verifier            post-condition checks per tool
  RecoveryPolicy      retry / replan / ask / abort
  RiskPolicy          confirm thresholds; high-risk always explicit
  AgentSession        state machine: Idle/Running/Waiting/Verifying/Done/Cancelled
  AgentMemory         profile / conversation / task / skill / temporary

com.example.voice
  NeuralVoiceCatalog  5 required Edge IDs + local fallback profiles
  EdgeTtsProtocol     WSS URL, headers, frame parser
  SecMsGec            CS64-SHA256 v2 token
  SsmlBuilder         escaping + prosody/rate/pitch/volume
  EdgeTtsCache        keyed MP3 cache + eviction
  EdgeTtsEngine       SurgeTtsEngine implementation (streaming MP3)
  VoiceSession        barge-in, wake/continuous, audio focus

com.example.devicecontrol (activated)
  Extended action set, risk tiers, verification, consent screen,
  AccessibilityService declared + config XML
```

All new code sits behind interfaces. `VoiceManager` keeps its public API;
Edge becomes the preferred engine with Kokoro/Android fallback in order.

---

## 4. Feature Comparison

| Area | Surge | JARVIS reference | Target |
|---|---|---|---|
| LLM providers | 5, streaming, failover | Gemini-centric | Keep Surge, add capability layer |
| Voice output | Kokoro + Android | Edge Neural + local | Edge first, Kokoro/Android fallback |
| Required voices | No | Yes (via Edge IDs) | Exact 5 IDs + local profiles |
| Wake word | No | Yes | Opt-in wake word + manual mic |
| Interruptible speech | Stop only | Streaming + stop | Barge-in, streaming, stop |
| Intent routing | VoiceCommands regex | AI classifier | Layered: rules → LLM classifier |
| Planning | No | Task executor | Typed multi-step planner |
| Tool safety | Dormant validator | Tool registry | Allow-list + risk + verification |
| Device control | Dormant | Accessibility bridge | Consent-gated Accessibility |
| Memory | Long-term only | Multi-tier | Profile/conversation/task/skill/temp |
| Web research | Toggle + provider | Multiple services | Provider-backed research tool |
| Vision | Image gen | Vision perception | Opt-in image analysis |
| Productivity | Notes + library | Notes/todo/calendar/reminders | Notes/tasks/reminders (calendar opt-in) |
| Proactive | No | Yes | Opt-in, rate-limited |
| HUD/theme | 12 packs, logo/glow | Reactor/HUD | Reactive HUD on Surge themes |
| Account/sync | Full Surge stack | None | Preserve unchanged |

---

## 5. Reuse Report

### 5.1 Port faithfully (logic worth reproducing)
1. **Edge TTS protocol** — WSS URL/headers, Sec-MS-GEC v2, SSML, audio config,
   binary/text frame parsing, `turn.end`, retry/skew. Authority: working
   `edge-tts` 7.4.2 Python package, cross-checked against JARVIS Dart.
2. **Voice state machine** — idle/listening/transcribing/thinking/speaking/
   interrupted/error/cancelled; barge-in and settle guard. Surge already has
   most of this; extend rather than replace.
3. **Observe-think-act-verify loop** — step records, retry/replan/abort,
   post-condition verification.
4. **Intent taxonomy** — chat, command, multi-step task, device action,
   confirmation, cancellation.
5. **Tiered memory idea** — adapted onto Room; no new database engine.

### 5.2 Adapt (patterns, not code)
- Flutter services → Kotlin classes with coroutines/Flow.
- Method-channel accessibility bridge → native `AccessibilityService` +
  validated action executor.
- HUD widgets → Compose overlays driven by `VoiceState` / agent state.
- Settings screens → extend existing `SettingsScreen` surfaces, no new app shell.

### 5.3 Do not port (out of scope / gimmick / risk)
Air gestures, airspace radar, Code Black, smart home, finance, sports, email
triage, Telegram, commute traffic, optical solver, demand-ingestion services.
Vision and productivity are added only as opt-in tools. Floating overlay is
optional and disabled by default.

### 5.4 Explicitly preserved
Provider keys/models, Surge Account and sync, Room schema and migrations, all
themes and branding, chat history, document/library flows, PIN lock, notification
behaviour, existing voice settings keys.

---

## 6. Kotlin Adaptation List

### Phase 1 — Agent core (`com.example.agent`)
- `AgentIntent.kt` — sealed intent types + confidence/source.
- `Tool.kt` — `id`, `description`, JSON-schema params, `risk`, `requiresConfirmation`,
  `capabilities`, `suspend execute()`.
- `ToolRegistry.kt` — immutable allow-list; registration by capability; no eval,
  no generated code, no reflection.
- `RiskPolicy.kt` — LOW/MEDIUM/HIGH/CRITICAL; HIGH+ always explicit.
- `Planner.kt` — typed `Plan(steps, summary, risk)`; LLM JSON parsed defensively;
  deterministic fallback for known commands.
- `AgentExecutor.kt` — per-step execute → verify → record; cancellation via
  `Job`/`ensureActive`; timeout per step.
- `Verifier.kt` — tool-declared post-conditions + screen/result checks.
- `RecoveryPolicy.kt` — bounded retries, replan once, then ask user/abort.
- `AgentSession.kt` — `StateFlow` state for UI; audit trail in memory.
- `AgentMemory.kt` — profile/conversation/task/skill/temporary, Room-backed where
  appropriate; temporary in-memory only.
- Unit tests: registry rejection, risk escalation, plan validation, verification,
  cancellation, recovery bounds.

### Phase 2 — Edge Neural TTS (`com.example.voice`)
- `SecMsGec.kt` — pure token function + test vector.
- `EdgeTtsProtocol.kt` — URL, headers, SSML, frame parser.
- `EdgeTtsClient.kt` — OkHttp WebSocket, chunk flow, retry/skew, close codes.
- `EdgeTtsCache.kt` — hashed key (voice+rate+pitch+text), bounded LRU, atomic write.
- `EdgeTtsEngine.kt` — implements `SurgeTtsEngine`; streams MP3 via MediaPlayer/
  AudioTrack; pause/resume/stop.
- `NeuralVoiceCatalog.kt` — exact IDs + friendly names; local fallback mapping.
- `VoiceManager` — engine priority Edge → Kokoro → Android; preserve API and
  `VoiceState`; audio focus handling.
- `VoiceStudioScreen` (or Settings section) — voice cards, preview, speed/pitch,
  fallback indicator, cache controls.
- Tests: token vector, SSML escaping, frame parser, cache keys, engine fallback.

### Phase 3 — Device control
- Extend `DeviceAction`: open app, tap, type, scroll, swipe, back, home,
  recents, notifications, set volume/brightness, toggle Wi-Fi/Bluetooth
  (API-gated), read screen, wait, finish.
- Risk tiers: navigation/read = low; typing/volume = medium; sending/posting/
  deleting/calling/payments/settings changes = high (always confirm).
- `DeviceControlService`: real node lookup, bounds, action execution, screen
  context compression, post-action verification.
- Manifest service + `accessibility_service_config.xml`; explicit consent screen;
  service disabled by default.
- Tests: validator bounds, risk mapping, plan rejection, verification.

### Phase 4 — Memory, research, productivity
- Memory tiers + retrieval scoring; user-visible edit/delete.
- Web research tool using existing provider web-search path; cite sources.
- Notes/tasks/reminders tools on Room (new tables only via additive migration);
  calendar read/write opt-in via Intents/ContentResolver.
- Capability checks; graceful "not available on this device".

### Phase 5 — Wake word + proactive
- Opt-in wake-word service (foreground mic, notification, battery-aware).
- Streaming ASR → intent router → agent; barge-in.
- Proactive suggestions behind explicit opt-in, rate limits, quiet hours.

### Phase 6 — HUD, docs, hardening
- Reactive HUD: reactor orb, voice-state rings, agent step timeline,
  confirmation sheet, all on existing theme packs.
- Accessibility, RTL, reduced motion, battery/network handling.
- README, architecture doc, test report, release APK, install/config guide.

---

## 7. Security, Privacy, Permissions

- **No arbitrary code execution.** Tools are fixed, typed, allow-listed.
- **Risk-based confirmation.** HIGH/CRITICAL always explicit, even if the model
  asks otherwise; confirmation text states exactly what will happen.
- **Device control is opt-in** and off until the user enables Accessibility and
  grants consent; a persistent indicator is shown while active.
- **Secrets** stay in the existing encrypted store; no keys in source/logs.
- **Edge TTS** sends only the text being spoken to Microsoft; disclosed in
  settings; local Kokoro/Android remains available offline.
- **New permissions** added only when the corresponding feature is enabled:
  `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` (API 34+),
  `POST_NOTIFICATIONS` (already present), `SYSTEM_ALERT_WINDOW` (optional
  overlay, off by default), `BIND_ACCESSIBILITY_SERVICE` via service declaration.
- **Data minimisation**: vision/research/memory opt-in; temporary memory never
  persisted; audit log user-clearable.

---

## 8. Risks and Limitations

1. **Edge TTS is an unofficial endpoint.** Token/version can change; must be
   isolated behind `EdgeTtsEngine` with automatic Kokoro/Android fallback and a
   clear error state. No fake "success" on failure.
2. **WebSocket streaming playback on Android** is more complex than file
   playback. Mitigation: buffer complete MP3 frames per sentence, play with
   MediaPlayer/AudioTrack, prefetch next sentence.
3. **Accessibility coverage varies by OEM/app.** Verification is best-effort;
   high-risk steps require confirmation and report failure honestly.
4. **Wake word** is battery- and privacy-sensitive; default off, foreground
   service with visible notification.
5. **LLM plan quality** varies by provider. Mitigation: strict JSON schema,
   deterministic fallback, bounded steps, verifier, replan-once policy.
6. **No new dependencies unless necessary.** WebSocket via existing OkHttp;
   audio via platform APIs; JSON via existing parser.
7. **Build toolchain**: wrapper network check stalled earlier; direct cached
   Gradle 9.4.1 is used for verification. Release signing still requires the
   project's `.env`/keystore.

---

## 9. Phased Delivery Plan

| Phase | Scope | Acceptance gate |
|---|---|---|
| 0 | Audit + plan | This document; baseline compile verified |
| 1 | Agent core + tests | Registry/risk/plan/executor/verifier unit tests pass; chat unchanged |
| 2 | Edge Neural TTS + Voice Studio | 5 required voices produce audio on device/emulator; fallback works; cache works |
| 3 | Device control | Consent flow; validated actions; high-risk confirmation; verification |
| 4 | Memory/research/productivity | Tools usable from chat/voice; data user-visible and deletable |
| 5 | Wake word + proactive | Opt-in, foreground service, barge-in, cancellation |
| 6 | HUD + docs + APK | Buildable release, docs, limitations, install guide |

**First milestone (Phase 1)**
- Add `com.example.agent` with typed intent, immutable tool registry, risk
  policy, planner, executor, verifier, recovery, session state.
- Wire only a safe internal `Echo`/`Time`/`Memory` tool and a feature flag; no
  change to the existing chat response path.
- Unit tests prove: unknown tool rejected, high-risk requires confirmation,
  invalid plan rejected, verification failure triggers bounded recovery,
  cancellation stops mid-plan.

---

## 10. Immediate Next Steps

1. Record baseline `:app:compileDebugKotlin` result.
2. Implement Phase 1 package + tests.
3. Implement Phase 2 Edge TTS token/protocol first (pure, testable), then the
   WebSocket engine and `VoiceManager` integration.
4. Only then activate device control and the remaining tools.

No production code has been changed in Phase 0.
