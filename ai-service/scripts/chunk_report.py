"""Run chunk reading and frame skipping over a whole video and report what was kept.

    python scripts/chunk_report.py                      # the sample video
    python scripts/chunk_report.py path/to/video.mp4 --save results.txt

For every chunk it prints how many frames were sampled and kept, and the time of each kept
frame, so you can check by eye that nothing important was skipped.
"""

import argparse
import csv
import math
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))   # so "import app..." works

from app.config import DEDUP_THRESHOLD, KEEP_EVERY_SEC, SAMPLE_FPS, STORAGE_DIR
from app.frames import block_difference, select_frames, small_gray
from app.video import probe, read_chunk

CHUNK_SEC = 60.0


def report(video: Path, threshold: float = DEDUP_THRESHOLD) -> list[str]:
    info = probe(video)
    lines = [f"Video: {video.name}  ({info.duration_sec:.1f} s, {info.width}x{info.height})",
             f"Settings: {SAMPLE_FPS:g} frame/s, threshold {threshold}, "
             f"keep every {KEEP_EVERY_SEC} s, {CHUNK_SEC:g} s chunks", ""]
    total_sampled = total_kept = 0
    diffs_at: dict[float, float] = {}      # second t -> difference between frames t-1 and t
    started = time.perf_counter()
    for i in range(math.ceil(info.duration_sec / CHUNK_SEC)):
        start = i * CHUNK_SEC
        end = min(start + CHUNK_SEC, info.duration_sec)
        images = read_chunk(video, start, end)
        kept = select_frames(images, start, end, threshold=threshold)
        total_sampled += len(images)
        total_kept += len(kept)
        lines.append(f"Chunk {i} ({start:.0f}-{end:.0f} s): sampled {len(images)}, kept {len(kept)}")
        for frame in kept:
            lines.append(f"    {frame.start_sec:6.1f} - {frame.end_sec:6.1f} s")
        # Largest frame-to-frame change in this chunk, to see how close we are to the threshold
        smalls = [small_gray(im) for im in images]
        diffs = [block_difference(a, b) for a, b in zip(smalls[1:], smalls)]
        diffs_at.update({start + (j + 1) / SAMPLE_FPS: d for j, d in enumerate(diffs)})
        if diffs:
            lines.append(f"    neighbour differences: min {min(diffs):.4f}, "
                         f"median {sorted(diffs)[len(diffs) // 2]:.4f}, max {max(diffs):.4f}")
    elapsed = time.perf_counter() - started
    lines += ["", f"Total: sampled {total_sampled}, kept {total_kept} "
                  f"({100 * (1 - total_kept / total_sampled):.0f}% fewer frames), "
                  f"took {elapsed:.1f} s"]
    lines += scene_lines(video, diffs_at)
    return lines


def scene_lines(video: Path, diffs_at: dict[float, float]) -> list[str]:
    """If a <video>_scenes.csv answer key exists (the sample video has one), show the range of
    neighbour differences inside each scene. Pairs that cross a scene change are left out."""
    scenes_csv = video.with_name(video.stem + "_scenes.csv")
    if not scenes_csv.exists():
        return []
    lines = ["", f"Neighbour differences per scene ({scenes_csv.name}):"]
    with open(scenes_csv, encoding="utf-8") as f:
        for row in csv.DictReader(f):
            start, end = float(row["start_sec"]), float(row["end_sec"])
            inside = [d for t, d in diffs_at.items() if start < t < end]
            if inside:
                lines.append(f"    {row['scene']:<22} {len(inside):3d} pairs: "
                             f"min {min(inside):.4f}, max {max(inside):.4f}")
    return lines


def main() -> None:
    parser = argparse.ArgumentParser(description="Frame-skipping report for one video")
    parser.add_argument("video", type=Path, nargs="?",
                        default=STORAGE_DIR / "videos" / "sample.mp4")
    parser.add_argument("--threshold", type=float, default=DEDUP_THRESHOLD)
    parser.add_argument("--save", type=Path, help="also write the report to this file")
    args = parser.parse_args()

    lines = report(args.video, args.threshold)
    print("\n".join(lines))
    if args.save:
        args.save.parent.mkdir(parents=True, exist_ok=True)
        args.save.write_text("\n".join(lines) + "\n", encoding="utf-8")
        print(f"\nSaved to {args.save}")


if __name__ == "__main__":
    main()
