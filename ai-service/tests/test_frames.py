import numpy as np
import pytest
from PIL import Image

from app.config import DEDUP_THRESHOLD, STORAGE_DIR
from app.frames import block_difference, select_frames, small_gray
from scripts.make_sample_video import make_noise_bank, render_frame

NOISE = make_noise_bank(np.random.default_rng(0), size=25)


def frames_between(start, end):
    """Sample-video frames at 1 per second, each with its own camera noise, as PIL images."""
    return [Image.fromarray(render_frame(t, NOISE[i % len(NOISE)]))
            for i, t in enumerate(range(start, end))]


def kept_times(kept):
    return [round(k.start_sec) for k in kept]


# ---------- small_gray and block_difference ----------

def test_small_gray_is_a_36_by_64_image_with_values_from_0_to_1():
    small = small_gray(Image.fromarray(render_frame(20.0)))
    assert small.shape == (36, 64)
    assert 0.0 <= small.min() and small.max() <= 1.0


def test_identical_frames_have_zero_difference():
    a = small_gray(Image.fromarray(render_frame(80.0)))
    assert block_difference(a, a) == 0.0


def test_camera_noise_stays_below_the_threshold():
    a, b = (small_gray(im) for im in frames_between(80, 82))
    assert block_difference(a, b) < DEDUP_THRESHOLD / 3


def test_whole_room_getting_brighter_is_ignored():
    a = small_gray(Image.fromarray(render_frame(80.0)))
    brighter = Image.fromarray(np.clip(render_frame(80.0) * 1.02, 0, 255).astype(np.uint8))
    assert block_difference(a, small_gray(brighter)) < DEDUP_THRESHOLD


def test_small_far_away_object_is_noticed_but_whole_frame_average_would_miss_it():
    """The reason for the block method (DESIGN.md 8.3)."""
    a, b = (small_gray(im) for im in frames_between(125, 127))
    assert block_difference(a, b) >= DEDUP_THRESHOLD           # block method: noticed
    assert float(np.abs(a - b).mean()) < DEDUP_THRESHOLD       # simple average: missed


# ---------- select_frames ----------

def test_no_images_gives_no_frames():
    assert select_frames([], 0, 60) == []


def test_still_scene_keeps_one_frame_every_10_seconds():
    kept = select_frames(frames_between(75, 120), 75, 120)
    assert kept_times(kept) == [75, 85, 95, 105, 115]


def test_small_moving_object_is_never_skipped():
    kept = select_frames(frames_between(120, 140), 120, 140)
    assert kept_times(kept) == list(range(120, 140))


def test_a_new_scene_is_kept_at_once():
    kept = select_frames(frames_between(0, 20), 0, 20)          # red circle appears at 15
    assert kept_times(kept) == [0, 10, 15]


@pytest.mark.parametrize("start,end", [(0, 60), (60, 120), (120, 150)])
def test_kept_frames_cover_the_chunk_without_gaps(start, end):
    kept = select_frames(frames_between(start, end), start, end)
    assert kept[0].start_sec == start
    for before, after in zip(kept, kept[1:]):
        assert before.end_sec == after.start_sec
    assert kept[-1].end_sec == end


def test_images_after_the_end_of_the_chunk_are_ignored():
    kept = select_frames(frames_between(120, 140), 120, 130)
    assert kept_times(kept) == list(range(120, 130))
    assert kept[-1].end_sec == 130


def test_chunk_that_does_not_start_at_zero_uses_its_own_times():
    kept = select_frames(frames_between(75, 90), 75, 90)
    assert kept_times(kept) == [75, 85]
    assert (kept[0].end_sec, kept[1].end_sec) == (85, 90)


# ---------- on the real sample video, if it has been made ----------

SAMPLE = STORAGE_DIR / "videos" / "sample.mp4"


@pytest.mark.skipif(not SAMPLE.exists(), reason="run scripts/make_sample_video.py first")
def test_real_sample_video_still_and_moving_scenes():
    from app.video import read_chunk

    still = select_frames(read_chunk(SAMPLE, 60, 120), 60, 120)
    assert kept_times(still) == [60, 70, 75, 85, 95, 105, 115]
    moving = select_frames(read_chunk(SAMPLE, 120, 150), 120, 150)
    assert set(range(120, 141)) <= set(kept_times(moving))     # figure seen every second
