"""Train WakeNet on speaker-disjoint data and export to ONNX (wake-lm-v1)."""

import argparse, os, sys
import numpy as np
import torch
from torch.utils.data import TensorDataset, DataLoader

sys.path.insert(0, os.path.dirname(__file__))
from model import WakeNet, count_params
from features import N_MELS, FRAMES_PER_STACK


def load(d):
    tr = np.load(os.path.join(d, "train.npz"))
    va = np.load(os.path.join(d, "val.npz"))
    Xtr = torch.from_numpy(tr["X"]).view(-1, 1, N_MELS, FRAMES_PER_STACK)
    ytr = torch.from_numpy(tr["y"]).view(-1, 1)
    Xva = torch.from_numpy(va["X"]).view(-1, 1, N_MELS, FRAMES_PER_STACK)
    yva = torch.from_numpy(va["y"]).view(-1, 1)
    return Xtr, ytr, Xva, yva


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--data", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--epochs", type=int, default=5)
    ap.add_argument("--batch", type=int, default=64)
    ap.add_argument("--lr", type=float, default=1e-3)
    args = ap.parse_args()

    os.makedirs(args.out, exist_ok=True)
    Xtr, ytr, Xva, yva = load(args.data)
    print(f"train {Xtr.shape} val {Xva.shape} params~")

    model = WakeNet()
    print("params", count_params(model))
    opt = torch.optim.Adam(model.parameters(), lr=args.lr)
    crit = torch.nn.BCEWithLogitsLoss()
    tr_loader = DataLoader(TensorDataset(Xtr, ytr), batch_size=args.batch, shuffle=True)

    best_val = float("inf")
    for ep in range(args.epochs):
        model.train()
        tot = 0.0
        for xb, yb in tr_loader:
            opt.zero_grad()
            logits = model(xb)
            loss = crit(logits, yb)
            loss.backward()
            opt.step()
            tot += loss.item() * xb.size(0)
        # val
        model.eval()
        with torch.no_grad():
            vlogits = model(Xva)
            vloss = crit(vlogits, yva).item()
            vpred = (torch.sigmoid(vlogits) > 0.5).float()
            vacc = (vpred == yva).float().mean().item()
        print(f"epoch {ep+1}: train_loss={tot/len(Xtr):.4f} val_loss={vloss:.4f} val_acc={vacc:.3f}")
        if vloss < best_val:
            best_val = vloss
            torch.save(model.state_dict(), os.path.join(args.out, "best.pt"))

    # export best
    model.load_state_dict(torch.load(os.path.join(args.out, "best.pt")))
    model.eval()
    dummy = torch.zeros(1, 1, N_MELS, FRAMES_PER_STACK)
    torch.onnx.export(
        model, dummy, os.path.join(args.out, "hey_surge.onnx"),
        input_names=["input"], output_names=["score"],
        dynamic_axes=None,
        opset_version=17,
        dynamo=False,
    )
    # Wrap output with sigmoid? Model outputs logits. Contract says sigmoid output.
    # We exported logits; need sigmoid. Re-export with a sigmoid-wrapped module.
    class Wrapped(torch.nn.Module):
        def __init__(self, m): super().__init__(); self.m = m
        def forward(self, x): return torch.sigmoid(self.m(x))
    w = Wrapped(model)
    w.eval()
    torch.onnx.export(
        w, dummy, os.path.join(args.out, "hey_surge.onnx"),
        input_names=["input"], output_names=["score"],
        opset_version=17,
        dynamo=False,
    )
    print("exported", os.path.join(args.out, "hey_surge.onnx"))


if __name__ == "__main__":
    main()
