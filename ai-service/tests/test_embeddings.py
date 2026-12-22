"""Tests for SigLIP 2 embeddings. They need the downloaded model (about 1.5 GB), so they are
skipped on a computer where it has not been downloaded yet."""

import numpy as np
import pytest
from PIL import Image

from app.config import EMBED_DIM, MODEL_CACHE_DIR
from scripts.make_sample_video import render_frame

MODEL_PRESENT = any(MODEL_CACHE_DIR.rglob("open_clip_model.safetensors")) \
    if MODEL_CACHE_DIR.exists() else False
pytestmark = pytest.mark.skipif(not MODEL_PRESENT, reason="SigLIP 2 model not downloaded")


@pytest.fixture(scope="module")
def embedder():
    from app.embeddings import get_embedder
    return get_embedder()


def frame_at(t):
    return Image.fromarray(render_frame(t))


def test_pick_device_returns_a_known_device():
    from app.embeddings import pick_device
    assert pick_device() in ("cuda", "mps", "cpu")


def test_text_embedding_has_768_numbers_and_length_1(embedder):
    v = embedder.embed_text("a red circle")
    assert v.shape == (EMBED_DIM,)
    assert abs(np.linalg.norm(v) - 1.0) < 1e-4


def test_image_embeddings_have_shape_n_by_768_and_length_1(embedder):
    vectors = embedder.embed_images([frame_at(20), frame_at(35), frame_at(50)])
    assert vectors.shape == (3, EMBED_DIM)
    assert np.allclose(np.linalg.norm(vectors, axis=1), 1.0, atol=1e-4)


def test_no_images_gives_an_empty_array(embedder):
    assert embedder.embed_images([]).shape == (0, EMBED_DIM)


def test_batch_size_does_not_change_the_result(embedder):
    images = [frame_at(t) for t in (5, 20, 35)]
    one_by_one = embedder.embed_images(images, batch_size=1)
    together = embedder.embed_images(images, batch_size=8)
    assert np.allclose(one_by_one, together, atol=1e-4)


def test_same_text_gives_the_same_embedding(embedder):
    assert np.array_equal(embedder.embed_text("a blue square"), embedder.embed_text("a blue square"))


def test_each_shape_matches_its_own_description_best(embedder):
    """The core idea of the project: picture and matching sentence are closest."""
    shapes = {"a red circle": 20, "a blue square": 35, "a green triangle": 50, "the word STOP": 65}
    images = embedder.embed_images([frame_at(t) for t in shapes.values()])
    texts = np.stack([embedder.embed_text(q) for q in shapes])
    scores = images @ texts.T              # row = image, column = query
    assert list(scores.argmax(axis=1)) == [0, 1, 2, 3]
