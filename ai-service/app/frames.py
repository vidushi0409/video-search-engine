"""Skipping near-duplicate frames (DESIGN.md section 8.3).

A far-away person changes only a tiny part of the picture, so the average difference over
the whole frame would miss them. Instead the frame is split into 9 x 16 blocks and we look
at the block that changed the MOST.
"""

from dataclasses import dataclass

import numpy as np
from PIL import Image

from app.config import DEDUP_THRESHOLD, KEEP_EVERY_SEC, SAMPLE_FPS

SMALL_W, SMALL_H = 64, 36      # tiny grey copy used only for comparing
BLOCK = 4                      # 64 x 36 pixels -> 16 x 9 blocks of 4 x 4


@dataclass
class KeptFrame:
    image: Image.Image
    start_sec: float           # when this frame starts to represent the video
    end_sec: float             # when the next kept frame (or the chunk) starts


def small_gray(image: Image.Image) -> np.ndarray:
    """A 36 x 64 greyscale copy with values from 0 to 1."""
    small = image.convert("L").resize((SMALL_W, SMALL_H), Image.BOX)
    return np.asarray(small, dtype=np.float32) / 255


def block_difference(a: np.ndarray, b: np.ndarray) -> float:
    """How much the most-changed block differs between two small_gray images."""
    d = a - b
    d = np.abs(d - np.median(d))                  # ignore the whole room getting lighter
    rows, cols = SMALL_H // BLOCK, SMALL_W // BLOCK
    blocks = d.reshape(rows, BLOCK, cols, BLOCK).mean(axis=(1, 3))
    return float(blocks.max())


def select_frames(images: list[Image.Image], start_sec: float, end_sec: float,
                  fps: float = SAMPLE_FPS, threshold: float = DEDUP_THRESHOLD,
                  keep_every_sec: float = KEEP_EVERY_SEC) -> list[KeptFrame]:
    """Choose which frames of one chunk to keep.

    A frame is kept if it is the first one, if it differs enough from the last KEPT frame,
    or if keep_every_sec seconds have passed since the last kept frame. Each kept frame
    covers the time until the next kept frame, so together they cover the whole chunk."""
    kept: list[tuple[Image.Image, float]] = []
    last_small, last_time = None, None
    for i, image in enumerate(images):
        t = start_sec + i / fps
        if t >= end_sec:
            break
        small = small_gray(image)
        if (last_small is None
                or block_difference(small, last_small) >= threshold
                or t - last_time >= keep_every_sec):
            kept.append((image, t))
            last_small, last_time = small, t
    ends = [t for _, t in kept[1:]] + [end_sec]
    return [KeptFrame(image, t, end) for (image, t), end in zip(kept, ends)]
