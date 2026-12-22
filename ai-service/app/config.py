"""Settings for the AI service (DESIGN.md section 8.1)."""

import os
import platform
from pathlib import Path

# --- Model (used from step 1.4) ---
MODEL_NAME = "hf-hub:timm/ViT-B-16-SigLIP2"   # lighter: hf-hub:timm/ViT-B-32-SigLIP2-256
EMBED_DIM = 768
BATCH_SIZE = 8            # safe start for 8 GB RAM

# --- Frame sampling and skipping ---
SAMPLE_FPS = 1.0          # frames taken per second of video
FRAME_WIDTH = 640         # frames are shrunk while reading, which saves memory
DEDUP_THRESHOLD = 0.015   # higher = skip more frames (tune it)
KEEP_EVERY_SEC = 10       # always keep a frame at least this often
THUMB_WIDTH = 320

# --- Paths ---
# Found from this file's location, not from the folder the service is started in.
# VIDEOSEARCH_STORAGE can point somewhere else (tests use this).
REPO_ROOT = Path(__file__).resolve().parents[2]
STORAGE_DIR = Path(os.environ.get("VIDEOSEARCH_STORAGE", REPO_ROOT / "storage")).resolve()
# Downloaded model files (about 1.5 GB), kept inside the project folder and out of Git.
MODEL_CACHE_DIR = Path(os.environ.get("VIDEOSEARCH_MODELS", REPO_ROOT / "models")).resolve()

# --- FFmpeg ---
FFMPEG = os.environ.get("FFMPEG_BIN", "ffmpeg")
FFPROBE = os.environ.get("FFPROBE_BIN", "ffprobe")
# The Mac's video chip on macOS, the normal software encoder everywhere else.
VIDEO_ENCODER = "h264_videotoolbox" if platform.system() == "Darwin" else "libx264"
