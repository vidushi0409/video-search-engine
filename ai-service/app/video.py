"""Everything that touches video files, done with FFmpeg (DESIGN.md section 8.2).

    probe(path)             -> duration and formats
    make_playable(path, out)-> an MP4 that browsers can play (converts only if needed)
    read_chunk(path, s, e)  -> 1 frame per second between s and e, as small PIL images

Every FFmpeg command is passed to subprocess as a list, never as one string, so no shell
reads it and a strange file name can never run as a command.
"""

import json
import subprocess
import tempfile
from dataclasses import dataclass
from pathlib import Path

from PIL import Image

from app.config import FFMPEG, FFPROBE, FRAME_WIDTH, SAMPLE_FPS, VIDEO_ENCODER


class VideoError(Exception):
    """The file is missing, is not a video, or FFmpeg failed on it."""


@dataclass(frozen=True)
class VideoInfo:
    duration_sec: float
    video_codec: str
    pix_fmt: str
    width: int
    height: int
    audio_codec: str | None    # None = the video has no sound


def _run(command: list[str]) -> subprocess.CompletedProcess:
    try:
        result = subprocess.run(command, capture_output=True, text=True)
    except FileNotFoundError:
        raise VideoError(f"{command[0]} was not found. Is FFmpeg installed and on PATH?")
    if result.returncode != 0:
        raise VideoError(f"{Path(command[0]).name} failed: {result.stderr.strip()[-500:]}")
    return result


def probe(path: Path) -> VideoInfo:
    """Read a video's duration and formats with ffprobe."""
    path = Path(path)
    if not path.is_file():
        raise VideoError(f"File not found: {path}")
    out = _run([FFPROBE, "-v", "error", "-print_format", "json",
                "-show_format", "-show_streams", str(path)]).stdout
    data = json.loads(out)
    streams = data.get("streams", [])
    video = next((s for s in streams if s.get("codec_type") == "video"), None)
    if video is None or "duration" not in data.get("format", {}):
        raise VideoError(f"Not a video file: {path.name}")
    audio = next((s for s in streams if s.get("codec_type") == "audio"), None)
    return VideoInfo(
        duration_sec=float(data["format"]["duration"]),
        video_codec=video.get("codec_name", ""),
        pix_fmt=video.get("pix_fmt", ""),
        width=int(video.get("width", 0)),
        height=int(video.get("height", 0)),
        audio_codec=audio.get("codec_name") if audio else None,
    )


def is_playable(path: Path, info: VideoInfo) -> bool:
    """True if every browser can play the file as it is: an .mp4 with H.264 video in
    8-bit 4:2:0 colour, and AAC sound or no sound.

    The extension is checked because ffprobe reports MP4 and MOV as the same format."""
    return (Path(path).suffix.lower() == ".mp4"
            and info.video_codec == "h264"
            and info.pix_fmt == "yuv420p"
            and info.audio_codec in (None, "aac"))


def make_playable(path: Path, out_path: Path) -> Path:
    """Return a path to a browser-playable MP4: `path` itself if it already is one,
    otherwise `out_path`, after converting."""
    path, out_path = Path(path), Path(out_path)
    info = probe(path)
    if is_playable(path, info):
        return path

    out_path.parent.mkdir(parents=True, exist_ok=True)
    # Write to a temporary name first and rename at the end, so a crash halfway never
    # leaves a broken file that looks finished.
    partial = out_path.with_name(out_path.stem + ".partial.mp4")
    audio = ["-c:a", "aac", "-b:a", "128k"] if info.audio_codec else ["-an"]
    _run([FFMPEG, "-y", "-v", "error", "-i", str(path),
          "-map", "0:v:0", "-map", "0:a:0?",                 # first video and audio only
          "-c:v", VIDEO_ENCODER, "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p",
          *audio, "-movflags", "+faststart", str(partial)])
    partial.replace(out_path)
    return out_path


def read_chunk(path: Path, start_sec: float, end_sec: float,
               fps: float = SAMPLE_FPS, width: int = FRAME_WIDTH) -> list[Image.Image]:
    """Return frames from start_sec to end_sec, `fps` per second, `width` pixels wide.

    Image i shows the video at about start_sec + i / fps (accurate to about one frame).
    Only this one chunk is ever in memory."""
    path = Path(path)
    if not path.is_file():
        raise VideoError(f"File not found: {path}")
    if end_sec <= start_sec:
        raise ValueError(f"end_sec ({end_sec}) must be after start_sec ({start_sec})")
    expected = round((end_sec - start_sec) * fps)

    with tempfile.TemporaryDirectory(prefix="chunk_") as tmp:
        _run([FFMPEG, "-v", "error",
              "-ss", f"{start_sec:.3f}", "-t", f"{end_sec - start_sec:.3f}", "-i", str(path),
              "-vf", f"fps={fps},scale={width}:-2",            # -2: keep the shape, even height
              "-q:v", "2",                                     # high-quality JPEGs
              str(Path(tmp) / "%05d.jpg")])
        files = sorted(Path(tmp).glob("*.jpg"))[:expected]     # FFmpeg may add one extra
        images = []
        for file in files:
            with Image.open(file) as im:
                images.append(im.convert("RGB"))               # loads it, so the file can go
    return images
