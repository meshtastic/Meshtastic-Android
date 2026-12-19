#!/usr/bin/env python3
"""Synthesizes feature/xr's spatial audio cues: mono 48 kHz Ogg Vorbis, each under a second.

Every cue is sine partials under a decaying envelope, made here from nothing but math. Needs ffmpeg with
libvorbis on PATH. Run from anywhere: python3 scripts/xr-audio-cues.py
"""

import math
import pathlib
import struct
import subprocess

RATE = 48_000
OUT = pathlib.Path(__file__).resolve().parent.parent / "feature/xr/composeResources/files/cues"


def note(start_hz, end_hz, seconds, decay=6.0, level=0.5):
    """A tone gliding from start_hz to end_hz, with a 5 ms attack, an octave partial and an exponential decay."""
    count = int(RATE * seconds)
    samples = []
    phase = 0.0
    for i in range(count):
        t = i / RATE
        hz = start_hz * (end_hz / start_hz) ** (i / count)
        phase += 2 * math.pi * hz / RATE
        attack = min(1.0, t / 0.005)
        release = min(1.0, (seconds - t) / 0.01)
        envelope = attack * release * math.exp(-decay * t)
        samples.append(level * envelope * (math.sin(phase) + 0.25 * math.sin(2 * phase)))
    return samples


def rest(seconds):
    return [0.0] * int(RATE * seconds)


CUES = {
    # Two rising notes, a fourth apart.
    "message_received": note(659.26, 659.26, 0.12, decay=10) + note(880.0, 880.0, 0.3),
    # One short high blip.
    "node_heard": note(1046.5, 1046.5, 0.12, decay=18, level=0.4),
    # A glide up an octave: something going out.
    "route_sent": note(440.0, 880.0, 0.3, decay=4),
    # The glide back down, then a settling note: it came back.
    "route_returned": note(880.0, 440.0, 0.25, decay=4) + rest(0.03) + note(659.26, 659.26, 0.25),
}


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for name, samples in CUES.items():
        pcm = b"".join(struct.pack("<h", round(max(-1.0, min(1.0, s)) * 32767)) for s in samples)
        target = OUT / f"{name}.ogg"
        subprocess.run(
            ["ffmpeg", "-v", "error", "-y", "-f", "s16le", "-ar", str(RATE), "-ac", "1", "-i", "pipe:0"]
            + ["-c:a", "libvorbis", "-q:a", "3", "-map_metadata", "-1", "-fflags", "+bitexact"]
            + ["-flags:a", "+bitexact", str(target)],
            input=pcm,
            check=True,
        )
        print(f"{target.name}: {len(samples) / RATE:.2f} s, {target.stat().st_size} bytes")


if __name__ == "__main__":
    main()
