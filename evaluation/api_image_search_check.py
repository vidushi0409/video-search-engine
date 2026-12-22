"""Search the sample video with photos through the whole running system (Spring Boot + AI service).

Three kinds of query photo, all made by this script (the same every run):
  * changed frames: a frame of the video itself, cropped, brighter, turned 3 degrees and saved
    as a low-quality JPEG, roughly like a phone photo of a screen;
  * new drawings: the scene's object drawn fresh on a white background, never in the video;
  * absent: a yellow star and random noise, which are not in the video.
Each photo goes to POST /api/search/image and the top clips are marked right or wrong with the
known scene times in storage/videos/sample_scenes.csv.

A sanity check on the synthetic sample video, not the evaluation of section 13 of the design.
Nothing is tuned here.

Usage (the backend on 127.0.0.1:8080, the sample video uploaded and COMPLETED, FFmpeg on PATH; the
password of --email in the environment variable VS_PASSWORD, or typed when asked):
    python evaluation/api_image_search_check.py --email asha@example.com --video-id 1 \
        --save evaluation/results/api_image_search_sample_video.txt [--photos-dir DIR]
"""

import argparse
import csv
import io
import random
import shutil
import subprocess
import sys
import uuid
from pathlib import Path

from PIL import Image, ImageDraw, ImageEnhance, ImageFont

from api_client import ApiClient

REPO = Path(__file__).resolve().parent.parent
VIDEO = REPO / "storage" / "videos" / "sample.mp4"
SCENES = REPO / "storage" / "videos" / "sample_scenes.csv"
FRAME_AT = {"red_circle": 22, "blue_square": 37, "green_triangle": 52, "stop_word": 67,
            "small_moving_object": 130}


def search(client: ApiClient, photo: bytes, video_id: int, top_k: int) -> dict:
    """POST the photo as the multipart field "file", like a browser form."""
    boundary = uuid.uuid4().hex
    body = io.BytesIO()
    for name, value in (("videoIds", str(video_id)), ("topK", str(top_k))):
        body.write(f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'.encode())
    body.write(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="query.jpg"\r\n'
               f"Content-Type: image/jpeg\r\n\r\n".encode())
    body.write(photo)
    body.write(f"\r\n--{boundary}--\r\n".encode())
    return client.request("POST", "/api/search/image", body.getvalue(),
                          f"multipart/form-data; boundary={boundary}")


def jpeg(image: Image.Image, quality: int = 85) -> bytes:
    out = io.BytesIO()
    image.convert("RGB").save(out, "JPEG", quality=quality)
    return out.getvalue()


def video_frame(second: float) -> Image.Image:
    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg is None:
        sys.exit("FFmpeg is not on PATH")
    png = subprocess.run([ffmpeg, "-v", "error", "-ss", str(second), "-i", str(VIDEO), "-frames:v", "1",
                          "-f", "image2pipe", "-vcodec", "png", "-"], capture_output=True, check=True).stdout
    return Image.open(io.BytesIO(png)).convert("RGB")


def changed_frame(second: float) -> Image.Image:
    """Cropped to the middle 80%, 480 px wide, 25% brighter, turned 3 degrees."""
    im = video_frame(second)
    w, h = im.size
    im = im.crop((int(w * .1), int(h * .1), int(w * .9), int(h * .9))).resize((480, 216))
    im = ImageEnhance.Brightness(im).enhance(1.25)
    return im.rotate(3, expand=False, fillcolor=(255, 255, 255))


def font(size: int):
    for name in ("arialbd.ttf", "DejaVuSans-Bold.ttf"):
        try:
            return ImageFont.truetype(name, size)
        except OSError:
            pass
    return ImageFont.load_default(size=size)


def drawing(scene: str) -> Image.Image:
    """The scene's object drawn fresh: other size, place and background than in the video."""
    im = Image.new("RGB", (400, 300), "white")
    d = ImageDraw.Draw(im)
    if scene == "red_circle":
        d.ellipse((60, 40, 280, 260), fill=(220, 30, 30))
    elif scene == "blue_square":
        d.rectangle((150, 60, 330, 240), fill=(30, 60, 220))
    elif scene == "green_triangle":
        d.polygon([(200, 30), (360, 270), (40, 270)], fill=(30, 170, 60))
    elif scene == "stop_word":
        d.text((200, 150), "STOP", fill=(0, 0, 0), font=font(110), anchor="mm")
    elif scene == "small_moving_object":
        d.rectangle((0, 230, 400, 300), fill=(120, 120, 120))          # a floor
        d.ellipse((186, 150, 202, 166), fill=(30, 30, 30))             # head
        d.rectangle((184, 166, 204, 230), fill=(30, 30, 30))           # body
    elif scene == "yellow_star":
        d.polygon([(200, 30), (235, 120), (330, 120), (255, 175), (285, 270),
                   (200, 215), (115, 270), (145, 175), (70, 120), (165, 120)], fill=(240, 200, 20))
    return im


def noise() -> Image.Image:
    rng = random.Random(7)
    return Image.frombytes("RGB", (320, 180), bytes(rng.randrange(256) for _ in range(320 * 180 * 3)))


def scene_at(scenes: list[dict], start: float, end: float) -> str:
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
    parser.add_argument("--photos-dir", type=Path, help="also save the query photos here")
    args = parser.parse_args()

    client = ApiClient(args.base_url)
    client.login(args.email)

    with open(SCENES, newline="", encoding="utf-8") as f:
        scenes = {s["scene"]: s for s in csv.DictReader(f)}

    lines = [f"POST /api/search/image on video {args.video_id} (sample.mp4), top {args.top} clips per photo", ""]
    top_right, total, latencies = {}, {}, []
    groups = [("changed frame", lambda s: changed_frame(FRAME_AT[s]), 60),
              ("new drawing", drawing, 85)]
    for group, make, quality in groups:
        lines.append(f"== {group} ==")
        top_right[group], total[group] = 0, 0
        for scene in FRAME_AT:
            photo = make(scene)
            if args.photos_dir:
                args.photos_dir.mkdir(parents=True, exist_ok=True)
                photo.save(args.photos_dir / f"{group.replace(' ', '_')}_{scene}.jpg", quality=quality)
            answer = (float(scenes[scene]["start_sec"]), float(scenes[scene]["end_sec"]))
            result = search(client, jpeg(photo, quality), args.video_id, args.top)
            latencies.append(result["latencyMs"])
            total[group] += 1
            lines.append(f"Photo: {scene}   (answer: {answer[0]:g}-{answer[1]:g} s)   {result['latencyMs']} ms")
            for i, clip in enumerate(result["clips"], 1):
                inside = max(0.0, min(clip["endSec"], answer[1]) - max(clip["startSec"], answer[0]))
                length = clip["endSec"] - clip["startSec"]
                if i == 1 and inside > 0:
                    top_right[group] += 1
                label = (f"right ({inside:g} of {length:g} s inside the answer)" if inside > 0
                         else f"wrong ({scene_at(list(scenes.values()), clip['startSec'], clip['endSec'])})")
                lines.append(f"  {i}. {clip['startSec']:7.1f} - {clip['endSec']:7.1f} s   "
                             f"score {clip['score']:.4f}  {label}")
            lines.append("")

    lines.append("== photos of things that are not in the video ==")
    for name, photo in (("yellow star drawing", drawing("yellow_star")), ("random noise", noise())):
        if args.photos_dir:
            photo.save(args.photos_dir / f"absent_{name.replace(' ', '_')}.jpg", quality=85)
        result = search(client, jpeg(photo), args.video_id, 1)
        latencies.append(result["latencyMs"])
        clip = result["clips"][0] if result["clips"] else None
        best = (f"best clip {clip['startSec']:g}-{clip['endSec']:g} s "
                f"({scene_at(list(scenes.values()), clip['startSec'], clip['endSec'])}), score {clip['score']:.4f}"
                if clip else "no clip")
        lines.append(f"  {name}: {best}, noGoodMatch={result['noGoodMatch']}, {result['latencyMs']} ms")
    lines.append("")

    for group in top_right:
        lines.append(f"Top clip right, {group}: {top_right[group]} of {total[group]} photos")
    ordered = sorted(latencies)
    lines.append(f"Search latency (photo embedding + database + clips): {ordered[0]}-{ordered[-1]} ms, "
                 f"median {ordered[len(ordered) // 2]} ms")

    text = "\n".join(lines)
    print(text)
    if args.save:
        args.save.parent.mkdir(parents=True, exist_ok=True)
        args.save.write_text(text + "\n", encoding="utf-8")
        print(f"\nSaved to {args.save}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
