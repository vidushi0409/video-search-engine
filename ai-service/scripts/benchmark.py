"""Measure processing speed, peak memory and search quality for SigLIP 2 models (step 1.6).

    python scripts/benchmark.py                          # B/16 and B/32 on the sample video
    python scripts/benchmark.py --save ../evaluation/results/benchmark_b16_vs_b32.txt

Each model runs in its own Python process, so the peak memory of one model is not mixed up
with the other. For each model it measures:

  - load time and peak memory of the process
  - embedding speed (seconds per frame, batches of BATCH_SIZE)
  - the full pipeline on the video: read chunk, skip frames, embed kept frames
  - the worst case: a busy video where every sampled frame is kept (60 frames per minute)
  - quality on the sample queries: is the top result right, and how far ahead of the best
    wrong frame is the best right frame
"""

import argparse
import json
import math
import platform
import subprocess
import sys
import time
from pathlib import Path

import numpy as np

AI_SERVICE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(AI_SERVICE))          # so "import app..." works from any folder
MODELS = {
    "B/16": "hf-hub:timm/ViT-B-16-SigLIP2",
    "B/32": "hf-hub:timm/ViT-B-32-SigLIP2-256",
}
CHUNK_SEC = 60.0


def peak_memory_mb() -> float:
    """Highest memory this process has used so far (peak working set / max RSS), in MB."""
    if platform.system() == "Windows":
        import ctypes
        from ctypes import wintypes

        class Counters(ctypes.Structure):
            _fields_ = [("cb", wintypes.DWORD), ("PageFaultCount", wintypes.DWORD),
                        ("PeakWorkingSetSize", ctypes.c_size_t),
                        ("WorkingSetSize", ctypes.c_size_t),
                        ("QuotaPeakPagedPoolUsage", ctypes.c_size_t),
                        ("QuotaPagedPoolUsage", ctypes.c_size_t),
                        ("QuotaPeakNonPagedPoolUsage", ctypes.c_size_t),
                        ("QuotaNonPagedPoolUsage", ctypes.c_size_t),
                        ("PagefileUsage", ctypes.c_size_t),
                        ("PeakPagefileUsage", ctypes.c_size_t)]
        counters = Counters()
        counters.cb = ctypes.sizeof(Counters)
        # Declare the types: without this, ctypes passes the process handle as a 32-bit number
        # on 64-bit Windows, the call fails silently, and the result is 0.
        kernel32, psapi = ctypes.WinDLL("kernel32"), ctypes.WinDLL("psapi")
        kernel32.GetCurrentProcess.restype = wintypes.HANDLE
        psapi.GetProcessMemoryInfo.argtypes = [wintypes.HANDLE, ctypes.POINTER(Counters),
                                               wintypes.DWORD]
        psapi.GetProcessMemoryInfo.restype = wintypes.BOOL
        if not psapi.GetProcessMemoryInfo(kernel32.GetCurrentProcess(), ctypes.byref(counters),
                                          counters.cb):
            raise OSError(ctypes.get_last_error(), "GetProcessMemoryInfo failed")
        return counters.PeakWorkingSetSize / 2**20
    import resource
    peak = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    return peak / 2**20 if platform.system() == "Darwin" else peak / 2**10   # bytes vs KB


def measure_one(model_name: str, video: Path) -> dict:
    """All measurements for one model, in this process."""
    from app.config import BATCH_SIZE
    from app.embeddings import Embedder
    from app.frames import select_frames
    from app.video import probe, read_chunk
    from scripts.demo_search import load_scenes

    result = {"model": model_name, "batch_size": BATCH_SIZE}
    embedder = Embedder(model_name)
    result.update(device=embedder.device, dim=embedder.dim,
                  load_sec=embedder.load_seconds, memory_after_load_mb=peak_memory_mb())

    duration = probe(video).duration_sec
    times, parts = [], []
    sampled = 0
    read_sec = embed_sec = 0.0
    first_chunk_images = None
    for i in range(math.ceil(duration / CHUNK_SEC)):
        start, end = i * CHUNK_SEC, min((i + 1) * CHUNK_SEC, duration)
        t0 = time.perf_counter()
        images = read_chunk(video, start, end)
        kept = select_frames(images, start, end)
        t1 = time.perf_counter()
        parts.append(embedder.embed_images([k.image for k in kept]))
        embed_sec += time.perf_counter() - t1
        read_sec += t1 - t0
        sampled += len(images)
        times += [(k.start_sec, k.end_sec) for k in kept]
        if first_chunk_images is None:
            first_chunk_images = images
    embeddings = np.concatenate(parts)
    minutes = duration / 60
    result.update(video_sec=duration, frames_sampled=sampled, frames_kept=len(times),
                  read_and_skip_sec=read_sec, embed_sec=embed_sec,
                  sec_per_frame=embed_sec / len(times),
                  pipeline_sec_per_video_min=(read_sec + embed_sec) / minutes)

    # Worst case: every one of 60 sampled frames in a minute is kept and embedded.
    t0 = time.perf_counter()
    embedder.embed_images(first_chunk_images)
    worst_embed = time.perf_counter() - t0
    result.update(worst_case_embed_sec_per_video_min=worst_embed * 60 / len(first_chunk_images),
                  worst_case_sec_per_video_min=worst_embed * 60 / len(first_chunk_images)
                  + read_sec / minutes)

    # Quality on the sample queries
    quality = []
    for scene in load_scenes(video):
        if not scene["query"]:
            continue
        scores = embeddings @ embedder.embed_text(scene["query"])
        right = np.array([s < scene["end_sec"] and e > scene["start_sec"] for s, e in times])
        best = int(np.argmax(scores))
        quality.append({"query": scene["query"], "top1_right": bool(right[best]),
                        "best_right": float(scores[right].max()),
                        "best_wrong": float(scores[~right].max())})
    t0 = time.perf_counter()
    for _ in range(20):
        embedder.embed_text("a person carrying a backpack")
    result.update(quality=quality, text_query_ms=(time.perf_counter() - t0) / 20 * 1000,
                  peak_memory_mb=peak_memory_mb())
    return result


def report(results: list[dict], video: Path) -> list[str]:
    import os
    lines = [f"Benchmark on {video.name}, {platform.processor() or platform.machine()}, "
             f"{os.cpu_count()} logical CPUs, device {results[0]['device']}", ""]
    labels = [label for label in MODELS if any(r["model"] == MODELS[label] for r in results)]
    rows = [
        ("Embedding size", lambda r: f"{r['dim']}"),
        ("Model load time", lambda r: f"{r['load_sec']:.1f} s"),
        ("Peak memory (whole process)", lambda r: f"{r['peak_memory_mb']:.0f} MB"),
        ("Embedding speed", lambda r: f"{r['sec_per_frame']:.3f} s per frame"),
        ("Text query", lambda r: f"{r['text_query_ms']:.0f} ms"),
        ("Frames kept / sampled", lambda r: f"{r['frames_kept']} / {r['frames_sampled']}"),
        ("Sample video: work per minute", lambda r: f"{r['pipeline_sec_per_video_min']:.1f} s"),
        ("Worst case: work per minute", lambda r: f"{r['worst_case_sec_per_video_min']:.1f} s"),
        ("Worst case: 1 hour of video", lambda r: f"{r['worst_case_sec_per_video_min']:.0f} min"),
        ("Top result right", lambda r: f"{sum(q['top1_right'] for q in r['quality'])} of "
                                       f"{len(r['quality'])} queries"),
        ("Smallest lead of right over wrong",
         lambda r: f"{min(q['best_right'] - q['best_wrong'] for q in r['quality']):.3f}"),
    ]
    by_label = {label: next(r for r in results if r["model"] == MODELS[label]) for label in labels}
    lines.append(f"{'':34}" + "".join(f"{label:>22}" for label in labels))
    for name, fmt in rows:
        lines.append(f"{name:34}" + "".join(f"{fmt(by_label[label]):>22}" for label in labels))
    lines += ["", "Per query: best right score / best wrong score"]
    for i, q in enumerate(by_label[labels[0]]["quality"]):
        cells = "".join(f"{by_label[l]['quality'][i]['best_right']:>11.3f} /"
                        f"{by_label[l]['quality'][i]['best_wrong']:>7.3f}  " for l in labels)
        lines.append(f"  {q['query']:32}{cells}")
    lines += ["", "Worst case = a busy video where all 60 sampled frames of every minute are kept."]
    return lines


def main() -> None:
    parser = argparse.ArgumentParser(description="SigLIP 2 B/16 vs B/32 benchmark")
    parser.add_argument("video", type=Path, nargs="?", default=None)
    parser.add_argument("--models", nargs="+", default=list(MODELS), choices=list(MODELS))
    parser.add_argument("--save", type=Path)
    parser.add_argument("--one", help=argparse.SUPPRESS)      # internal: measure one model
    args = parser.parse_args()

    from app.config import STORAGE_DIR
    video = args.video or STORAGE_DIR / "videos" / "sample.mp4"

    if args.one:                                              # child process
        print("RESULT " + json.dumps(measure_one(MODELS[args.one], video)))
        return

    results = []
    for label in args.models:
        print(f"Measuring {label} in a separate process ...", flush=True)
        child = subprocess.run([sys.executable, __file__, str(video), "--one", label],
                               capture_output=True, text=True, cwd=AI_SERVICE)
        line = next((l for l in child.stdout.splitlines() if l.startswith("RESULT ")), None)
        if child.returncode != 0 or line is None:
            sys.exit(f"{label} failed:\n{child.stderr[-2000:]}")
        results.append(json.loads(line[len("RESULT "):]))

    lines = report(results, video)
    print("\n" + "\n".join(lines))
    if args.save:
        args.save.parent.mkdir(parents=True, exist_ok=True)
        args.save.write_text("\n".join(lines) + "\n", encoding="utf-8")
        (args.save.with_suffix(".json")).write_text(json.dumps(results, indent=2), encoding="utf-8")
        print(f"\nSaved to {args.save} and {args.save.with_suffix('.json').name}")


if __name__ == "__main__":
    main()
