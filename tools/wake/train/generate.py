"""Generate a tiny synthetic dataset for pipeline smoke-testing.

NOT real training data. Produces speaker-disjoint splits of positive
("hey surge"-like) and negative (noise/similar phrases) feature stacks so the
training/export path can be exercised without recordings. Real data must
replace this before any model is shipped.
"""

import argparse, os, numpy as np
from features import extract, SAMPLE_RATE


def make_clip(rng, kind, speaker):
    n = SAMPLE_RATE * 1  # 1 second
    t = np.arange(n) / SAMPLE_RATE
    if kind == "pos":
        # A "hey surge"-ish tone: two formants + noise
        sig = (0.6 * np.sin(2 * np.pi * 220 * t) +
               0.4 * np.sin(2 * np.pi * 880 * t) +
               0.05 * rng.standard_normal(n))
    else:
        # Hard-ish negatives: similar vowels / other words
        f = rng.choice([180, 300, 500, 700])
        sig = (0.5 * np.sin(2 * np.pi * f * t) +
               0.1 * rng.standard_normal(n))
    sig = (sig * 12000).clip(-32768, 32767).astype(np.int16)
    pcm = (sig.astype(np.float64) / 32768.0)
    return pcm, speaker


def build(out_dir, n_speakers=6, clips_per=4):
    os.makedirs(out_dir, exist_ok=True)
    rng = np.random.default_rng(42)
    speakers = list(range(n_speakers))
    # speaker-disjoint: first 60% train, 20% val, 20% test
    n_train = int(0.6 * n_speakers)
    n_val = int(0.2 * n_speakers)
    splits = {}
    for i, sp in enumerate(speakers):
        if i < n_train:
            splits[sp] = "train"
        elif i < n_train + n_val:
            splits[sp] = "val"
        else:
            splits[sp] = "test"

    data = {s: {"X": [], "y": []} for s in ("train", "val", "test")}
    for sp in speakers:
        for _ in range(clips_per):
            for kind, label in (("pos", 1), ("neg", 0)):
                pcm, _ = make_clip(rng, kind, sp)
                stacks = extract(pcm)
                for st in stacks:
                    data[splits[sp]]["X"].append(st)
                    data[splits[sp]]["y"].append(label)
    for s in data:
        X = np.array(data[s]["X"], dtype=np.float32)
        y = np.array(data[s]["y"], dtype=np.float32)
        np.savez(os.path.join(out_dir, f"{s}.npz"), X=X, y=y)
        print(f"{s}: X={X.shape} pos={int(y.sum())} neg={int((1-y).sum())}")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    args = ap.parse_args()
    build(args.out)
