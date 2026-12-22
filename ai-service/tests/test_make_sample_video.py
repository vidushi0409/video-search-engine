import json
import shutil
import subprocess

import numpy as np
import pytest

from scripts.make_sample_video import (
    DURATION, HEIGHT, SCENES, WIDTH, make_noise_bank, render_frame, scene_at,
    write_scene_csv, write_video,
)


@pytest.mark.parametrize("scene", SCENES, ids=lambda s: s.name)
def test_every_scene_can_be_drawn_with_noise(scene):
    noise = make_noise_bank(np.random.default_rng(0), size=1)[0]
    middle = (scene.start + scene.end) / 2
    frame = render_frame(middle, noise)
    assert frame.shape == (HEIGHT, WIDTH, 3) and frame.dtype == np.uint8


def test_stop_scene_shows_dark_text_on_a_white_board():
    board = render_frame(65.0)[120:240, 170:470]
    dark = (board.max(axis=2) < 60).sum()
    assert 2_000 < dark < board.shape[0] * board.shape[1] / 2


def test_scenes_cover_the_whole_video_without_gaps_or_overlaps():
    assert SCENES[0].start == 0
    for before, after in zip(SCENES, SCENES[1:]):
        assert before.end == after.start
    assert SCENES[-1].end == DURATION
    assert all(s.start < s.end for s in SCENES)


def test_scene_at_returns_the_scene_on_screen():
    assert scene_at(0).name == "empty_room"
    assert scene_at(15).name == "red_circle"          # start is inclusive
    assert scene_at(29.9).name == "red_circle"
    assert scene_at(30).name == "blue_square"         # end is exclusive
    assert scene_at(149.9).name == "lights_brighter"


def test_frame_has_the_right_shape_and_type():
    frame = render_frame(20.0)
    assert frame.shape == (HEIGHT, WIDTH, 3)
    assert frame.dtype == np.uint8


def red_pixels(frame):
    r, g, b = (frame[..., i].astype(int) for i in range(3))
    return int(((r > 180) & (g < 80) & (b < 80)).sum())


def test_red_circle_appears_only_in_its_scene():
    assert red_pixels(render_frame(20.0)) > 10_000    # circle of radius 70 = ~15,000 px
    assert red_pixels(render_frame(5.0)) == 0
    assert red_pixels(render_frame(35.0)) == 0


def test_long_still_scene_does_not_change_without_noise():
    assert np.array_equal(render_frame(80.0), render_frame(110.0))


def test_small_object_moves_and_changes_only_a_small_area():
    a = render_frame(125.0).astype(int)
    b = render_frame(126.0).astype(int)
    changed = np.abs(a - b).sum(axis=2) > 30
    assert 0 < changed.sum() < 0.01 * WIDTH * HEIGHT  # under 1% of the picture


def test_lights_get_brighter_during_the_last_scene():
    assert render_frame(149.0).mean() > render_frame(140.0).mean() * 1.05


def test_noise_is_small_and_repeatable():
    clean = render_frame(80.0).astype(int)
    noisy_1 = render_frame(80.0, make_noise_bank(np.random.default_rng(1), 1)[0]).astype(int)
    noisy_2 = render_frame(80.0, make_noise_bank(np.random.default_rng(1), 1)[0]).astype(int)
    assert np.array_equal(noisy_1, noisy_2)            # same seed, same picture
    assert 0 < np.abs(noisy_1 - clean).mean() < 3


def test_scene_csv_lists_every_scene(tmp_path):
    path = tmp_path / "scenes.csv"
    write_scene_csv(path)
    lines = path.read_text(encoding="utf-8").strip().splitlines()
    assert lines[0] == "scene,start_sec,end_sec,query,purpose"
    assert len(lines) == len(SCENES) + 1


@pytest.mark.skipif(shutil.which("ffprobe") is None, reason="FFmpeg is not installed")
def test_written_video_is_a_playable_h264_mp4(tmp_path):
    out = tmp_path / "short.mp4"
    n_frames = write_video(out, duration=2.0, fps=10)
    assert n_frames == 20

    info = json.loads(subprocess.run(
        ["ffprobe", "-v", "error", "-print_format", "json", "-show_streams",
         "-show_format", str(out)],
        capture_output=True, text=True, check=True).stdout)
    video = info["streams"][0]
    assert video["codec_name"] == "h264"
    assert video["pix_fmt"] == "yuv420p"
    assert (video["width"], video["height"]) == (WIDTH, HEIGHT)
    assert abs(float(info["format"]["duration"]) - 2.0) < 0.2
