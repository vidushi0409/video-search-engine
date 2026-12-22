"""Create a synthetic test video whose scene times are known exactly (DESIGN.md step 1.2).

The video looks like a fixed camera in a plain room. Simple things appear at known times,
so later steps can check that frame skipping and search find the right moments:

    python scripts/make_sample_video.py
    -> storage/videos/sample.mp4 and storage/videos/sample_scenes.csv

Frames are drawn with OpenCV and NumPy, then piped to FFmpeg, which encodes them as an
H.264 MP4 that browsers can play.
"""

import argparse
import csv
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path

import cv2
import numpy as np

WIDTH, HEIGHT = 640, 360
FPS = 25
NOISE_STD = 2.0  # camera noise, in pixel values (0-255)

REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_OUT = REPO_ROOT / "storage" / "videos" / "sample.mp4"


@dataclass(frozen=True)
class Scene:
    name: str
    start: float  # seconds, inclusive
    end: float    # seconds, exclusive
    query: str    # what a user would type to find it ("" = nothing to find)
    purpose: str  # which later step this scene tests


# One continuous timeline from 0 to 150 seconds, without gaps.
# 150 s = two full 60-second chunks plus a shorter last chunk (120-150).
SCENES = [
    Scene("empty_room", 0, 15, "", "background only"),
    Scene("red_circle", 15, 30, "a red circle", "search"),
    Scene("blue_square", 30, 45, "a blue square", "search"),
    Scene("green_triangle", 45, 60, "a green triangle", "search"),
    Scene("stop_word", 60, 75, "the word STOP", "search (text in the picture)"),
    Scene("long_still", 75, 120, "", "frame skipping: keep one frame every 10 s"),
    Scene("small_moving_object", 120, 140, "a small dark figure walking",
          "frame skipping: a small object must not be skipped"),
    Scene("lights_brighter", 140, 150, "",
          "frame skipping: a slow light change must not count as motion"),
]
DURATION = SCENES[-1].end


def scene_at(t: float) -> Scene:
    """Return the scene that is on screen at second t."""
    for scene in SCENES:
        if scene.start <= t < scene.end:
            return scene
    return SCENES[-1]


def _background(brightness: float = 1.0) -> np.ndarray:
    """A plain room: grey wall, darker floor and a door, as a uint8 RGB image."""
    img = np.zeros((HEIGHT, WIDTH, 3), dtype=np.float32)
    img[:] = (150, 150, 145)                                   # wall
    img[260:] = (95, 90, 85)                                   # floor
    img[110:260, 500:570] = (120, 95, 70)                      # door
    return np.clip(img * brightness, 0, 255).astype(np.uint8)


def make_noise_bank(rng: np.random.Generator, size: int = 25) -> list[np.ndarray]:
    """Pre-made camera-noise images. Making fresh noise for every frame is slow,
    so each frame borrows one of these at random; it still looks like live noise."""
    return [np.round(rng.normal(0.0, NOISE_STD, (HEIGHT, WIDTH, 3))).astype(np.int16)
            for _ in range(size)]


def render_frame(t: float, noise: np.ndarray | None = None) -> np.ndarray:
    """Draw the frame at second t as a (HEIGHT, WIDTH, 3) uint8 RGB array.

    With noise (one image from make_noise_bank), light camera noise is added.
    """
    scene = scene_at(t)
    brightness = 1.0
    if scene.name == "lights_brighter":
        # The room gets 10% brighter over the scene, smoothly.
        brightness = 1.0 + 0.10 * (t - scene.start) / (scene.end - scene.start)
    img = _background(brightness)

    # OpenCV draws on uint8 images, in whatever channel order they have; ours is RGB.
    if scene.name == "red_circle":
        cv2.circle(img, (320, 180), 70, (220, 30, 30), thickness=-1)
    elif scene.name == "blue_square":
        cv2.rectangle(img, (250, 110), (390, 250), (30, 60, 220), thickness=-1)
    elif scene.name == "green_triangle":
        points = np.array([[320, 100], [240, 250], [400, 250]], dtype=np.int32)
        cv2.fillPoly(img, [points], (30, 180, 50))
    elif scene.name == "stop_word":
        cv2.rectangle(img, (170, 120), (470, 240), (245, 245, 245), thickness=-1)
        cv2.putText(img, "STOP", (200, 215), cv2.FONT_HERSHEY_SIMPLEX, 3.0,
                    (20, 20, 20), thickness=10, lineType=cv2.LINE_AA)
    elif scene.name == "small_moving_object":
        # A distant person: 12 x 30 px, walking left to right at 20 px per second.
        x = int(100 + 20 * (t - scene.start))
        cv2.rectangle(img, (x, 225), (x + 12, 255), (40, 35, 35), thickness=-1)

    if noise is not None:
        img = np.clip(img.astype(np.int16) + noise, 0, 255).astype(np.uint8)
    return img


def find_ffmpeg() -> str:
    path = shutil.which("ffmpeg")
    if path is None:
        raise RuntimeError("FFmpeg was not found on PATH. Install it (step 1.1) and retry.")
    return path


def write_video(out_path: Path, duration: float = DURATION, fps: int = FPS,
                seed: int = 0) -> int:
    """Render every frame and pipe it to FFmpeg. Returns the number of frames written."""
    out_path.parent.mkdir(parents=True, exist_ok=True)
    # Arguments are a list, never one string, so no shell ever interprets them.
    command = [
        find_ffmpeg(), "-y", "-v", "error",
        "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{WIDTH}x{HEIGHT}",
        "-r", str(fps), "-i", "-",                       # raw frames arrive on stdin
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-crf", "20",
        "-movflags", "+faststart",                       # browser can start playing early
        str(out_path),
    ]
    rng = np.random.default_rng(seed)                    # same seed = same video
    noise_bank = make_noise_bank(rng)
    n_frames = int(round(duration * fps))
    process = subprocess.Popen(command, stdin=subprocess.PIPE, stderr=subprocess.PIPE)
    try:
        for i in range(n_frames):
            noise = noise_bank[rng.integers(len(noise_bank))]
            process.stdin.write(render_frame(i / fps, noise).tobytes())
        process.stdin.close()
    except BrokenPipeError:
        pass  # FFmpeg stopped early; its error is reported below
    if process.wait() != 0:
        raise RuntimeError(f"FFmpeg failed: {process.stderr.read().decode(errors='replace')}")
    return n_frames


def write_scene_csv(csv_path: Path) -> None:
    """Save the ground truth: which scene is on screen from when to when."""
    with open(csv_path, "w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow(["scene", "start_sec", "end_sec", "query", "purpose"])
        for s in SCENES:
            writer.writerow([s.name, s.start, s.end, s.query, s.purpose])


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="output .mp4 path")
    args = parser.parse_args()

    n_frames = write_video(args.out)
    csv_path = args.out.with_name(args.out.stem + "_scenes.csv")
    write_scene_csv(csv_path)

    print(f"Wrote {args.out}  ({n_frames} frames, {DURATION:.0f} s, {WIDTH}x{HEIGHT}, {FPS} fps)")
    print(f"Wrote {csv_path}")
    print()
    print(f"{'scene':<22}{'start':>7}{'end':>7}  query")
    for s in SCENES:
        print(f"{s.name:<22}{s.start:>6.0f}s{s.end:>6.0f}s  {s.query or '-'}")


if __name__ == "__main__":
    main()
