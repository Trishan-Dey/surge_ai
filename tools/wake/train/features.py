"""Feature extraction mirroring com.example.wake.dsp.LogMel + WakeFeatureExtractor.

The device runs this exact pipeline in Kotlin; the trainer must use the same
numbers or the model will not fire on device. Keep these in sync with
android/docs/wake-model-contract.md.
"""

import numpy as np

SAMPLE_RATE = 16000
WINDOW_MS = 25
HOP_MS = 10
N_MELS = 32
F_MIN = 20.0
F_MAX = 7600.0
ENERGY_FLOOR = 1e-8
FRAMES_PER_STACK = 32
STRIDE_FRAMES = 8
CMVN_EPS = 1e-5


def hz_to_mel(hz):
    return 2595.0 * np.log10(1.0 + hz / 700.0)


def mel_to_hz(mel):
    return 700.0 * (10.0 ** (mel / 2595.0) - 1.0)


def mel_filterbank(n_fft, sr):
    n_bins = n_fft // 2 + 1
    mel_min = hz_to_mel(F_MIN)
    mel_max = hz_to_mel(F_MAX)
    points = np.array([mel_to_hz(mel_min + (mel_max - mel_min) * i / (N_MELS + 1))
                       for i in range(N_MELS + 2)], dtype=np.float64)
    bin_hz = sr / n_fft
    filters = np.zeros((N_MELS, n_bins), dtype=np.float64)
    for m in range(N_MELS):
        left, center, right = points[m], points[m + 1], points[m + 2]
        for k in range(n_bins):
            f = k * bin_hz
            if f <= left or f >= right:
                w = 0.0
            elif f <= center:
                w = (f - left) / (center - left)
            else:
                w = (right - f) / (right - center)
            filters[m, k] = w
    return filters


def next_pow2(n):
    p = 1
    while p < n:
        p <<= 1
    return p


def logmel_frames(pcm, sr=SAMPLE_RATE):
    """pcm: 1-D float array in [-1,1). Returns (n_frames, N_MELS) float32."""
    frame_len = sr * WINDOW_MS // 1000
    hop_len = sr * HOP_MS // 1000
    n_fft = next_pow2(frame_len)
    filters = mel_filterbank(n_fft, sr)
    # Hann window (periodic)
    win = np.array([0.5 - 0.5 * np.cos(2 * np.pi * i / frame_len) for i in range(frame_len)],
                   dtype=np.float64)
    frames = []
    pos = 0
    filled = 0
    buf = np.zeros(frame_len, dtype=np.float64)
    n = len(pcm)
    while pos < n or filled == frame_len:
        if filled < frame_len and pos < n:
            take = min(n - pos, frame_len - filled)
            buf[filled:filled + take] = pcm[pos:pos + take]
            filled += take
            pos += take
        if filled < frame_len:
            break
        # compute frame
        w = buf * win
        padded = np.zeros(n_fft, dtype=np.float64)
        padded[:frame_len] = w
        spec = np.fft.rfft(padded)
        power = (np.abs(spec) ** 2).astype(np.float64)
        # one-sided scaling not needed (consistent with Kotlin which uses raw)
        mel = filters @ power[:len(filters[0])] if False else filters @ power[:filters.shape[1]]
        mel = np.maximum(mel, ENERGY_FLOOR)
        frame = np.log(mel).astype(np.float32)
        frames.append(frame)
        # slide
        buf[:frame_len - hop_len] = buf[hop_len:frame_len]
        filled = frame_len - hop_len
    return np.array(frames, dtype=np.float32)


def cmvn_stack(frames):
    """frames: (T, nMels) -> stacks (n_stacks, 32, 32) float32, band-major/frame-minor flattened."""
    T = frames.shape[0]
    n_stacks = 1 + (T - FRAMES_PER_STACK) // STRIDE_FRAMES if T >= FRAMES_PER_STACK else 0
    out = []
    for s in range(n_stacks):
        start = s * STRIDE_FRAMES
        block = frames[start:start + FRAMES_PER_STACK]  # (32, 32)
        # per band CMVN
        tensor = np.zeros((N_MELS, FRAMES_PER_STACK), dtype=np.float32)
        for m in range(N_MELS):
            col = block[:, m].astype(np.float64)
            mean = col.mean()
            std = col.std(ddof=0)
            scale = 0.0 if std < CMVN_EPS else 1.0 / std
            tensor[m] = ((col - mean) * scale).astype(np.float32)
        out.append(tensor.reshape(-1))  # band-major, frame-minor
    return np.array(out, dtype=np.float32), n_stacks


def extract(pcm):
    frames = logmel_frames(pcm)
    if frames.shape[0] < FRAMES_PER_STACK:
        return np.zeros((0, N_MELS * FRAMES_PER_STACK), dtype=np.float32)
    stacks, _ = cmvn_stack(frames)
    return stacks
