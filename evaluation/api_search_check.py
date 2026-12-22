"""Search the sample video through the whole running system (Spring Boot + AI service).

Sends each query of storage/videos/sample_scenes.csv to POST /api/search and marks every
returned clip right or wrong by comparing it with the known scene times. Also sends three
queries for things that are not in the video, to show their scores.

This is a sanity check on the synthetic sample video, not the evaluation of section 13 of
the design (that uses tuning.csv / test.csv in step 4.2). Nothing is tuned here.

Usage (the backend on 127.0.0.1:8080, the sample video uploaded and COMPLETED; the password of
--email in the environment variable VS_PASSWORD, or typed when asked):
    python evaluation/api_search_check.py --email asha@example.com --video-id 1 --save evaluation/results/api_search_sample_video.txt
"""

import argparse
import csv
import sys
from pathlib import Path

from api_client import ApiClient

REPO = Path(__file__).resolve().parent.parent
SCENES = REPO / "storage" / "videos" / "sample_scenes.csv"
ABSENT = ["an elephant", "a person riding a bicycle", "a yellow star"]   # same as Week 1


def search(client: ApiClient, query: str, video_id: int, top_k: int) -> dict:
    return client.post_json("/api/search", {"query": query, "videoIds": [video_id], "topK": top_k})


def scene_at(scenes: list[dict], start: float, end: float) -> str:
    """The scene a clip overlaps most."""
    best, overlap = "?", 0.0
    for s in scenes:
        o = min(end, float(s["end_sec"])) - max(start, float(s["start_sec"]))
        if o > overlap:
            best, overlap = s["scene"], o
    return best


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--video-id", type=int, required=True)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--email", required=True, help="log in as this user (password: VS_PASSWORD or asked)")
    parser.add_argument("--top", type=int, default=3)
    parser.add_argument("--save", type=Path, help="also write the output to this file")
    args = parser.parse_args()

    client = ApiClient(args.base_url)
    client.login(args.email)

    with open(SCENES, newline="", encoding="utf-8") as f:
        scenes = list(csv.DictReader(f))
    queries = [s for s in scenes if s["query"]]

    lines = [f"POST /api/search on video {args.video_id} (sample.mp4), top {args.top} clips per query",
             ""]
    top_right, latencies, top_inside = 0, [], []
    for s in queries:
        answer = (float(s["start_sec"]), float(s["end_sec"]))
        result = search(client, s["query"], args.video_id, args.top)
        latencies.append(result["latencyMs"])
        lines.append(f'Query: "{s["query"]}"   (answer: {answer[0]:g}-{answer[1]:g} s)   '
                     f'{result["latencyMs"]} ms')
        for i, clip in enumerate(result["clips"], 1):
            inside = max(0.0, min(clip["endSec"], answer[1]) - max(clip["startSec"], answer[0]))
            length = clip["endSec"] - clip["startSec"]
            right = inside > 0
            if i == 1 and right:
                top_right += 1
                top_inside.append(inside / length)
            label = (f"right ({inside:g} of {length:g} s inside the answer)" if right
                     else f"wrong ({scene_at(scenes, clip['startSec'], clip['endSec'])})")
            lines.append(f"  {i}. {clip['startSec']:7.1f} - {clip['endSec']:7.1f} s   "
                         f"score {clip['score']:.4f}  {label}")
        lines.append("")

    lines.append("Queries for things that are not in the video:")
    for q in ABSENT:
        result = search(client, q, args.video_id, 1)
        latencies.append(result["latencyMs"])
        best = result["clips"][0] if result["clips"] else None
        where = (f"best clip {best['startSec']:.1f}-{best['endSec']:.1f} s, score {best['score']:.4f}"
                 if best else "no clip")
        lines.append(f'  "{q}": {where}, noGoodMatch={result["noGoodMatch"]}, {result["latencyMs"]} ms')
    lines.append("")
    lines.append(f"Top clip right (overlaps the answer): {top_right} of {len(queries)} queries")
    lines.append("Share of each right top clip inside the answer: "
                 + ", ".join(f"{share:.0%}" for share in top_inside))
    lines.append(f"Search latency (embedding + database + clips): "
                 f"{min(latencies)}-{max(latencies)} ms, median {sorted(latencies)[len(latencies) // 2]} ms")

    text = "\n".join(lines)
    print(text)
    if args.save:
        args.save.write_text(text + "\n", encoding="utf-8")
        print(f"\nSaved to {args.save}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
