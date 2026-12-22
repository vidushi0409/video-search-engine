"""Choose min-text-score and min-image-score on the synthetic sample video, then check the choice.

The reduced step 4.2 (decided on 2026-12-22): the real-footage evaluation of DESIGN.md section 13
was not done. This script uses only the synthetic sample video, and says so in its output.

--mode tune   (the backend must run with both minimum scores at 0.0, so every search returns its
              best clip) runs the tuning queries in evaluation/queries/synthetic_tuning.csv and the
              tuning photos (the photos of step 3.2: five new drawings, five changed video frames,
              a yellow star and random noise), then chooses each minimum score by this rule,
              fixed before any result was seen:
                * a query with an answer whose top clip is right should be shown: score >= t;
                * a query without an answer should give "No good match": score < t;
                * a query with an answer whose top clip is wrong is reported, but does not count
                  (no threshold can make it right);
                * t is the value with the most right decisions; among equally good values, the
                  one farthest from every score (the middle of the widest gap), rounded to 0.001.
--mode check  (the backend runs with the chosen minimum scores) runs evaluation/queries/
              synthetic_check.csv and new check photos once, and reports what the user would see.

Usage (backend on 127.0.0.1:8080, the AI service running, the sample video uploaded and COMPLETED;
password of --email in VS_PASSWORD or typed when asked):
    python evaluation/tune_min_scores.py --mode tune --email asha@example.com --video-id 2 \
        --save evaluation/results/min_scores_tuning_synthetic.txt
"""

import argparse
import csv
import sys
from pathlib import Path

from PIL import Image, ImageDraw

from api_client import ApiClient
from api_image_search_check import FRAME_AT, changed_frame, drawing, font, jpeg, noise
from api_image_search_check import search as photo_search

REPO = Path(__file__).resolve().parent.parent
QUERIES = REPO / "evaluation" / "queries"
SCENE_TIMES = {"red_circle": (15, 30), "blue_square": (30, 45), "green_triangle": (45, 60),
               "stop_word": (60, 75), "small_moving_object": (120, 140)}
TOP_K = 5
OUT: list[str] = []


def say(line: str = "") -> None:
    print(line, flush=True)
    OUT.append(line)


def overlaps(clip: dict, answer: tuple[float, float] | None) -> bool:
    return answer is not None and clip["startSec"] < answer[1] and answer[0] < clip["endSec"]


def read_queries(name: str) -> list[tuple[str, tuple[float, float] | None]]:
    rows = []
    with (QUERIES / name).open(encoding="utf-8") as f:
        for r in csv.DictReader(f):
            answer = (float(r["start_sec"]), float(r["end_sec"])) if r["start_sec"] else None
            rows.append((r["query_text"], answer))
    return rows


# ---------- photos for the check set: drawn differently from the tuning photos ----------

def check_photo(kind: str) -> Image.Image:
    im = Image.new("RGB", (400, 300), "white")
    d = ImageDraw.Draw(im)
    if kind == "red_circle":                       # small, off-centre, light grey background
        im.paste((200, 200, 200), (0, 0, 400, 300))
        d.ellipse((260, 40, 340, 120), fill=(200, 20, 20))
    elif kind == "blue_square":                    # turned 20 degrees, beige background
        tile = Image.new("RGBA", (150, 150), (40, 70, 200, 255)).rotate(20, expand=True)
        im.paste((235, 225, 200), (0, 0, 400, 300))
        im.paste(tile, (120, 60), tile)
    elif kind == "green_triangle":                 # small, top left, blue-grey background
        im.paste((190, 200, 210), (0, 0, 400, 300))
        d.polygon([(90, 30), (160, 140), (20, 140)], fill=(20, 150, 50))
    elif kind == "stop_word":                      # red letters on white
        d.text((200, 150), "STOP", fill=(200, 0, 0), font=font(90), anchor="mm")
    elif kind == "small_moving_object":            # a stick figure walking on a grey floor
        d.rectangle((0, 220, 400, 300), fill=(110, 105, 100))
        d.ellipse((190, 120, 210, 140), fill=(20, 20, 20))
        d.line((200, 140, 200, 185), fill=(20, 20, 20), width=6)
        d.line((200, 185, 185, 220), fill=(20, 20, 20), width=6)
        d.line((200, 185, 215, 220), fill=(20, 20, 20), width=6)
        d.line((200, 150, 185, 175), fill=(20, 20, 20), width=5)
        d.line((200, 150, 218, 170), fill=(20, 20, 20), width=5)
    elif kind == "checkerboard":
        for y in range(0, 300, 25):
            for x in range(0, 400, 25):
                if (x // 25 + y // 25) % 2 == 0:
                    d.rectangle((x, y, x + 24, y + 24), fill=(0, 0, 0))
    elif kind == "purple_heart":
        d.ellipse((110, 60, 210, 160), fill=(130, 40, 160))
        d.ellipse((190, 60, 290, 160), fill=(130, 40, 160))
        d.polygon([(113, 125), (287, 125), (200, 250)], fill=(130, 40, 160))
    elif kind == "sky":
        for y in range(300):
            shade = int(255 * y / 299)
            d.line((0, y, 400, y), fill=(80 + shade * 175 // 255, 150 + shade * 105 // 255, 230 + shade * 25 // 255))
    return im


def tuning_photos():
    photos = []
    for scene, answer in SCENE_TIMES.items():
        photos.append((f"new drawing: {scene}", jpeg(drawing(scene)), answer))
    for scene, answer in SCENE_TIMES.items():
        photos.append((f"changed frame: {scene}", jpeg(changed_frame(FRAME_AT[scene]), quality=60), answer))
    photos.append(("absent: yellow star", jpeg(drawing("yellow_star")), None))
    photos.append(("absent: random noise", jpeg(noise()), None))
    return photos


def check_photos():
    photos = [(f"other drawing: {scene}", jpeg(check_photo(scene)), answer) for scene, answer in SCENE_TIMES.items()]
    for kind in ("checkerboard", "purple_heart", "sky"):
        photos.append((f"absent: {kind.replace('_', ' ')}", jpeg(check_photo(kind)), None))
    return photos


# ---------- running and choosing ----------

def run(label: str, answer, result: dict) -> dict:
    clips = result["clips"]
    top = clips[0] if clips else None
    row = {"label": label, "answer": answer, "score": top["score"] if top else None,
           "top_right": bool(top) and overlaps(top, answer),
           "in_top5": any(overlaps(c, answer) for c in clips[:TOP_K]),
           "no_match": result["noGoodMatch"], "ms": result["latencyMs"]}
    where = f"top {top['startSec']:g}-{top['endSec']:g} s, score {top['score']:.4f}" if top else "no clip"
    want = f"answer {answer[0]:g}-{answer[1]:g} s" if answer else "no answer"
    if answer is None:
        verdict = "right: No good match" if row["no_match"] else "WRONG: a clip is shown"
    elif row["no_match"]:
        verdict = "WRONG: No good match"
    else:
        verdict = "right" if row["top_right"] else ("top clip wrong, right one in top 5" if row["in_top5"] else "WRONG clip")
    say(f"  {label[:44]:<44} {want:<18} {where:<34} {verdict}")
    return row


def choose(rows: list[dict]) -> tuple[float, str]:
    keep = sorted(r["score"] for r in rows if r["answer"] and r["top_right"])
    drop = sorted(r["score"] for r in rows if r["answer"] is None)
    scores = sorted(set(keep + drop))
    candidates = [scores[0] - 0.01] + [(a + b) / 2 for a, b in zip(scores, scores[1:])] + [scores[-1] + 0.01]

    def right(t):
        return sum(s >= t for s in keep) + sum(s < t for s in drop)

    def room(t):
        return min(abs(t - s) for s in scores)

    best = max(candidates, key=lambda t: (right(t), room(t)))
    t = round(best, 3)
    note = (f"{right(t)} of {len(keep) + len(drop)} right decisions "
            f"(answered and right: {len(keep)}, without answer: {len(drop)}); "
            f"lowest kept {min(keep):.4f}, highest absent {max(drop):.4f}")
    return t, note


def summary(rows: list[dict], kind: str) -> None:
    present = [r for r in rows if r["answer"]]
    absent = [r for r in rows if r["answer"] is None]
    shown_right = sum(1 for r in present if r["top_right"] and not r["no_match"])
    say(f"  {kind}: with an answer {len(present)}: top clip right and shown {shown_right}, "
        f"right clip in top {TOP_K} {sum(r['in_top5'] and not r['no_match'] for r in present)}, "
        f"'No good match' wrongly {sum(r['no_match'] for r in present)}")
    say(f"  {kind}: without an answer {len(absent)}: 'No good match' {sum(r['no_match'] for r in absent)}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--mode", choices=("tune", "check"), required=True)
    parser.add_argument("--email", required=True)
    parser.add_argument("--video-id", type=int, required=True)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--save", type=Path)
    args = parser.parse_args()
    sys.stdout.reconfigure(encoding="utf-8")

    client = ApiClient(args.base_url)
    client.login(args.email)
    tune = args.mode == "tune"
    say(f"{'Tuning' if tune else 'Check'} on the SYNTHETIC sample video only (video {args.video_id}), "
        f"top {TOP_K} clips per search")
    say("")

    say(f"Text queries ({'synthetic_tuning.csv' if tune else 'synthetic_check.csv'}):")
    text_rows = [run(q, answer, client.post_json("/api/search", {"query": q, "videoIds": [args.video_id], "topK": TOP_K}))
                 for q, answer in read_queries("synthetic_tuning.csv" if tune else "synthetic_check.csv")]
    say("")
    say("Photos:")
    photo_rows = [run(label, answer, photo_search(client, photo, args.video_id, TOP_K))
                  for label, photo, answer in (tuning_photos() if tune else check_photos())]
    say("")
    summary(text_rows, "text")
    summary(photo_rows, "photos")
    say("")

    if tune:
        if any(r["no_match"] for r in text_rows + photo_rows):
            say("A search said 'No good match': the backend's minimum scores are not 0.0, so this is not a tuning run.")
            return 1
        t_text, note_text = choose(text_rows)
        t_image, note_image = choose(photo_rows)
        say(f"Chosen min-text-score:  {t_text:.3f}   ({note_text})")
        say(f"Chosen min-image-score: {t_image:.3f}   ({note_image})")

    if args.save:
        args.save.write_text("\n".join(OUT) + "\n", encoding="utf-8")
        print(f"\nSaved to {args.save}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
