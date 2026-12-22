"""Shared test helpers."""

import shutil

import pytest

from scripts.make_sample_video import write_video

needs_ffmpeg = pytest.mark.skipif(
    shutil.which("ffmpeg") is None or shutil.which("ffprobe") is None,
    reason="FFmpeg is not installed")


@pytest.fixture(scope="session")
def short_video(tmp_path_factory):
    """The first 20 seconds of the sample video (empty room, then a red circle from 15 s),
    at 10 frames per second so it is quick to make."""
    if shutil.which("ffmpeg") is None:
        pytest.skip("FFmpeg is not installed")
    path = tmp_path_factory.mktemp("videos") / "short.mp4"
    write_video(path, duration=20.0, fps=10)
    return path
