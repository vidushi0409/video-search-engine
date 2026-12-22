"""The AI service: five endpoints for the Java backend (DESIGN.md section 8.5).

    uvicorn app.main:app --host 127.0.0.1 --port 8000      (from ai-service/)
    interactive docs: http://127.0.0.1:8000/docs

It listens only on 127.0.0.1, so only programs on this computer can reach it.
All paths are relative to storage/ and are refused if they lead outside it.
"""

import io
import logging
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, File, HTTPException, UploadFile
from PIL import Image, UnidentifiedImageError

from app import config
from app.embeddings import get_embedder, is_loaded, pick_device
from app.frames import select_frames
from app.paths import UnsafePathError, resolve_in_storage, to_storage_relative
from app.schemas import (EmbeddingResponse, EmbedTextRequest, FrameOut, HealthResponse,
                         PrepareVideoRequest, PrepareVideoResponse, ProcessChunkRequest,
                         ProcessChunkResponse)
from app.video import VideoError, make_playable, probe, read_chunk

log = logging.getLogger("uvicorn.error")        # uvicorn prints this logger's messages
MAX_IMAGE_BYTES = 10 * 1024 * 1024     # photos for search: up to 10 MB


@asynccontextmanager
async def lifespan(app: FastAPI):
    # Load the model before the first request, so no request has to wait 20-30 s for it.
    embedder = get_embedder()
    log.info("Model %s ready on %s (%.1f s)", embedder.model_name, embedder.device,
             embedder.load_seconds)
    yield


app = FastAPI(title="Video Search AI service", version="1.0", lifespan=lifespan)


# ---------- helpers ----------

def existing_file(relative: str) -> Path:
    """Resolve a storage path: 400 if unsafe, 404 if there is no such file."""
    try:
        path = resolve_in_storage(relative)
    except UnsafePathError as e:
        raise HTTPException(status_code=400, detail=str(e))
    if not path.is_file():
        raise HTTPException(status_code=404, detail=f"File not found: {relative}")
    return path


def thumbnail_name(t: float) -> str:
    """thumbnails/<video_id>/000060.jpg for a frame at 60 s (1 frame per second, so whole
    seconds are unique)."""
    return f"{int(round(t)):06d}.jpg"


# ---------- endpoints ----------

@app.get("/health", response_model=HealthResponse)
def health():
    """Is the service up, and with which model and device?"""
    return HealthResponse(status="ok", model=config.MODEL_NAME, device=pick_device(),
                          embed_dim=config.EMBED_DIM, model_loaded=is_loaded())


@app.post("/prepare-video", response_model=PrepareVideoResponse)
def prepare_video(request: PrepareVideoRequest):
    """Read the duration and, if browsers cannot play the file, convert it to
    playable.mp4 in the same folder."""
    original = existing_file(request.video_path)
    try:
        playable = make_playable(original, original.with_name("playable.mp4"))
        duration = probe(playable).duration_sec
    except VideoError as e:
        raise HTTPException(status_code=422, detail=str(e))
    return PrepareVideoResponse(playable_path=to_storage_relative(playable),
                                duration_sec=round(duration, 3),
                                converted=playable != original)


@app.post("/process-chunk", response_model=ProcessChunkResponse)
def process_chunk(request: ProcessChunkRequest):
    """Frames, thumbnails and embeddings for one chunk of a video.

    Running the same chunk twice gives the same result and overwrites the same thumbnails,
    so a retry is always safe."""
    video = existing_file(request.video_path)
    try:
        images = read_chunk(video, request.start_sec, request.end_sec)
    except VideoError as e:
        raise HTTPException(status_code=422, detail=str(e))
    kept = select_frames(images, request.start_sec, request.end_sec)
    vectors = get_embedder().embed_images([k.image for k in kept])

    thumb_dir = resolve_in_storage(f"thumbnails/{request.video_id}")
    thumb_dir.mkdir(parents=True, exist_ok=True)
    frames = []
    for frame, vector in zip(kept, vectors):
        thumb = thumb_dir / thumbnail_name(frame.start_sec)
        small = frame.image.copy()
        small.thumbnail((config.THUMB_WIDTH, config.THUMB_WIDTH))   # keeps the shape
        small.save(thumb, "JPEG", quality=85)
        frames.append(FrameOut(start_sec=frame.start_sec, end_sec=frame.end_sec,
                               thumbnail_path=to_storage_relative(thumb),
                               embedding=vector.tolist()))
    return ProcessChunkResponse(frames_sampled=len(images), frames_kept=len(kept), frames=frames)


@app.post("/embed-text", response_model=EmbeddingResponse)
def embed_text(request: EmbedTextRequest):
    """The embedding of a text query."""
    text = request.text.strip()
    if not text:
        raise HTTPException(status_code=422, detail="Query is empty")
    vector = get_embedder().embed_text(text)
    return EmbeddingResponse(embedding=vector.tolist(), dim=len(vector))


@app.post("/embed-image", response_model=EmbeddingResponse)
def embed_image(file: UploadFile = File(...)):
    """The embedding of an uploaded photo (search by image)."""
    data = file.file.read(MAX_IMAGE_BYTES + 1)
    if len(data) > MAX_IMAGE_BYTES:
        raise HTTPException(status_code=413, detail="Image is larger than 10 MB")
    try:
        with Image.open(io.BytesIO(data)) as im:
            image = im.convert("RGB")
    except (UnidentifiedImageError, OSError, Image.DecompressionBombError):
        raise HTTPException(status_code=400, detail="File is not a readable image")
    vector = get_embedder().embed_images([image])[0]
    return EmbeddingResponse(embedding=vector.tolist(), dim=len(vector))
