"""SigLIP 2: turning images and text into 768-number embeddings (DESIGN.md section 8.4).

The model is loaded once, the first time it is needed, and then kept in memory.
Every embedding has length 1, so the similarity of two embeddings is just their dot product.

Never mix models: frames and queries must be embedded by the same model.
"""

import os
import threading
import time

from app.config import BATCH_SIZE, EMBED_DIM, MODEL_CACHE_DIR, MODEL_NAME

# Keep every Hugging Face download (model, tokenizer) in MODEL_CACHE_DIR. This must be set
# before huggingface_hub is imported, which happens when open_clip is imported.
os.environ.setdefault("HF_HOME", str(MODEL_CACHE_DIR))
# Windows without Developer Mode cannot make symlinks; Hugging Face then stores plain copies,
# which is fine here (one model, one copy), so its warning about it is switched off.
os.environ.setdefault("HF_HUB_DISABLE_SYMLINKS_WARNING", "1")

import numpy as np                      # noqa: E402
import open_clip                        # noqa: E402
import torch                            # noqa: E402
from PIL import Image                   # noqa: E402


def pick_device() -> str:
    """NVIDIA GPU if there is one, then the Apple GPU, otherwise the CPU."""
    if torch.cuda.is_available():
        return "cuda"
    if torch.backends.mps.is_available():
        return "mps"
    return "cpu"


class Embedder:
    """Holds the model, its image preprocessing and its tokenizer."""

    def __init__(self, model_name: str = MODEL_NAME, device: str | None = None):
        started = time.perf_counter()
        self.model_name = model_name
        self.device = device or pick_device()
        cache = str(MODEL_CACHE_DIR)
        self.model, self.preprocess = open_clip.create_model_from_pretrained(
            model_name, device=self.device, cache_dir=cache)
        self.model.eval()                                   # inference only, no training
        self.tokenizer = open_clip.get_tokenizer(model_name, cache_dir=cache)
        self.dim = int(self.embed_text("test").shape[0])
        self.load_seconds = time.perf_counter() - started

    @torch.inference_mode()
    def embed_images(self, images: list[Image.Image], batch_size: int = BATCH_SIZE) -> np.ndarray:
        """Embeddings of a list of images, shape (n, dim). Done in small batches to save memory."""
        if not images:
            return np.zeros((0, self.dim), dtype=np.float32)
        parts = []
        for i in range(0, len(images), batch_size):
            batch = torch.stack([self.preprocess(im) for im in images[i:i + batch_size]])
            parts.append(self.model.encode_image(batch.to(self.device), normalize=True).cpu())
        return torch.cat(parts).numpy().astype(np.float32)

    @torch.inference_mode()
    def embed_text(self, text: str) -> np.ndarray:
        """Embedding of one query, shape (dim,)."""
        tokens = self.tokenizer([text], context_length=self.model.context_length)
        vector = self.model.encode_text(tokens.to(self.device), normalize=True)[0]
        return vector.cpu().numpy().astype(np.float32)


_embedder: Embedder | None = None
_lock = threading.Lock()


def is_loaded() -> bool:
    """True once the shared model is in memory."""
    return _embedder is not None


def get_embedder() -> Embedder:
    """The one shared Embedder for MODEL_NAME, created on first use."""
    global _embedder
    with _lock:                         # two requests at once must not load it twice
        if _embedder is None:
            _embedder = Embedder()
            if _embedder.dim != EMBED_DIM:
                raise RuntimeError(f"{MODEL_NAME} gives {_embedder.dim} numbers, "
                                   f"but EMBED_DIM is {EMBED_DIM}")
    return _embedder
