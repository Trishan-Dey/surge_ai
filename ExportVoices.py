#!/usr/bin/env python3
"""Obtain the voice files Surge's local Kokoro TTS needs.

Preferred (no conversion): the onnx-community/Kokoro-82M-v1.0-ONNX repo already
ships ready-to-use voice files under `voices/`. Copy these five straight into
app/src/main/assets/tts/voices/ (they are multi-row stacks the engine indexes by
token count):

    af_heart.bin   -> Surge
    af_nova.bin    -> Nova
    am_fenrir.bin  -> Atlas
    af_nicole.bin  -> Luna
    af_bella.bin   -> Pulse

This script is the FALLBACK for when you only have the original hexgrad PyTorch
voice tensors (voices/*.pt). It converts each .pt into a single raw
256-float32 .bin (1024 bytes). The engine accepts that and reuses the single
vector for every token count.

Usage:
    python ExportVoices.py <voices_dir> <output_dir>

Output (only the five voices Surge uses):
    af_heart.bin, af_nova.bin, am_fenrir.bin, af_nicole.bin, af_bella.bin
"""

import struct
import sys
from pathlib import Path

import torch

WANTED = {
    "af_heart": "Surge",
    "af_nova": "Nova",
    "am_fenrir": "Atlas",
    "af_nicole": "Luna",
    "af_bella": "Pulse",
}

EXPECT_LEN = 256


def convert(src: Path, out: Path, kokoro_voice: str) -> None:
    t = torch.load(src, map_location="cpu", weights_only=True)
    flat = t.reshape(-1).float().numpy().astype("float32")
    if flat.shape[0] != EXPECT_LEN:
        raise ValueError(
            f"{src.name} has {flat.shape[0]} floats; expected {EXPECT_LEN} "
            f"for kokoro voice '{kokoro_voice}'"
        )
    out.write_bytes(flat.tobytes())
    print(f"wrote {out.name} ({flat.shape[0]} floats)  <- {src.name}")


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2

    voices_dir = Path(sys.argv[1])
    out_dir = Path(sys.argv[2])
    out_dir.mkdir(parents=True, exist_ok=True)

    exported = 0
    for kokoro, label in WANTED.items():
        src = voices_dir / f"{kokoro}.pt"
        if not src.exists():
            print(f"[skip] missing {src.name} (used by {label})")
            continue
        convert(src, out_dir / f"{kokoro}.bin", kokoro)
        exported += 1

    print(f"\n{exported}/{len(WANTED)} voices exported. "
          f"Copy the .bin files into app/src/main/assets/tts/voices/.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
