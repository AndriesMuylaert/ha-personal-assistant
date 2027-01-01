"""Tests the app's wake word engine against the official one, and the two wake words."""

from __future__ import annotations

from collections import deque
import json
from pathlib import Path
import subprocess
import wave

import numpy as np
from pymicro_wakeword import MicroWakeWord, MicroWakeWordFeatures
import pytest

ROOT = Path(__file__).parents[1]
MODELS = ROOT / "android-app/app/src/main/assets/wake"
AUDIO = Path(__file__).parent / "audio"
WORDS = ("hey_jarvis", "hey_home", "okay_nabu", "hey_mycroft")


def load(clip: Path) -> np.ndarray:
    """Read a clip, with two quiet seconds before it, because noise reduction has to settle."""
    with wave.open(str(clip)) as file:
        samples = np.frombuffer(file.readframes(file.getnframes()), "<i2")
    noise = np.random.default_rng(1).normal(0, 20, len(samples) + 40000)
    noise[32000 : 32000 + len(samples)] += samples
    return noise.astype("<i2")


def java(classes: str, *args: object) -> str:
    """Run the app's engine."""
    command = ["java", "-cp", classes, "TestWake", *map(str, args)]
    return subprocess.run(command, check=True, capture_output=True, text=True).stdout


@pytest.mark.parametrize("word", WORDS)
def test_same_as_official_engine(java_classes: str, tmp_path: Path, word: str) -> None:
    """Our numbers are the same as those of the official engine, apart from rounding."""
    raw = tmp_path / "audio.raw"
    for clip in sorted(AUDIO.glob("*.wav")):
        samples = load(clip)
        raw.write_bytes(samples.tobytes())
        official = MicroWakeWord.from_config(MODELS / f"{word}.json")
        official._probabilities = deque(maxlen=1)
        official.sliding_window_size = 1
        features, expected = [], []
        for step in MicroWakeWordFeatures().process_streaming(samples.tobytes()):
            features.append(np.round(step.ravel() / 0.0390625))
            ready = len(official._features) == official.stride - 1
            probability = official.process_streaming_prob(step)
            if ready:
                expected.append(probability)
        rows = [line.split() for line in java(java_classes, "compare", MODELS / f"{word}.tflite", raw).splitlines()]
        # Java rounds powers a little differently, which shows in a few nearly silent values.
        difference = np.abs(np.array([r[:40] for r in rows], float) - features)
        assert difference.max() <= 10
        assert (difference > 0).mean() < 0.001
        ours = np.array([float(r[40]) for r in rows if len(r) > 40])
        assert np.abs(ours - expected).mean() < 0.01
        assert np.abs(ours - expected).max() < 0.2


@pytest.mark.parametrize("word", WORDS)
def test_wake_words(java_classes: str, tmp_path: Path, word: str) -> None:
    """Each model reacts once to its own wake word, and not to the other clips."""
    micro = json.loads((MODELS / f"{word}.json").read_text())["micro"]
    raw = tmp_path / "audio.raw"
    for clip in sorted(AUDIO.glob("*.wav")):
        raw.write_bytes(load(clip).tobytes())
        hits = java(
            java_classes, "detect", MODELS / f"{word}.tflite",
            micro["probability_cutoff"], micro["sliding_window_size"], raw,
        )
        assert int(hits) == (1 if clip.name.startswith(word) else 0), clip.name
