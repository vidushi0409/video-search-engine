"""The shape of every request and response (DESIGN.md section 8.5).

Pydantic checks incoming data before our code runs: a missing field, a negative time or an
empty query is answered with a 422 error that says exactly what is wrong.
"""

from pydantic import BaseModel, Field, model_validator

MAX_CHUNK_SEC = 120.0          # a chunk is 60 s; refuse much bigger ones to protect memory
MAX_QUERY_CHARS = 500


class HealthResponse(BaseModel):
    status: str
    model: str
    device: str
    embed_dim: int
    model_loaded: bool


class PrepareVideoRequest(BaseModel):
    video_path: str = Field(..., examples=["videos/12/original.mov"])


class PrepareVideoResponse(BaseModel):
    playable_path: str
    duration_sec: float
    converted: bool


class ProcessChunkRequest(BaseModel):
    video_id: int = Field(..., ge=1)
    video_path: str = Field(..., examples=["videos/12/playable.mp4"])
    start_sec: float = Field(..., ge=0)
    end_sec: float = Field(..., gt=0)

    @model_validator(mode="after")
    def check_times(self):
        if self.end_sec <= self.start_sec:
            raise ValueError("end_sec must be after start_sec")
        if self.end_sec - self.start_sec > MAX_CHUNK_SEC:
            raise ValueError(f"a chunk can be at most {MAX_CHUNK_SEC:g} seconds")
        return self


class FrameOut(BaseModel):
    start_sec: float
    end_sec: float
    thumbnail_path: str
    embedding: list[float]


class ProcessChunkResponse(BaseModel):
    frames_sampled: int
    frames_kept: int
    frames: list[FrameOut]


class EmbedTextRequest(BaseModel):
    text: str = Field(..., min_length=1, max_length=MAX_QUERY_CHARS,
                      examples=["red car near the gate at night"])


class EmbeddingResponse(BaseModel):
    embedding: list[float]
    dim: int
