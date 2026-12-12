"""M-Film's sounds, made from nothing but arithmetic (no recordings, so nothing to license):

    python3 art/sounds/make_sounds.py        -> app/assets/sounds/rewind.wav, rewshort.wav

rewind.wav    the motor winds the roll back, faster as the spool fills; the leader slaps free    (2.6 s)
rewshort.wav  the same in brief, for the Basic film mode, where there is no rewind to watch      (0.8 s)

16-bit mono at 22.05 kHz. A camera's speaker is tiny, so everything lives between 700 Hz and 6 kHz.
Needs numpy. The random seed is fixed: the same files come out every time.

The loading sound (the back closes, the motor takes the leader up three frames, the shutter cocks, 1.7 s)
was taken out of the app in 0.1.2 until a better one is made. It is still computed here, and written only
with --with-load, so that the random numbers the rewind sounds draw, and so those files, stay as they were.
"""

import struct
import sys
import wave
from pathlib import Path

import numpy as np

SR = 22050
OUT = Path(__file__).resolve().parent.parent.parent / "app" / "assets" / "sounds"
rng = np.random.default_rng(1936)


def resonator(x, freq, q):
    """A two-pole band-pass: what a small plastic or metal part rings like when it is struck."""
    w = 2 * np.pi * freq / SR
    r = np.exp(-w / (2 * q))
    a1, a2 = -2 * r * np.cos(w), r * r
    y = np.zeros(len(x))
    y1 = y2 = 0.0
    for i, v in enumerate(x):
        o = v - a1 * y1 - a2 * y2
        y[i] = o
        y2, y1 = y1, o
    return y * (1 - r)


def click(freq, q, ms, gain=1.0):
    """One tooth of a ratchet: a burst of noise through a resonator."""
    n = int(SR * ms / 1000)
    burst = np.zeros(n)
    k = max(8, int(SR * 0.0012))
    burst[:k] = rng.uniform(-1, 1, k) * np.linspace(1, 0.2, k)
    y = resonator(burst, freq, q)
    y *= np.exp(-np.arange(n) / (SR * ms / 1000 / 5))
    peak = np.max(np.abs(y)) or 1.0
    return y / peak * gain


def add(buf, snd, at):
    i = int(at * SR)
    j = min(len(buf), i + len(snd))
    if i < len(buf):
        buf[i:j] += snd[: j - i]


def motor(seconds, f0, f1, gain):
    """Gear whine: a buzzing tone that slides from f0 to f1, with a little breath of noise on it."""
    n = int(SR * seconds)
    f = np.linspace(f0, f1, n)
    ph = 2 * np.pi * np.cumsum(f) / SR
    tone = 0.55 * np.sign(np.sin(ph)) * 0.5 + 0.5 * np.sin(2 * ph) + 0.35 * np.sin(3 * ph)
    hiss = resonator(rng.uniform(-1, 1, n), 2600, 1.2) * 3.0
    y = resonator(tone, (f0 + f1) * 1.5, 0.8) * 4.0 + hiss * 0.5
    env = np.minimum(1, np.arange(n) / (SR * 0.06)) * np.minimum(1, (n - np.arange(n)) / (SR * 0.10))
    peak = np.max(np.abs(y)) or 1.0
    return y / peak * env * gain


def ratchet(buf, t0, t1, rate0, rate1, gain):
    """Teeth passing a pawl between t0 and t1, from rate0 to rate1 a second, never quite even."""
    t = t0
    while t < t1:
        p = (t - t0) / max(1e-6, t1 - t0)
        rate = rate0 + (rate1 - rate0) * p
        add(buf, click(rng.uniform(2300, 3100), 7, 14, gain * rng.uniform(0.75, 1.0)), t)
        t += (1.0 / rate) * rng.uniform(0.93, 1.07)


def finish(buf, name):
    buf = np.tanh(buf * 1.3)
    buf = buf / (np.max(np.abs(buf)) or 1.0) * 0.89
    pcm = (buf * 32767).astype("<i2")
    OUT.mkdir(parents=True, exist_ok=True)
    with wave.open(str(OUT / name), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())
    print(f"{name}: {len(pcm) / SR:.2f} s, {len(pcm) * 2 + 44} bytes")


def load(write):
    buf = np.zeros(int(SR * 1.7))
    # the back door: a low clack and its latch
    add(buf, click(900, 3, 60, 1.0), 0.02)
    add(buf, click(2100, 6, 30, 0.7), 0.075)
    # three frames of leader: three short runs of the motor, each ending on the sprocket stop
    for k in range(3):
        t = 0.34 + k * 0.33
        add(buf, motor(0.24, 520, 640, 0.42), t)
        ratchet(buf, t + 0.02, t + 0.22, 46, 58, 0.55)
        add(buf, click(1500, 5, 40, 0.85), t + 0.25)
    # the shutter cocks: frame 1 is ready
    add(buf, click(3400, 9, 25, 0.9), 1.42)
    add(buf, click(1200, 4, 50, 0.8), 1.45)
    if write:
        finish(buf, "load.wav")


def rewind(seconds, name):
    buf = np.zeros(int(SR * seconds))
    run = seconds - 0.42
    add(buf, click(1700, 5, 35, 0.8), 0.02)                    # the rewind clutch lets go
    add(buf, motor(run, 430, 760, 0.5), 0.08)
    ratchet(buf, 0.12, 0.08 + run - 0.05, 34, 78, 0.5)
    # the leader leaves the take-up spool and slaps round: the motor runs free for a moment, then stops
    end = 0.08 + run
    add(buf, click(1100, 2.5, 70, 1.0), end - 0.04)
    add(buf, motor(0.22, 900, 620, 0.35), end)
    add(buf, click(2600, 8, 25, 0.7), end + 0.26)
    finish(buf, name)


if __name__ == "__main__":
    load("--with-load" in sys.argv)
    rewind(2.6, "rewind.wav")
    rewind(0.8, "rewshort.wav")
