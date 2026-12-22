-- The whole database (DESIGN.md 9.1). Flyway runs this once, the first time the
-- application starts, and records it in flyway_schema_history. Never edit it after it
-- has run: add V2__..., V3__... files for later changes.

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE users (
  id            BIGSERIAL PRIMARY KEY,
  name          VARCHAR(100) NOT NULL,
  email         VARCHAR(255) NOT NULL UNIQUE,
  password_hash VARCHAR(255) NOT NULL,
  role          VARCHAR(20)  NOT NULL DEFAULT 'USER',
  created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE videos (
  id            BIGSERIAL PRIMARY KEY,
  owner_id      BIGINT NOT NULL REFERENCES users(id),
  title         VARCHAR(255) NOT NULL,
  original_path TEXT,
  playable_path TEXT,
  duration_sec  DOUBLE PRECISION,
  tags          VARCHAR(255),
  uploaded_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_videos_owner ON videos(owner_id);

CREATE TABLE processing_jobs (
  id             BIGSERIAL PRIMARY KEY,
  video_id       BIGINT NOT NULL UNIQUE REFERENCES videos(id) ON DELETE CASCADE,
  status         VARCHAR(20) NOT NULL DEFAULT 'QUEUED',
  chunks_total   INT,
  chunks_done    INT NOT NULL DEFAULT 0,      -- also the place to resume from
  frames_sampled INT NOT NULL DEFAULT 0,
  frames_kept    INT NOT NULL DEFAULT 0,
  error_message  TEXT,
  started_at     TIMESTAMPTZ,
  finished_at    TIMESTAMPTZ
);

CREATE TABLE frames (
  id             BIGSERIAL PRIMARY KEY,
  video_id       BIGINT NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
  start_sec      DOUBLE PRECISION NOT NULL,
  end_sec        DOUBLE PRECISION NOT NULL,
  thumbnail_path TEXT NOT NULL,
  embedding      vector(768) NOT NULL,
  UNIQUE (video_id, start_sec)
);
CREATE INDEX idx_frames_embedding ON frames
  USING hnsw (embedding vector_cosine_ops);

CREATE TABLE search_history (
  id           BIGSERIAL PRIMARY KEY,
  user_id      BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  query_type   VARCHAR(10) NOT NULL,          -- TEXT or IMAGE
  query_text   TEXT,
  result_count INT,
  latency_ms   INT,
  searched_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
