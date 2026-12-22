"""First end-to-end search, on the command line (DESIGN.md step 1.4).

    python scripts/demo_search.py                                   # sample video, its queries
    python scripts/demo_search.py ../storage/videos/sample.mp4 "a red circle" "a blue square"

It reads the video in 60-second chunks, keeps the useful frames, embeds them with SigLIP 2,
then embeds each query and prints the best-matching moments. If the video has a
<name>_scenes.csv answer key (the sample video does), each result is marked as right or wrong.
"""

import argparse
import csv
import math
import sys
import time
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))   # so "import app..." works

from app.config import STORAGE_DIR
from app.embeddings import get_embedder
from app.frames import select_frames
from app.video import probe, read_chunk

CHUNK_SEC = 60.0


def index_video(video: Path, log=print):
    """Embed every kept frame of a video. Returns (frame times, embeddings)."""
    embedder = get_embedder()
    log(f"Model {embedder.model_name} on {embedder.device}, loaded in {embedder.load_seconds:.1f} s")
    duration = probe(video).duration_sec
    times, parts = [], []
    sampled = 0
    read_s = embed_s = 0.0
    for i in range(math.ceil(duration / CHUNK_SEC)):
        start, end = i * CHUNK_SEC, min((i + 1) * CHUNK_SEC, duration)
        t0 = time.perf_counter()
        images = read_chunk(video, start, end)
        kept = select_frames(images, start, end)
        t1 = time.perf_counter()
        parts.append(embedder.embed_images([k.image for k in kept]))
        t2 = time.perf_counter()
        read_s += t1 - t0
        embed_s += t2 - t1
        sampled += len(images)
        times += [(k.start_sec, k.end_sec) for k in kept]
        log(f"  chunk {i} ({start:.0f}-{end:.0f} s): {len(images)} sampled, {len(kept)} kept, "
            f"embedded in {t2 - t1:.1f} s")
    embeddings = np.concatenate(parts)
    per_frame = embed_s / max(len(times), 1)
    log(f"Indexed {len(times)} of {sampled} frames: reading + skipping {read_s:.1f} s, "
        f"embedding {embed_s:.1f} s ({per_frame:.2f} s per frame), "
        f"{(read_s + embed_s) / (duration / 60):.1f} s per minute of video")
    return times, embeddings


def load_scenes(video: Path) -> list[dict]:
    path = video.with_name(video.stem + "_scenes.csv")
    if not path.exists():
        return []
    with open(path, encoding="utf-8") as f:
        return [{**r, "start_sec": float(r["start_sec"]), "end_sec": float(r["end_sec"])}
                for r in csv.DictReader(f)]


def scene_name(scenes: list[dict], t: float) -> str:
    return next((s["scene"] for s in scenes if s["start_sec"] <= t < s["end_sec"]), "?")


def search(query: str, times, embeddings, top: int):
    """Rank frames by similarity to the query: a dot product, since all vectors have length 1."""
    q = get_embedder().embed_text(query)
    scores = embeddings @ q
    best = np.argsort(-scores)[:top]
    return [(times[i][0], times[i][1], float(scores[i])) for i in best]


def main() -> None:
    parser = argparse.ArgumentParser(description="Search inside one video from the command line")
    parser.add_argument("video", type=Path, nargs="?",
                        default=STORAGE_DIR / "videos" / "sample.mp4")
    parser.add_argument("queries", nargs="*", help="default: the queries in the scenes CSV")
    parser.add_argument("--top", type=int, default=5)
    parser.add_argument("--save", type=Path, help="also write the output to this file")
    args = parser.parse_args()

    lines: list[str] = []

    def log(text: str = "") -> None:
        print(text, flush=True)
        lines.append(text)

    scenes = load_scenes(args.video)
    queries = args.queries or [s["query"] for s in scenes if s["query"]]
    if not queries:
        parser.error("give at least one query")

    log(f"Video: {args.video.name}")
    times, embeddings = index_video(args.video, log)

    for query in queries:
        target = next((s for s in scenes if s["query"] == query), None)
        log()
        log(f'Query: "{query}"' + (f"   (answer: {target['start_sec']:.0f}-{target['end_sec']:.0f} s)"
                                   if target else ""))
        for rank, (start, end, score) in enumerate(search(query, times, embeddings, args.top), 1):
            mark = ""
            if target:
                hit = start < target["end_sec"] and end > target["start_sec"]
                mark = "  right" if hit else f"  wrong ({scene_name(scenes, start)})"
            log(f"  {rank}. {start:6.1f} - {end:6.1f} s   score {score:.4f}{mark}")

    if args.save:
        args.save.parent.mkdir(parents=True, exist_ok=True)
        args.save.write_text("\n".join(lines) + "\n", encoding="utf-8")
        print(f"\nSaved to {args.save}")


if __name__ == "__main__":
    main()
