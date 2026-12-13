"""Validate exported ONNX against the torch model (numerical parity)."""

import argparse, os, sys
import numpy as np
import torch
import onnxruntime as ort

sys.path.insert(0, os.path.dirname(__file__))
from model import WakeNet
from features import N_MELS, FRAMES_PER_STACK


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--data", required=True)
    ap.add_argument("--model-dir", required=True)
    args = ap.parse_args()

    d = args.data
    va = np.load(os.path.join(d, "val.npz"))
    X = va["X"][:64].reshape(-1, 1, N_MELS, FRAMES_PER_STACK).astype(np.float32)

    # torch
    m = WakeNet()
    m.load_state_dict(torch.load(os.path.join(args.model_dir, "best.pt")))
    m.eval()
    # wrap sigmoid
    with torch.no_grad():
        torch_out = torch.sigmoid(m(torch.from_numpy(X))).numpy().ravel()

    # onnx (contract model is batch=1, so run per sample)
    sess = ort.InferenceSession(os.path.join(args.model_dir, "hey_surge.onnx"))
    onnx_out = np.array(
        [sess.run(["score"], {"input": X[i:i+1]})[0].ravel()[0] for i in range(len(X))],
        dtype=np.float32,
    )

    maxdiff = float(np.max(np.abs(torch_out - onnx_out)))
    print(f"n={len(X)} max_abs_diff={maxdiff:.2e}")
    print("torch", torch_out[:5])
    print("onnx ", onnx_out[:5])
    assert maxdiff < 1e-4, "ONNX parity failed"


if __name__ == "__main__":
    main()
