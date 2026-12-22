import subprocess

import numpy as np
import pytest

from app.video import VideoError, is_playable, make_playable, probe, read_chunk
from tests.conftest import needs_ffmpeg

pytestmark = needs_ffmpeg


def has_red_circle(image):
    a = np.asarray(image).astype(int)
    return ((a[..., 0] > 180) & (a[..., 1] < 80) & (a[..., 2] < 80)).sum() > 5000


# ---------- probe ----------

def test_probe_reads_duration_and_formats(short_video):
    info = probe(short_video)
    assert abs(info.duration_sec - 20.0) < 0.2
    assert (info.video_codec, info.pix_fmt) == ("h264", "yuv420p")
    assert (info.width, info.height) == (640, 360)
    assert info.audio_codec is None


def test_probe_missing_file_gives_a_clear_error(tmp_path):
    with pytest.raises(VideoError, match="not found"):
        probe(tmp_path / "nope.mp4")


def test_probe_a_file_that_is_not_a_video(tmp_path):
    fake = tmp_path / "notes.mp4"
    fake.write_text("this is not a video")
    with pytest.raises(VideoError):
        probe(fake)


# ---------- is_playable and make_playable ----------

def test_h264_mp4_is_playable_but_the_same_file_named_mov_is_not(short_video):
    info = probe(short_video)
    assert is_playable(short_video, info)
    assert not is_playable(short_video.with_suffix(".mov"), info)


def test_make_playable_keeps_a_file_that_is_already_playable(short_video, tmp_path):
    out = tmp_path / "playable.mp4"
    assert make_playable(short_video, out) == short_video
    assert not out.exists()                                   # nothing was converted


def test_make_playable_converts_an_old_format(short_video, tmp_path):
    old = tmp_path / "original.avi"                           # MPEG-4 Part 2 in AVI
    subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", str(short_video),
                    "-c:v", "mpeg4", str(old)], check=True)
    assert not is_playable(old, probe(old))

    out = tmp_path / "playable.mp4"
    assert make_playable(old, out) == out
    info = probe(out)
    assert is_playable(out, info)
    assert abs(info.duration_sec - 20.0) < 0.3
    assert not list(tmp_path.glob("*.partial.mp4"))           # temporary file is gone


# ---------- read_chunk ----------

def test_read_chunk_gives_one_small_frame_per_second(short_video):
    images = read_chunk(short_video, 0, 10)
    assert len(images) == 10
    assert images[0].size == (640, 360)


def test_frame_i_shows_second_start_plus_i(short_video):
    images = read_chunk(short_video, 10, 20)                  # red circle from 15 s
    assert [has_red_circle(im) for im in images] == [False] * 5 + [True] * 5


def test_last_chunk_can_be_shorter(short_video):
    assert len(read_chunk(short_video, 12, 20)) == 8


def test_read_chunk_can_shrink_frames_further(short_video):
    assert read_chunk(short_video, 0, 2, width=320)[0].size == (320, 180)


def test_read_chunk_rejects_an_empty_time_range(short_video):
    with pytest.raises(ValueError):
        read_chunk(short_video, 10, 10)


def test_read_chunk_missing_file(tmp_path):
    with pytest.raises(VideoError, match="not found"):
        read_chunk(tmp_path / "nope.mp4", 0, 10)
