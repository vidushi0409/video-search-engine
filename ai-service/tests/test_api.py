"""Tests for the five endpoints, against a temporary storage folder.

TestClient is used without `with`, so the start-up model loading is skipped and the model is
only loaded by the tests that need it (and skipped when it is not downloaded)."""

import io
import shutil
import subprocess

import numpy as np
import pytest
from fastapi.testclient import TestClient
from PIL import Image

from app import config
from app.main import app
from scripts.make_sample_video import render_frame
from tests.conftest import needs_ffmpeg
from tests.test_embeddings import MODEL_PRESENT

needs_model = pytest.mark.skipif(not MODEL_PRESENT, reason="SigLIP 2 model not downloaded")
client = TestClient(app)


@pytest.fixture
def storage(tmp_path, monkeypatch, short_video):
    """storage/videos/1/original.mp4 (playable) and storage/videos/2/original.avi (old format)."""
    root = tmp_path / "storage"
    (root / "videos" / "1").mkdir(parents=True)
    (root / "videos" / "2").mkdir(parents=True)
    shutil.copy(short_video, root / "videos" / "1" / "original.mp4")
    subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", str(short_video), "-c:v", "mpeg4",
                    str(root / "videos" / "2" / "original.avi")], check=True)
    (tmp_path / "secret.txt").write_text("not for you")
    monkeypatch.setattr(config, "STORAGE_DIR", root)
    return root


def png_bytes(t):
    buffer = io.BytesIO()
    Image.fromarray(render_frame(t)).save(buffer, "PNG")
    return buffer.getvalue()


# ---------- /health ----------

def test_health_reports_model_and_device():
    body = client.get("/health").json()
    assert body["status"] == "ok"
    assert body["model"] == config.MODEL_NAME
    assert body["embed_dim"] == 768
    assert body["device"] in ("cpu", "cuda", "mps")


# ---------- path safety, on every endpoint that takes a path ----------

@needs_ffmpeg
@pytest.mark.parametrize("bad", ["../secret.txt", "videos/../../secret.txt",
                                 "C:/Windows/win.ini", "/etc/passwd"])
def test_paths_outside_storage_are_refused_with_400(storage, bad):
    r1 = client.post("/prepare-video", json={"video_path": bad})
    r2 = client.post("/process-chunk", json={"video_id": 1, "video_path": bad,
                                             "start_sec": 0, "end_sec": 10})
    assert r1.status_code == r2.status_code == 400
    assert "storage" in r1.json()["detail"]


@needs_ffmpeg
def test_missing_file_inside_storage_gives_404(storage):
    r = client.post("/prepare-video", json={"video_path": "videos/9/original.mp4"})
    assert r.status_code == 404


@needs_ffmpeg
def test_a_file_that_is_not_a_video_gives_422(storage):
    (storage / "videos" / "1" / "notes.mp4").write_text("not a video")
    r = client.post("/prepare-video", json={"video_path": "videos/1/notes.mp4"})
    assert r.status_code == 422


# ---------- /prepare-video ----------

@needs_ffmpeg
def test_prepare_playable_mp4_keeps_it(storage):
    body = client.post("/prepare-video", json={"video_path": "videos/1/original.mp4"}).json()
    assert body["playable_path"] == "videos/1/original.mp4"
    assert body["converted"] is False
    assert abs(body["duration_sec"] - 20.0) < 0.2


@needs_ffmpeg
def test_prepare_old_format_converts_it(storage):
    body = client.post("/prepare-video", json={"video_path": "videos/2/original.avi"}).json()
    assert body["playable_path"] == "videos/2/playable.mp4"
    assert body["converted"] is True
    assert (storage / "videos" / "2" / "playable.mp4").is_file()


# ---------- /process-chunk ----------

@pytest.mark.parametrize("times", [{"start_sec": 10, "end_sec": 10},
                                   {"start_sec": 20, "end_sec": 10},
                                   {"start_sec": -5, "end_sec": 10},
                                   {"start_sec": 0, "end_sec": 300}])
def test_process_chunk_refuses_bad_times(times):
    r = client.post("/process-chunk", json={"video_id": 1, "video_path": "videos/1/x.mp4", **times})
    assert r.status_code == 422


@needs_ffmpeg
@needs_model
def test_process_chunk_returns_frames_thumbnails_and_embeddings(storage):
    r = client.post("/process-chunk", json={"video_id": 1, "video_path": "videos/1/original.mp4",
                                            "start_sec": 10, "end_sec": 20})
    assert r.status_code == 200
    body = r.json()
    assert body["frames_sampled"] == 10
    assert [f["start_sec"] for f in body["frames"]] == [10.0, 15.0]   # red circle at 15
    assert [f["end_sec"] for f in body["frames"]] == [15.0, 20.0]
    assert body["frames_kept"] == 2
    first = body["frames"][0]
    assert first["thumbnail_path"] == "thumbnails/1/000010.jpg"
    assert len(first["embedding"]) == 768
    with Image.open(storage / first["thumbnail_path"]) as thumb:
        assert thumb.size == (320, 180)


@needs_ffmpeg
@needs_model
def test_process_chunk_twice_gives_the_same_result(storage):
    request = {"video_id": 1, "video_path": "videos/1/original.mp4", "start_sec": 0, "end_sec": 10}
    first = client.post("/process-chunk", json=request).json()
    second = client.post("/process-chunk", json=request).json()
    assert first == second


# ---------- /embed-text and /embed-image ----------

@pytest.mark.parametrize("text", ["", "x" * 501])
def test_embed_text_refuses_empty_or_huge_queries(text):
    assert client.post("/embed-text", json={"text": text}).status_code == 422


def test_embed_text_refuses_only_spaces():
    assert client.post("/embed-text", json={"text": "   "}).status_code == 422


@needs_model
def test_embed_text_gives_768_numbers_of_length_1():
    body = client.post("/embed-text", json={"text": "a red circle"}).json()
    assert body["dim"] == 768
    assert abs(np.linalg.norm(body["embedding"]) - 1) < 1e-4


@needs_model
def test_embed_image_matches_the_right_description():
    image = client.post("/embed-image", files={"file": ("red.png", png_bytes(20), "image/png")})
    assert image.status_code == 200
    v = np.array(image.json()["embedding"])
    red = np.array(client.post("/embed-text", json={"text": "a red circle"}).json()["embedding"])
    blue = np.array(client.post("/embed-text", json={"text": "a blue square"}).json()["embedding"])
    assert v @ red > v @ blue


def test_embed_image_refuses_a_file_that_is_not_an_image():
    r = client.post("/embed-image", files={"file": ("x.png", b"not an image", "image/png")})
    assert r.status_code == 400
