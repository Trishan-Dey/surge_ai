# Hey Surge wake-word model contract (`wake-lm-v1`)

This document is the single source of truth shared by the **trainer** (Python,
`android/tools/wake/train/`) and the **device** (Kotlin, `com.example.wake`).
A model trained against a different contract will load, run, and silently
never fire. Every mismatch is rejected at parse time by `WakeManifestParser`.

## 1. Audio

| Field | Value |
|---|---|
| Sample rate | 16 000 Hz, mono, 16-bit PCM |
| Analysis window | 25 ms (400 samples) |
| Hop | 10 ms (160 samples) |
| FFT size | 512 (next power of two) |
| Mel bands | 32, HTK scale, 20 Hz – 7 600 Hz |
| Energy floor (before log) | 1e-8 |
| Log | natural log |

Front-end code: `wake/dsp/Fft.kt`, `MelFilterbank.kt`, `LogMel.kt`.

## 2. Tensor

- Shape: `float32 [1, 1, nMels=32, framesPerStack=32]` (batch, channel, mel, frame).
- Layout: **band-major, frame-minor**. Element index = `band * framesPerStack + frame`.
- Per-band CMVN across the 32 frames of the stack:
  - `mean = sum(frames) / 32`
  - `std = sqrt(sum((x-mean)^2) / 32)`
  - `scale = 0` if `std < cmvnEpsilon (1e-5)` else `1 / std`
  - `out = (frame - mean) * scale`
  - Flat bands are zeroed, not amplified.
- Streaming: stacks are produced every `strideFrames = 8` frames.
- 1 s of audio (100 frames) yields `1 + (100 - 32) / 8 = 9` stacks.

## 3. Model

- Format: ONNX, opset 17.
- Input: `input` float32 `[1,1,32,32]`.
- Output: `score` float32 `[1,1]`, sigmoid, P(wake word in stack).
- Single classifier (no separate feature model). All DSP is Kotlin.

## 4. Detection

| Field | Value |
|---|---|
| Threshold | 0.5 |
| Smoothing window | 3 consecutive stacks |
| Refractory | 1500 ms |
| Score reported | mean of the window (here: last score) |

`ScoreSmoother` requires `window` consecutive scores `>= minScore`, then fires
once and blocks re-triggering for `refractoryMs`.

## 5. Manifest (`assets/wake/wake.json`)

```json
{
  "format": 2,
  "contractVersion": "wake-lm-v1",
  "audio": { "sampleRate": 16000 },
  "features": {
    "windowMs": 25, "hopMs": 10, "nMels": 32,
    "fMinHz": 20, "fMaxHz": 7600, "logFloor": 1e-8,
    "framesPerStack": 32, "strideFrames": 8, "cmvnEpsilon": 1e-5
  },
  "model": {
    "file": "hey_surge.onnx",
    "inputName": "input", "outputName": "score",
    "inputShape": [1, 1, 32, 32],
    "outputShape": [1, 1],
    "sha256": "<64 hex>",
    "opset": 17
  },
  "detection": { "threshold": 0.5, "smoothingWindow": 3, "refractoryMs": 1500 },
  "provenance": { "phrase": "hey surge", "license": "..." }
}
```

Strict validation: `WakeManifestParser.parse()` rejects any deviation
(format != 2, unknown contract version, sample rate != 16000, shape mismatch,
threshold outside 0..1, etc.) with a human-readable reason.

## 6. Licensing

- All DSP is original Kotlin (no third-party model files).
- Training data and model weights are the responsibility of Stage 2B;
  provenance and licence are recorded in the manifest's `provenance` block.
- No openWakeWord pretrained files are used (non-commercial licence).

## 7. Status

- Stage 2A: complete (43 tests green).
- Stage 2B: pipeline in `android/tools/wake/train/`; smoke-test model trained
  (PyTorch 2.15 CPU, 5 epochs, synthetic data, val_acc 0.708, ONNX parity
  max_abs_diff 8.94e-8, opset 17) and placed in `assets/wake/` with a verified
  sha256. This is NOT a shippable wake word — replace with real multi-speaker
  recordings before release. Training metrics above are from synthetic data only.
- Stage 2C: complete — `OnnxWakeWordDetector` loads the verified bundle via
  ONNX Runtime 1.20.0, streams PCM through the Kotlin front-end, runs ORT
  inference, smooths scores, applies refractory, and never opens the microphone
  until Ready. `WakeWordService` uses it. 43 wake tests green (incl. sha256
  verification in `WakeModelBundle`).
- Stage 2D: validation harness defined in `android/docs/wake-validation.md`.
  Real measurements (recall, FAPH, latency, CPU, memory, battery, noise
  robustness) require real "Hey Surge" recordings and a Motorola Edge 70 and
  have NOT been performed — no fabricated numbers are reported here.
