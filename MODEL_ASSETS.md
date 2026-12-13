# Surge.AI — Local Kokoro TTS Model Assets

This is the contract between the app and the **Kokoro-82M v1.0 ONNX export** that
powers Surge's offline voices. **The code is complete without these files** — if
they are absent, Surge silently falls back to the platform Android TTS. Drop them
in to enable the local voices. Everything runs on-device; nothing is uploaded.

## License

Kokoro-82M and the misaki G2P it uses are **Apache-2.0** (redistribution in
Surge.AI is permitted). The official ONNX export is:

- `onnx-community/Kokoro-82M-v1.0-ONNX` (Hugging Face, Apache-2.0) — the exact
  export this engine targets. It is a **single end-to-end graph** (decoder +
  vocoder bundled) that takes text tokens in and returns raw **24 kHz float
  PCM** out.

## Recommended source

Download from `https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX`:

- `onnx/model_quantized.onnx` (~92 MB) — **recommended**: best size/quality
  balance for a phone, fully supported by ONNX Runtime Android CPU.
  (Alternatives: `model_q8f16.onnx` 86 MB, `model_fp16.onnx` 163 MB,
  `model.onnx` 326 MB fp32.)
- `voices/af_heart.bin`, `af_nova.bin`, `af_nicole.bin`, `af_bella.bin`,
  `am_fenrir.bin` (each ~522 KB).

## Exactly what to place under `app/src/main/assets/tts/`

```
assets/tts/
  model.onnx              # ANY v1.0 single graph; engine auto-detects model.onnx
                          # or model_quantized / model_q8f16 / model_fp16 / ...
  lexicon_us_en.txt       # ~2.9 MB G2P lexicon (see below) - ships with the app
  voices/
    af_heart.bin          # ~522 KB stack of [1,256] style rows -> "Surge"
    af_nova.bin           #                                                 -> "Nova"
    am_fenrir.bin         #                                                 -> "Atlas"
    af_nicole.bin         #                                                 -> "Luna"
    af_bella.bin          #                                                 -> "Pulse"
```

The English G2P lexicon (`lexicon_us_en.txt`, ~125 000 entries) is **generated**
from the public-domain CMU Pronouncing Dictionary (`gen_lexicon.py` converts
ARPAbet → the Kokoro v1.0 IPA glyph set with the misaki en-us phone conventions:
`ɚ` for NURSE, `oʊ`/`eɪ` for GOAT/FACE, `ː` on long vowels, `ˈ`/`ˌ` stress marks
before the stressed vowel). It ships with the app; the engine loads it on its
background prepare thread and never blocks the UI. If it is ever missing, a
rules fallback still phonemizes every word.

Notes:

- **Single `model.onnx`.** The v1.0 export is one file; there is no separate
  `decoder_model.onnx` / `vocoder_model.onnx`. The engine loads a single graph
  whose inputs are `input_ids`, `style`, `speed` and whose output is `audio`.
  Place the file as `model.onnx`, or any of the recognised names the engine
  scans (`model_quantized.onnx`, `model_q8f16.onnx`, `model_fp16.onnx`,
  `model_uint8f16.onnx`, `model_int8.onnx`) — no renaming needed.
- **Voice files are multi-row.** The export's `voices/*.bin` are a flat stack of
  510 × 256 float32 style vectors; the row is chosen by the phoneme-token count.
  Drop them in **as-is** with their original name — do not reshape. (A single
  256-vector file converted from a hexgrad `*.pt` is also accepted and reused.)
- Only these **five** voices are read/cached. Others in the export are ignored.
- **Token format:** the model expects `[0, ...phoneme_ids, 0]` (pad token `0` at
  both ends, no EOS, max length 512). The embedded tokenizer already produces
  this from the onnx-community `tokenizer.json` vocabulary — you do **not** need
  to place `tokenizer.json` in the app.

## ONNX Runtime Android compatibility

- `onnxruntime-android` **1.20.0** is pinned (`gradle/libs.versions.toml`).
- CPU fp32 / fp16 / int8-quantized graphs are all supported by ORT mobile;
  `setOptimizationLevel(ALL_OPT)` + 2 intra-op threads are applied.
- `app/build.gradle.kts` restricts the native ABIs to `arm64-v8a` + `x86_64`
  (64-bit phones + the common emulator) so the ~28 MB/ABI runtime stays small.
- The engine validates that the loaded model exposes `input_ids`, `style`,
  `speed` and fails fast (with a graceful notice + Android TTS fallback) if not —
  it will never feed a shape the graph doesn't expect.

## Engines

- `KokoroTtsEngine` — single-pass inference (`input_ids` + `style` + `speed`
  → 24 kHz `audio`), session cached once. Phonemization is a pure-Kotlin G2P
  backed by the bundled CMUdict-derived American-English lexicon (function-word
  reductions, inflected-form morphology, letter-to-sound fallback) with the
  same phone conventions as the official misaki G2P; tokenization mirrors the
  official character-level vocab (index-codepoint encoding, stress before the
  stressed vowel, `( )` word-spaced, `. , ! ? ; :` glued to the word).
- `AndroidTtsEngine` — the already-existing platform TTS, kept as the fallback
  whenever Kokoro's model files are missing, unsupported, or a synthesis call
  fails.

## Voice mapping

| Curated name | SurgeVoice id | Kokoro voice | Personality            |
|--------------|---------------|--------------|------------------------|
| Surge        | `SURGE`       | `af_heart`   | Natural, balanced (default) |
| Nova         | `NOVA`        | `af_nova`    | Bright, energetic      |
| Atlas        | `ATLAS`       | `am_fenrir`  | Deeper, confident      |
| Luna         | `LUNA`        | `af_nicole`  | Calm, smooth           |
| Pulse        | `PULSE`       | `af_bella`   | Crisp, energetic       |

The chosen voice id is persisted under `SettingsRepository.KEY_VOICE_NAME`
("SURGE" by default) so it survives restart.

## Privacy / offline

Everything is local. No text, audio, or voice data is uploaded, no voice API is
contacted, and no account is required.
