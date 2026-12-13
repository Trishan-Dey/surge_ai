# Hey Surge wake-word training pipeline

Mirrors the on-device contract in `android/docs/wake-model-contract.md`
(`wake-lm-v1`). Run from this directory.

## Prerequisites

- Python 3.10+ with `numpy`, `torch` (CPU is fine), `onnx`, `onnxruntime`,
  `onnxscript`.
- ~200 MB disk for torch.

## Steps

```bash
# 1. Generate speaker-disjoint synthetic data (smoke test only).
python generate.py --out /tmp/wake_data

# 2. Train + export ONNX (opset 17, sigmoid output, shape [1,1,32,32]).
python train.py --data /tmp/wake_data --out /tmp/wake_model --epochs 5

# 3. Verify ONNX vs torch parity.
python eval.py --data /tmp/wake_data --model-dir /tmp/wake_model
```

## Shipping a model

1. Replace `generate.py`'s synthetic clips with real multi-speaker "Hey Surge"
   positives and hard negatives (similar phrases, noise, music).
2. Keep speaker-disjoint splits.
3. Run steps 2-3; confirm parity < 1e-4.
4. Compute sha256 of `hey_surge.onnx`.
5. Update `android/app/src/main/assets/wake/wake.json` (`model.sha256`,
   `provenance`). `WakeModelBundle` enforces the hash at load time.
6. Run `./gradlew :app:testDebugUnitTest`.

## Notes

- `features.py` must stay bit-for-bit aligned with `WakeFeatureExtractor.kt`
  (CMVN, band-major layout, log floor 1e-8). Any change requires retraining.
- The current committed `assets/wake/hey_surge.onnx` is a smoke-test model
  trained on synthetic data (val_acc 0.708). It is not a shippable wake word.
- Do not ship openWakeWord pretrained files (non-commercial licence).
