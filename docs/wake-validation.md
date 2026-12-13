# Hey Surge — Stage 2D validation

This document defines how Stage 2D is measured. **No numbers are fabricated
here**: every metric below must be produced by running the procedure on real
recordings and a real device (target: Motorola Edge 70). Until that is done,
Stage 2D is *defined but unmeasured*.

## Preconditions

- A trained model replacing the smoke-test `assets/wake/hey_surge.onnx`, with
  real multi-speaker "Hey Surge" positives and hard negatives, shipped with a
  correct `wake.json` (sha256 verified by `WakeModelBundle`).
- A Motorola Edge 70 (or at minimum an arm64-v8a Android 14+ device) with the
  debug APK installed.
- A quiet room and a noise source (fan/traffic) for robustness runs.
- A reference recorder capturing the device microphone input at 16 kHz.

## Metrics

| Metric | Definition | Target (to be measured) |
|---|---|---|
| Recall | % of genuine "Hey Surge" utterances that fire within 1.5 s of phrase end | report |
| False accepts / hour (FAPH) | activations during 1 h of non-wake speech/TV/music | report |
| Latency | time from phrase end to `WakeRelay` publish (ms) | report p50/p95 |
| CPU | % CPU during continuous listening (on-device profiler) | report |
| Memory | RSS of the listening process (MB) | report |
| Battery | %/h drain during continuous listening (screen off) | report |
| Noise robustness | recall at 60 dB / 70 dB ambient, SNR sweep | report |

## Procedure

1. **Model gate.** Confirm `WakeModelBundle.lookup()` returns `Found` and
   `OnnxWakeWordDetector.availability()` returns `Ready` on the device.
   Confirm sha256 matches (already enforced in `WakeModelBundle`).
2. **Recall set.** Record >= 50 "Hey Surge" utterances from >= 5 speakers at
   1 m, 3 m, 5 m. Play each through a speaker at 65 dB while the app listens.
   Count activations within 1.5 s. Report recall.
3. **False-accept set.** Play 1 h of (a) conversational speech, (b) TV audio,
   (c) music, (d) near-miss phrases ("hey surge", "hey search", "hey serge",
   "hey urgent"). Count activations. Report FAPH per condition.
4. **Latency.** Instrument `OnnxWakeWordDetector.runInference` to log
   `System.currentTimeMillis()` at phrase end (ground truth from the test clip)
   and at `onDetected`. Report p50/p95 over the recall set.
5. **Resource profile.** While listening for 10 min: capture CPU% and RSS via
   `adb shell top` / Android Studio profiler; capture battery drain via
   `adb shell dumpsys battery`. Report.
6. **Noise.** Repeat recall set with 60 dB and 70 dB ambient noise added.
   Report recall per level.
7. **Reconnect.** Kill and restart the app mid-listen; confirm the service
   restarts and re-arms (note: `START_NOT_STICKY` means it will NOT auto-restart
   after a kill — this is a known limitation, not a pass).

## Known limitations to report alongside results

- `WakeWordService` uses `START_NOT_STICKY`: no boot autostart, no restart
  after process death.
- No "tap to speak" notification action beyond Stop.
- Background detection holds the microphone foreground slot continuously.
- Smoke-test model (current asset) is not a real wake word and must not be
  benchmarked as one.

## Reporting

Record results in a new `android/docs/wake-validation-results.md` with device
model, Android version, model sha256, date, and the raw counts behind each
metric. Do not report a metric you did not measure.
