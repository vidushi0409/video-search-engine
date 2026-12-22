# Design: Natural-Language Video Search Engine

The agreed design for this project. Follow it, and update it when a decision changes.

**What has been tested:** only the frame-selection code (8.3) and the clip-building code (10.4), on small synthetic data. All other code here is a starting point that has never been run. Version numbers were checked on 22 December 2026.

## 1. Project Overview

### 1.1 The problem

Finding one moment in hours of video (CCTV footage, lecture recordings, event videos) normally means watching or scrubbing through it by hand. Normal video players can only jump by time, not by *what is happening* in the video.

### 1.2 The solution in one paragraph

Every kept video frame and every search query is turned into a list of 768 numbers (an **embedding**) by the **SigLIP 2** model. It places images and text in the same space, so a frame showing a red car and the sentence “a red car” get similar numbers. Searching means turning the query into numbers and finding the stored frames whose numbers are closest. No model training is needed. The work of this project is building a reliable, fast and usable system around the model.

### 1.3 Goals

- Search video content with natural-language text or with a photo.

- Show results as short clips with thumbnails, and play the video from that moment.

- Say “no good match” when the thing searched for is not in the videos.

- Process uploads in the background, with real progress and safe retries.

- Measure search quality and speed, and compare SigLIP 2 with the older CLIP model.

### 1.4 Not in version 1

- Live camera streams, model training, and cloud deployment.

- Speech search and GitHub Actions: these come after version 1 (Section 14).

- Kafka, Kubernetes, Redis or a separate vector database: not needed at this size.

## 2. How It Works

### 2.1 SigLIP 2 and CLIP in simple terms

Both models have an **image encoder** and a **text encoder** that output vectors in the same space. Vectors that describe the same thing point in similar directions, so we compare them with **cosine similarity**. The main difference is training:

- **CLIP** (OpenAI, 2021) asks “which caption in this batch belongs to this image?”. Captions compete with each other (softmax loss).

- **SigLIP** (Google) asks “do this image and this caption match, yes or no?” for every pair (sigmoid loss). **SigLIP 2** (2025) also learned captioning and locating objects, and is multilingual.

| **Model** | **Vector size** | **COCO text-to-image Recall@1** | **Role here** |
|:---|:---|:---|:---|
| SigLIP 2 B/16 (224 px) | 768 | 52.1% | Main model |
| SigLIP 2 B/32 (256 px) | 768 | 47.2% | Lighter backup if B/16 is too slow |
| CLIP B/16 (224 px) | 512 | 33.1% | Reference only |
| CLIP B/32 (224 px) | 512 | not listed | Baseline you compare against |

Recall@1 figures are from Table 1 of the SigLIP 2 paper (arXiv 2502.14786). They are photo benchmarks, so your own results on video will differ.

### 2.2 When a video is uploaded

1.  Spring Boot saves the file and creates a job (`QUEUED`).

2.  A background worker asks Python to check the video and, if needed, convert it to an MP4 that browsers can play.

3.  The worker processes the video in **60-second chunks**. For each chunk Python:

    - takes **1 frame per second**,

    - skips frames that look almost the same as the last kept one, but keeps at least one frame every 10 seconds,

    - turns each kept frame into a 768-number embedding and saves a thumbnail.

4.  Spring Boot stores the chunk’s frames and updates the progress bar.

5.  After the last chunk, the job is `COMPLETED`. If a chunk fails, a retry continues from that chunk.

### 2.3 When a user searches

1.  The user types a query or uploads a photo; Python turns it into an embedding.

2.  PostgreSQL finds the most similar frames of that user’s videos with an **HNSW** index.

3.  Spring Boot drops weak matches and builds short clips around the best frames.

4.  The page shows the clips, or “No good match found”.

## 3. System Architecture

```
Browser (Thymeleaf pages, JavaScript, HTML5 video)
        |  HTTP + login cookie
        v
Spring Boot backend, port 8080  <-- 60 s chunk / query, embeddings -->  Python AI service, port 8000
        |                 \                                             (FastAPI + SigLIP 2 + FFmpeg)
        |  JPA / SQL       \  save upload, stream                             |  read video,
        v                   v                                                v  write thumbnails
PostgreSQL + pgvector       storage/ folder (videos + thumbnails)  <---------+
```

**Rule of thumb:** Java owns the application (users, data, jobs, search logic, pages). Python only does AI and video work. Both run on the same computer and share the `storage/` folder, so videos are passed by *path*. Python listens only on `127.0.0.1` and refuses paths outside `storage/`.

## 4. Machine and Setup

### 4.1 What you need

| **Item** | **What to use** |
|:---|:---|
| Computer | Designed for an Apple M1 with 8 GB RAM: Apple GPU (`mps`), batch size 8. On other computers use `cuda` or `cpu`. |
| Java | JDK 21. |
| Maven | Not needed: the generated project includes the Maven wrapper (`./mvnw`). |
| Python | Anaconda or Miniconda, with a separate environment (below). |
| FFmpeg | **Required.** It cuts chunks, reads frames and converts videos: `brew install ffmpeg`. |
| Database | Mac: PostgreSQL 18 or 19 with pgvector 1.0. Windows (this build): PostgreSQL 16 with pgvector 0.8.6 from conda-forge (below). |
| Disk | About 1.5 GB for the SigLIP 2 model, plus Python packages and your videos. Keep 10 GB free. |
| Editor | VS Code with Claude, Extension Pack for Java, Spring Boot Extension Pack and Python. |

### 4.2 Python environment

```bash
conda create -n videosearch python=3.11 -y
conda activate videosearch
cd video-search-engine/ai-service
pip install -r requirements.txt
```

### 4.3 PostgreSQL with pgvector

Homebrew’s current pgvector is built for PostgreSQL 18 and 19, so install one of those.

```bash
brew install postgresql@18 pgvector
brew services start postgresql@18
export PATH="$(brew --prefix postgresql@18)/bin:$PATH"   # add to ~/.zshrc
createdb videosearch
psql videosearch -c "CREATE EXTENSION IF NOT EXISTS vector;"
psql videosearch -c "SELECT '[1,2,3]'::vector;"          # should print [1,2,3]
```

**On Windows (used for this build, decided 22 December 2026).** There is no ready-made
pgvector 1.0 for Windows that installs without admin rights. conda-forge has pgvector 0.8.6,
built for PostgreSQL 16, so the database runs from its own conda environment on D:. Everything
this project needs works the same in 0.8.6, with one extra setting in the search (Section 9.2).

```powershell
conda create -p D:\conda\envs\videosearch-db -c conda-forge --override-channels postgresql=16 pgvector=0.8.6
initdb -D D:\postgres\videosearch-16 -U postgres --pwfile=<file> --auth=scram-sha-256 -E UTF8 --locale=C
powershell -File tools\db.ps1 start        # also: stop, status, psql
createdb -h 127.0.0.1 -U postgres videosearch
```

The random `postgres` password lives in `backend/.env` (`DB_PASSWORD=...`, not in Git), which
Spring Boot reads with `spring.config.import: optional:file:.env[.properties]`. The server
listens only on localhost.

### 4.4 Secret for login tokens

```bash
export JWT_SECRET="$(openssl rand -base64 32)"   # keep in .env, never in Git
```

## 5. Project Folder Structure

    video-search-engine/
    |-- ai-service/                    Python AI microservice
    |   |-- app/
    |   |   |-- main.py                FastAPI app and endpoints
    |   |   |-- config.py              model name, sample rate, thresholds, paths
    |   |   |-- schemas.py             request/response models (Pydantic)
    |   |   |-- video.py               FFmpeg: probe, convert, read a chunk
    |   |   |-- frames.py              near-duplicate frame skipping
    |   |   |-- embeddings.py          SigLIP 2: image and text embeddings
    |   |-- scripts/
    |   |   |-- make_sample_video.py   creates a synthetic test video
    |   |   |-- demo_search.py         command-line search on one video
    |   |   |-- benchmark.py           measures processing speed
    |   |-- tests/                     pytest tests
    |   |-- requirements.txt
    |-- backend/                       Java Spring Boot app
    |   |-- pom.xml, mvnw
    |   |-- src/main/java/com/videosearch/
    |   |   |-- config/      SecurityConfig, AsyncConfig, AppProperties
    |   |   |-- controller/  Auth, Video, Job, Search, Frame, Page controllers
    |   |   |-- service/     VideoService, ProcessingService, ChunkStore,
    |   |   |                JobRecovery, SearchService, ClipBuilder,
    |   |   |                AiServiceClient, JwtService
    |   |   |-- repository/  User, Video, Job, SearchHistory (JPA),
    |   |   |                FrameRepository (JDBC)
    |   |   |-- entity/  dto/  exception/
    |   |-- src/main/resources/
    |   |   |-- application.yml
    |   |   |-- db/migration/V1__init.sql
    |   |   |-- templates/   login, library, upload, search, player
    |   |   |-- static/      css, js
    |   |-- src/test/java/...          JUnit + Mockito tests
    |-- evaluation/
    |   |-- tuning.csv                 20 queries for choosing settings
    |   |-- test.csv                   50 queries for the final numbers
    |   |-- absent.csv                 10 queries that have no answer
    |   |-- evaluate.py                tests the running application
    |   |-- compare_models.py          SigLIP 2 vs CLIP on the same frames
    |   |-- results/
    |-- storage/                       videos/ and thumbnails/ (NOT in Git)
    |-- docs/                          this guide, diagram, screenshots
    |-- .gitignore, README.md

## 6. Technology Stack

### 6.1 Python AI service

| **Package** | **Why** |
|:---|:---|
| fastapi, uvicorn\[standard\] | Web API for the AI service |
| python-multipart | Receiving photos for search by image |
| open_clip_torch (2.31 or newer) | Loads SigLIP 2 and the CLIP baseline |
| timm (1.0.15 or newer), transformers | Needed by the SigLIP 2 model and its tokenizer |
| torch, torchvision | Runs the model, on the Apple GPU if available |
| pillow, numpy | Images, thumbnails, vector maths |
| opencv-python | Only for creating the sample video |
| pytest, httpx | Tests |

### 6.2 Java backend

| **Dependency** | **Why** |
|:---|:---|
| Spring Web, Validation | REST controllers and checking request data |
| Spring Data JPA | Users, videos, jobs, search history (also brings JDBC) |
| Spring Security | Login, roles, CSRF protection |
| Thymeleaf (+ security extras) | Web pages |
| PostgreSQL Driver, Flyway | Database connection and versioned schema |
| jjwt (io.jsonwebtoken) | Creating and checking login tokens |
| com.pgvector:pgvector | Passing vectors to PostgreSQL from Java |
| Spring Boot test starters | JUnit, Mockito, MockMvc |
| Testcontainers (optional) | Tests on a real PostgreSQL (needs Docker) |
| JaCoCo Maven plugin | Test coverage report |

> Create the backend at **start.spring.io**: Maven, Java 21, the default stable Spring Boot version (4.2.1 on 22 December 2026), group `com.videosearch`, artifact `backend`. Tick Spring Web, Spring Data JPA, Spring Security, Validation, Thymeleaf, PostgreSQL Driver and Flyway Migration. Add jjwt, pgvector and JaCoCo to `pom.xml` yourself. Many online tutorials still show Spring Boot 3, so tell Claude your exact version.

## 7. Requirements

### 7.1 Functional requirements

| **ID** | **Requirement** |
|:---|:---|
| FR-1 | Users can register, log in and log out. Passwords are stored as BCrypt hashes. |
| FR-2 | Two roles: **ADMIN** (all videos and users) and **USER** (own videos only). |
| FR-3 | Upload MP4, MOV, AVI or MKV up to a set size (default 1 GB). |
| FR-4 | Videos that browsers cannot play are converted to MP4 automatically. |
| FR-5 | Each upload is processed in the background, in 60-second chunks. |
| FR-6 | Users see QUEUED, PROCESSING (with real %), COMPLETED or FAILED (with the reason). |
| FR-7 | A failed job can be retried and continues from the failed chunk. Unfinished jobs restart automatically when the application restarts. |
| FR-8 | Users can list, rename, tag and delete videos. Deleting removes files, thumbnails and embeddings. |
| FR-9 | Search one or all own videos with a plain-English query. |
| FR-10 | Search with a photo. |
| FR-11 | Results are clips of at most 30 seconds with thumbnail, video name, time range and score. |
| FR-12 | Clicking a result plays the video from the start of the clip. |
| FR-13 | Filter by video, tag and upload date, and choose the number of results. |
| FR-14 | Show “No good match found” when every score is below the minimum. |
| FR-15 | Each user’s search history is saved and shown. |

### 7.2 Non-functional requirements

| **Area** | **Requirement** |
|:---|:---|
| Search speed | Target: under 1 second with 100,000 stored frames (to be measured). |
| Accuracy | Target: a correct clip in the top 5 for 80% of the 50 test queries (to be measured). |
| Processing | Set the target after the Week 1 benchmark on your M1. |
| Memory | Only one chunk of small frames in memory at a time. |
| Security | HttpOnly cookie, CSRF protection, ownership checks, file type and size checks. |
| Privacy | Only your own or public-dataset footage; everything runs locally. |
| Code quality | Layered code, DTOs, global error handling, tests, clear README. |

## 8. Python AI Service: Detailed Design

### 8.1 config.py

```python
MODEL_NAME = "hf-hub:timm/ViT-B-16-SigLIP2"   # lighter: ViT-B-32-SigLIP2-256
EMBED_DIM = 768
SAMPLE_FPS = 1.0          # frames taken per second of video
FRAME_WIDTH = 640         # frames are shrunk while reading, which saves memory
DEDUP_THRESHOLD = 0.015   # higher = skip more frames (tune it)
KEEP_EVERY_SEC = 10       # always keep a frame at least this often
BATCH_SIZE = 8            # safe start for 8 GB RAM
THUMB_WIDTH = 320
STORAGE_DIR = "../storage"
```

### 8.2 video.py: FFmpeg

- `probe(path)`: use `ffprobe` to get the duration and the video/audio formats.

- `make_playable(path)`: if the file is already an MP4 with H.264 video and AAC (or no) audio, use it as it is. Otherwise convert it:

  ```bash
  ffmpeg -y -i in.mov -c:v h264_videotoolbox -b:v 4M -pix_fmt yuv420p \
         -c:a aac -movflags +faststart out.mp4
  ```

  `h264_videotoolbox` uses the Mac’s video chip. On other computers use `libx264`.

- `read_chunk(path, start, end)`: write one small JPEG per second into a temporary folder:

  ```bash
  ffmpeg -v error -ss START -t LENGTH -i video.mp4 \
         -vf "fps=1,scale=640:-2" TEMP/%05d.jpg
  ```

  The first image is at `start`, the next at `start + 1`, and so on (accurate to about a second). Delete the folder afterwards.

> **Why chunks?** Holding an hour of HD frames in memory would need about 20 GB. Chunks keep memory low, give a real progress bar, keep each response small, and let a retry continue from where it stopped. Pass commands to `subprocess.run` as a *list*, never as one string, so a strange file name cannot run a command.

### 8.3 frames.py: skipping near-duplicate frames

A person far away changes only a tiny part of the picture, so averaging the difference over the whole frame would miss them. Instead, split the frame into blocks and look at the block that changed the *most*.

```python
def small_gray(image):
    small = image.convert("L").resize((64, 36), Image.BOX)
    return np.asarray(small, dtype=np.float32) / 255

def block_difference(a, b):
    d = a - b
    d = np.abs(d - np.median(d))              # ignore overall light changes
    blocks = d.reshape(9, 4, 16, 4).mean(axis=(1, 3))      # 9 x 16 blocks
    return float(blocks.max())

# Keep a frame if any of these is true:
#   - it is the first frame of the chunk
#   - block_difference(frame, last_kept) >= DEDUP_THRESHOLD
#   - KEEP_EVERY_SEC seconds have passed since the last kept frame
```

Each kept frame gets a **start** and an **end** time. The end is the start of the next kept frame, or the end of the chunk. So a frame that stands for 8 quiet seconds covers those 8 seconds.

| **Synthetic test (640 × 360)** | **Whole-frame average** | **Block method** |
|:---|:---|:---|
| Nothing changes, only camera noise | 0.002–0.003 | 0.003–0.004 |
| Room gets slightly brighter | 0.020 | 0.003 |
| Distant person (12 × 30 px) | 0.002 (missed) | 0.026–0.059 |

The threshold 0.015 separates these cases, but check it on your own videos.

**Reference code for choosing frames** (run on synthetic data: still scene, small object, chunk covered without gaps):

```python
def select_frames(images, start_sec, end_sec, fps=1.0):
    """Returns (image, start, end) for each kept frame of one chunk."""
    kept, last_small, last_time = [], None, None
    for i, image in enumerate(images):
        t = start_sec + i / fps
        small = small_gray(image)
        if (last_small is None
                or block_difference(small, last_small) >= DEDUP_THRESHOLD
                or t - last_time >= KEEP_EVERY_SEC):
            kept.append((image, t))
            last_small, last_time = small, t
    ends = [t for _, t in kept[1:]] + [end_sec]
    return [(image, t, end) for (image, t), end in zip(kept, ends)]
```

### 8.4 embeddings.py: SigLIP 2

```python
import torch, open_clip
from app.config import MODEL_NAME, BATCH_SIZE

device = "mps" if torch.backends.mps.is_available() else "cpu"
model, preprocess = open_clip.create_model_from_pretrained(MODEL_NAME)
tokenizer = open_clip.get_tokenizer(MODEL_NAME)
model = model.to(device).eval()              # load once, at start-up

@torch.no_grad()
def embed_images(images):                    # list of PIL images
    parts = []
    for i in range(0, len(images), BATCH_SIZE):
        batch = torch.stack([preprocess(im) for im in images[i:i + BATCH_SIZE]])
        parts.append(model.encode_image(batch.to(device), normalize=True).cpu())
    return torch.cat(parts).numpy()          # shape (n, 768)

@torch.no_grad()
def embed_text(query):
    tokens = tokenizer([query], context_length=model.context_length)
    return model.encode_text(tokens.to(device), normalize=True)[0].cpu().numpy()
```

- Vectors have length 1 (`normalize=True`), so cosine similarity is a dot product.

- **Never mix models.** Frames and queries must use the same model. If you change the model, clear the `frames` table and process every video again.

- Optional experiment: compare the plain query with “This is a photo of” + query on the tuning set.

### 8.5 API endpoints

| **Method** | **Endpoint** | **Purpose** |
|:---|:---|:---|
| GET | `/health` | Is the service ready, and with which model and device? |
| POST | `/prepare-video` | Read the duration and convert the video if needed |
| POST | `/process-chunk` | Frames, thumbnails and embeddings for one chunk |
| POST | `/embed-text` | Embedding of a text query |
| POST | `/embed-image` | Embedding of an uploaded photo |

    POST /prepare-video
    Request:  { "video_path": "videos/12/original.mov" }
    Response: { "playable_path": "videos/12/playable.mp4", "duration_sec": 3605.2 }

    POST /process-chunk
    Request:  { "video_id": 12, "video_path": "videos/12/playable.mp4",
                "start_sec": 60, "end_sec": 120 }
    Response: { "frames_sampled": 60, "frames_kept": 14,
                "frames": [ { "start_sec": 60.0, "end_sec": 68.0,
                              "thumbnail_path": "thumbnails/12/000060.jpg",
                              "embedding": [0.012, -0.034, ... 768 numbers] }, ... ] }

    POST /embed-text
    Request:  { "text": "red car near the gate at night" }
    Response: { "embedding": [ ... 768 numbers ], "dim": 768 }

The numbers above only show the format. All paths are relative to `storage/`. Resolve each path and reject it if it ends up outside that folder.

## 9. Database Design

### 9.1 Schema (Flyway file V1__init.sql)

This file creates the whole database. Flyway runs it once, the first time the application starts.

```sql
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
```

### 9.2 The search query

`<=>` is pgvector’s cosine-distance operator (0 = identical), so similarity = 1 − distance. Run both statements in **one transaction**, because `SET LOCAL` only lasts that long.

```sql
SET LOCAL hnsw.ef_search = 200;               -- default is only 40

SELECT f.id, f.video_id, v.title, f.start_sec, f.end_sec, f.thumbnail_path,
       1 - (f.embedding <=> CAST(:query AS vector)) AS score
FROM frames f
JOIN videos v ON v.id = f.video_id
WHERE v.owner_id = :userId
  AND v.id IN (:videoIds)                     -- add only if videos were chosen
  AND v.tags ILIKE :tag                       -- add only if a tag was given
  AND v.uploaded_at >= :fromDate              -- add only if a date was given
  AND v.uploaded_at <  :dayAfterToDate
ORDER BY f.embedding <=> CAST(:query AS vector)
LIMIT 200;
```

- Build the optional lines in Java, but never paste user text into the SQL. Pass every value as a parameter, using `NamedParameterJdbcTemplate`.

- Filters are applied *after* the index finds candidates. pgvector 1.0 keeps scanning until it has enough rows. On versions 0.8 to 0.9, first turn this on with `SET LOCAL hnsw.iterative_scan = strict_order;` **This build uses pgvector 0.8.6, so this line is required** (in the same transaction as `ef_search`). Measured (`evaluation/results/iterative_scan_check.txt`): 5,000 frames of one user and 5 of another, index path: the second user got 0 frames without it, 4 of 5 with it.

- On small tables the planner may skip the index and read every row (exact, still fast). The index is used for prepared statements (as JDBC sends repeated searches) and large tables, so tests force the index path to check the filter.

- Use JDBC, not JPA, for `frames`, and insert each chunk with `batchUpdate`.

## 10. Spring Boot Backend: Detailed Design

### 10.1 application.yml

    server:
      port: 8080
      address: 127.0.0.1                 # only this computer can connect
    spring:
      datasource:
        url: jdbc:postgresql://localhost:5432/videosearch
        username: ${DB_USER:postgres}      # Windows default; on a Mac Homebrew uses your user name
        password: ${DB_PASSWORD:}
      jpa:
        hibernate:
          ddl-auto: validate               # Flyway owns the schema
      servlet:
        multipart:
          max-file-size: 1GB
          max-request-size: 1GB
    app:
      storage-dir: ../storage
      ai-service-url: http://127.0.0.1:8000
      embedding-model: hf-hub:timm/ViT-B-16-SigLIP2   # must match the AI service (10.3)
      chunk-seconds: 60                  # at most 119
      search:
        min-text-score: 0.082              # chosen in the reduced step 4.2 (synthetic tuning queries)
        min-image-score: 0.742             # photo scores are on a different scale
        clip-margin: 0.03
        clip-gap-seconds: 3
        clip-max-seconds: 30
      jwt:
        secret: ${JWT_SECRET}
        expiry-minutes: 120
        cookie-secure: false               # set to true when using HTTPS

### 10.2 Main classes

| **Class** | **Responsibility** |
|:---|:---|
| `VideoService` | Check and save uploads, create the video and job, delete videos fully. |
| `ProcessingService` | Background worker: prepare the video, then process chunk after chunk. |
| `ChunkStore` | Saves one chunk in a single transaction. |
| `JobRecovery` | At start-up, puts unfinished jobs back in the queue. |
| `AiServiceClient` | Calls Python with `RestClient` and sensible timeouts. |
| `FrameRepository` | Batch insert and similarity search (JDBC). |
| `SearchService` | Get the query embedding, search, build clips, save history. |
| `ClipBuilder` | Pure Java logic that turns matching frames into clips. |
| `JwtService`, `SecurityConfig` | Login cookie, BCrypt, CSRF and role rules. |
| `GlobalExceptionHandler` | Clean JSON errors (400, 401, 403, 404, 500). |

### 10.3 Background processing

```java
for (int i = job.getChunksDone(); i < job.getChunksTotal(); i++) {
    double start = i * 60.0;
    double end = Math.min(start + 60.0, video.getDurationSec());
    ChunkResult result = aiClient.processChunk(video, start, end);
    chunkStore.save(job.getId(), i, start, end, result);
}
// ChunkStore.save, in ONE transaction:
//   1. delete frames of this video with start_sec in [start, end)
//   2. batch-insert the new frames
//   3. set chunks_done = i + 1 and add to the frame counters
```

- Progress = `chunks_done / chunks_total`. A retry sets the job to QUEUED and starts from `chunks_done`. Step 1 makes repeating a chunk safe.

- Use a pool with **one** worker thread: two videos at once would compete for 8 GB of memory.

- Start the worker only *after* the upload transaction is saved (`@TransactionalEventListener`), or it may not find the new job.

- `@Async` and `@Transactional` do nothing when a class calls its own method. That is why `ChunkStore` is a separate class.

- The queue lives in memory, so `JobRecovery` restarts QUEUED and PROCESSING jobs at start-up.

- **Model check (added 22 December 2026).** B/16 and B/32 both give 768 numbers, so the vector size cannot stop embeddings of two models from being mixed. `app.embedding-model` names the model the `frames` table holds; before preparing a video and before every chunk the worker calls `/health` and stops the job (FAILED, message naming both models) if Python reports another model or another size. Changing the model on purpose means changing this setting and processing every video again.

- **Chunk plan.** A leftover of 1 s or less joins the previous chunk (120.4 s gives 2 chunks, not a third of 0.4 s with no frame in it), so `chunk-seconds` is at most 119: Python refuses chunks over 120 s.

- **HTTP/1.1 to Python.** Java's `HttpClient` tries to upgrade plain HTTP to HTTP/2 (`Upgrade: h2c`); uvicorn does not support that and drops the request body. `AiServiceClient` therefore uses HTTP/1.1.

- **Retry and recovery (built in step 2.4).** `POST /api/jobs/{id}/retry` accepts only FAILED jobs (otherwise 409), sets them QUEUED and continues from `chunks_done`. `JobRecovery` runs on `ApplicationReadyEvent`, sets QUEUED and PROCESSING jobs to QUEUED, and hands them to the worker in id order. A job or video of another user gives 404, the same as one that does not exist. `GET /api/videos/{id}/stream` was built in step 2.4 (not 3.4) to check that converted videos play; Spring answers `Range` requests with 206, so the player can jump.

- **Login (built in step 3.3)** replaced the temporary test user and open API of steps 2.3-3.2 (10.5). `server.address: 127.0.0.1` stays: the application is only for this computer.

### 10.4 Building clips

Input: up to 200 matching frames. Output: the top K clips.

1.  Remove frames below the minimum score. If none are left, return “No good match found”.

2.  Take the best remaining frame as the start of a clip.

3.  Grow the clip to the left and right while the neighbouring frame is within 3 seconds, scores at most `clip-margin` less than the best frame, is not used in another clip, and the clip stays within 30 seconds.

4.  Skip frames that lie within 3 seconds of a finished clip.

5.  Repeat from step 2 until there are K clips. The clip’s score and thumbnail come from its best frame.

> **Why not simply join all neighbouring matches?** In a short video almost every frame is among the 200 results, so everything would join into one long clip. In a test with a 10-minute video, simple joining returned one 600-second clip. This method returned the two real events (100–120 s and 400–410 s) as the top two clips.

**Built in step 3.1.** `ClipBuilder` gives exactly the same clips as this reference on fixed test data (checked by running the Python below unchanged; `ClipBuilderTest`). Clips can touch: a seed more than `gap` after a finished clip may grow back up to it. Measured on the sample video (`evaluation/results/api_search_sample_video.txt`): for "a small dark figure walking" the still scene before the figure scores within 0.03 of it, so the top clip grew to 95–125 s with only 5 s inside the answer. `clip-margin` is tuned with the tuning queries in step 4.2.

Search details: the query embedding also passes the model check (10.3); AI-service problems answer 503 with the reason; dates are whole days in the server's time zone; the history keeps every search and shows the latest 20; `topK` is 1 to 50 (default 10).

**Reference code** (run on synthetic data). Port it to Java for `ClipBuilder`, and use it as it is in `evaluation/compare_models.py`:

```python
def build_clips(hits, k, margin=0.03, gap=3.0, max_len=30.0, min_score=0.0):
    """hits: list of (video, start, end, score), one per frame. Returns clips, best first."""
    hits = [h for h in hits if h[3] >= min_score]
    by_video = {}
    for h in hits:
        by_video.setdefault(h[0], []).append(h)
    for row in by_video.values():
        row.sort(key=lambda h: h[1])

    clips, used = [], set()
    for seed in sorted(hits, key=lambda h: -h[3]):
        if len(clips) == k:
            break
        video, start, end, score = seed
        if any(c[0] == video and start <= c[2] + gap and end >= c[1] - gap for c in clips):
            continue                               # too close to a finished clip
        row = by_video[video]
        lo = hi = row.index(seed)

        def fits(h, new_start, new_end):
            return (h not in used and h[3] >= score - margin
                    and new_end - new_start <= max_len)

        while lo > 0 and row[lo - 1][2] >= start - gap and fits(row[lo - 1], row[lo - 1][1], end):
            lo -= 1
            start = row[lo][1]
        while hi + 1 < len(row) and row[hi + 1][1] <= end + gap and fits(row[hi + 1], start, row[hi + 1][2]):
            hi += 1
            end = row[hi][2]
        used.update(row[lo:hi + 1])
        clips.append((video, start, end, score))
    return clips
```

### 10.5 Login and security

- After login, send the JWT in a cookie with `HttpOnly` and `SameSite=Lax`. The browser then sends it with *every* request, including `<video>` and `<img>`, which cannot send an `Authorization` header. JavaScript cannot read the cookie, so a script attack cannot steal it.

- Cookies need **CSRF protection**: keep it enabled with `CookieCsrfTokenRepository`. Put the token in a Thymeleaf `<meta>` tag and send it as a header on POST, PATCH and DELETE.

**Built in step 3.3 (changes from the plan above):**

- CSRF uses Spring Security 7's `csrf.spa()`: the token lives in the cookie `XSRF-TOKEN` (not HttpOnly), and page scripts send its **raw value** in the header `X-XSRF-TOKEN`. A `<meta>` tag would hold the masked (BREACH-protected) form, which `spa()` accepts only as the form field `_csrf`, not as a header. So the pages' scripts read the cookie (step 3.4: every POST, PATCH and DELETE goes through `api.js`, so no page posts a plain HTML form; one that did would use Thymeleaf's hidden `_csrf` field). `spa()` alone does not write the cookie, so `CsrfCookieFilter` loads the token on every request. CSRF is checked on login and register too (no "log you in as someone else" attack).
- The JWT (HS256, `JwtService`) holds only the user id and expiry (`expiry-minutes`, 120). `JwtAuthenticationFilter` loads the user from the database on every request, so a deleted account or a changed role takes effect at once. Logout deletes the cookie; the token itself stays valid until it expires (nothing is stored on the server): the price of not having sessions.
- `JWT_SECRET` (at least 32 bytes) is required at start-up and lives in `backend/.env`. Tests use `${random.uuid}${random.uuid}`, so no secret is in Git.
- Register: name 1-100 characters, a valid email (stored lowercase), password 8-64 characters and at most 72 bytes (BCrypt's limit); a used email gives 409. Login: the same 401 "Wrong email or password." for an unknown email and a wrong password (an unknown email is checked against a dummy hash, so it takes as long).
- Roles: new accounts are USER. An ADMIN is made in the database: `UPDATE users SET role = 'ADMIN' WHERE email = '...'`. An ADMIN sees, plays and searches every user's videos and gets `GET /api/admin/users`; the search history stays per user.
- Without login every endpoint answers 401 JSON "Log in first."; a missing CSRF token or role gives 403 JSON.

- Check the **owner** on every video, job, frame and search request, not only on the pages.

- Never use the uploaded file name as a path. Store files as `videos/{id}/original.ext`.

### 10.6 REST API

| **Method** | **Endpoint**                 | **Purpose**                       |
|:-----------|:-----------------------------|:----------------------------------|
| POST       | `/api/auth/register`         | Create account                    |
| POST       | `/api/auth/login`            | Log in, sets the cookie           |
| POST       | `/api/auth/logout`           | Clear the cookie                  |
| GET        | `/api/auth/me`               | The logged-in user                |
| GET        | `/api/admin/users`           | All users (ADMIN only)            |
| POST       | `/api/videos`                | Upload (file, title, tags)        |
| GET        | `/api/videos`                | List own videos with status       |
| GET        | `/api/videos/{id}`           | One video’s details               |
| PATCH      | `/api/videos/{id}`           | Rename or change tags             |
| DELETE     | `/api/videos/{id}`           | Delete video and its data         |
| GET        | `/api/videos/{id}/stream`    | Play the video (supports seeking) |
| GET        | `/api/jobs/{id}`             | Job status and progress           |
| POST       | `/api/jobs/{id}/retry`       | Continue a failed job             |
| POST       | `/api/search`                | Search with text                  |
| POST       | `/api/search/image`          | Search with a photo               |
| GET        | `/api/search/history`        | Past searches                     |
| GET        | `/api/frames/{id}/thumbnail` | Thumbnail of a frame              |

    POST /api/search
    { "query": "person carrying a backpack", "videoIds": [12, 15],
      "tag": null, "fromDate": null, "toDate": null, "topK": 10 }

    200 OK    (numbers only show the format)
    { "latencyMs": 84, "noGoodMatch": false,
      "clips": [ { "videoId": 12, "videoTitle": "Library entrance",
                   "startSec": 872.0, "endSec": 879.0, "score": 0.31,
                   "thumbnailUrl": "/api/frames/5120/thumbnail" }, ... ] }

    POST /api/search/image    (multipart/form-data)
    file=<the photo, at most 10 MB>  videoIds=12  videoIds=15  tag=...  fromDate=2026-12-01  topK=10
    200 OK    same answer as /api/search

### 10.7 Web pages (Thymeleaf + Bootstrap)

- **Login / Register.**

- **Library:** videos with status and a progress bar (ask `/api/jobs/{id}` every 2 seconds while processing), and a Retry button for failed jobs.

- **Upload:** file, title, tags.

- **Search:** text box, photo button, filters, and result cards or “No good match found”.

- **Player:** HTML5 `<video>` that jumps to the clip once its `loadedmetadata` event fires.

Insert titles and queries with `textContent`, not `innerHTML`, so text typed by a user cannot run as code.

**Built in step 3.4.**

- Thymeleaf renders only the page shell (navbar with the user's name, empty containers). Plain JavaScript files in `static/js/` fill them from the REST API, so pages and API share one code path and one set of checks. `api.js` is the only place that calls `fetch`; it adds the CSRF header, turns error answers into messages, and sends the browser to `/login` on 401. Its `el()` helper builds elements with `textContent` only.
- Bootstrap 5.3.8 comes from Maven as a webjar (`/webjars/bootstrap/5.3.8/...`), not from a CDN, so the app works offline and the CSP can stay `'self'`.
- **Content-Security-Policy** on every answer: `default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' blob: data:; media-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'`. No inline scripts, `style` attributes or `on...=` handlers anywhere; the photo preview uses a `blob:` URL. If escaping were ever missed, an injected `onerror` handler still would not run (checked in Edge: blocked and reported on our page, ran on a page without the header).
- Page addresses without a login redirect to `/login`; `/api/**` still answers 401 JSON. `/login`, `/register`, `/css/**`, `/js/**`, `/webjars/**` and `/favicon.ico` are open. A logged-in user who opens `/login` goes to the library.
- **Rename and tags (FR-8):** `PATCH /api/videos/{id}` with `{"title": ..., "tags": ...}`; a missing field is unchanged, `"tags": ""` removes all tags. Control characters are removed; an empty title or one over 255 characters gives 400.
- **Delete (FR-8):** `DELETE /api/videos/{id}` gives 204. Refused with 409 while the job is QUEUED or PROCESSING (the worker would write frames for a deleted video). The video row is deleted with one JPQL `DELETE`; its job and frames go with it through `ON DELETE CASCADE`. The folders `videos/{id}` and `thumbnails/{id}` are deleted only after the transaction commits, so a failed delete never loses files; a folder that cannot be deleted is logged, not an error.
- The player reads `?t=` and `&end=` from its address, sets `currentTime` on `loadedmetadata`, shows the clip as a label and has "Play the clip again". It keeps playing past the clip end (the user may want the context).

## 11. Step-by-Step Build Plan

### 11.1 Week 1: Python AI service (prove the idea)

#### Step 1.1: Project and environment

Create the folders, `.gitignore` (`storage/`, `__pycache__/`, `target/`, `.env`), the conda environment and `requirements.txt`. Install FFmpeg. Start a Git repository.

#### Step 1.2: Sample video

Write `make_sample_video.py`: a 2–3 minute video of simple scenes (red circle, blue square, green triangle, the word STOP), including a long still scene and a small moving object. Print the exact time of each scene. Also record a few real clips with the consent of the people in them.

#### Step 1.3: Reading chunks and skipping frames

Write `video.py` and `frames.py`. Print how many frames were sampled and kept. Check that the small moving object is *not* skipped.

#### Step 1.4: SigLIP 2 and a first search

Write `embeddings.py` and `demo_search.py`. The first run downloads the model (about 1.5 GB).

```bash
python scripts/demo_search.py ../storage/videos/sample.mp4 "a red circle"
```

#### Step 1.5: FastAPI

Build the five endpoints, run the service and try them at `http://127.0.0.1:8000/docs`.

```bash
uvicorn app.main:app --host 127.0.0.1 --port 8000
```

#### Step 1.6: Tests and benchmark

Write the pytest tests and `benchmark.py`. Measure SigLIP 2 B/16 and B/32, then choose one. **Done when:**

- The demo finds the right scenes in the sample video.

- All five endpoints work, and a path outside `storage/` is rejected.

- pytest passes.

- Written down: seconds needed per minute of video, peak memory, and frames kept.

### 11.2 Week 2: Spring Boot core

#### Step 2.1: Create the project

Generate it (tip in Section 6.2), add jjwt, pgvector and JaCoCo, and set up `application.yml`.

#### Step 2.2: Database

Add `V1__init.sql`. Flyway creates the tables when the app starts. Add the JPA entities and the JDBC `FrameRepository`.

#### Step 2.3: Upload and processing

`VideoService`, `AiServiceClient`, `ProcessingService`, `ChunkStore`. Until login exists in Week 3, use one test user (replaced in step 3.3).

#### Step 2.4: Progress, retry and recovery

Job endpoints, retry from the failed chunk, and `JobRecovery`. **Done when:**

- Uploading a video creates a job, and the progress moves chunk by chunk.

- An iPhone `.mov` is converted and plays in the browser.

- Stopping Python in the middle gives FAILED with a clear message, and a retry continues from there.

- Restarting Spring Boot in the middle also continues, with no duplicate frames.

### 11.3 Week 3: Search, login and pages

#### Step 3.1: Search

`FrameRepository.search` with filters, `ClipBuilder`, `SearchService`, search history.

#### Step 3.2: Search by photo

Send the photo to `/embed-image`, then use the same search with `min-image-score`.

**Built.** `POST /api/search/image`: multipart, the photo in `file`, the same optional filters as form
fields. Java refuses an empty photo (400) and one over 10 MB (413) before calling Python; a file Python
cannot open as a picture is answered 400 (the user's mistake), other AI-service problems 503. The photo is
not stored; the history keeps its file name (path removed, at most 200 characters). Measured on the sample
video (`evaluation/results/api_image_search_sample_video.txt`): photo scores are 0.64-0.90, against
0.05-0.18 for text, so the two minimum scores really must be separate. New drawings: top clip right 5 of 5;
changed video frames: 4 of 5. The miss is the small figure: a few pixels in an empty room, and a photo is
compared as a whole picture, so it matches the empty room. Random noise scores 0.69, above a yellow star
(0.65), so `min-image-score` alone cannot separate "absent" well; tune it in step 4.2.

#### Step 3.3: Login and security

Register, login and logout with the cookie, CSRF, roles, ownership checks.

#### Step 3.4: Pages

Login, library, upload, search and player. For streaming, return a Spring `Resource`, which supports seeking. **Done when:**

- A text query and a photo both return sensible clips that play from the right moment.

- Filters by video, tag and date work.

- A second user cannot see, search or play your videos.

- The whole flow works in the browser.

**Built.** Pages, player and FR-8 rename/tags/delete (details in 10.7). Checked in a real browser with
`evaluation/browser_flow_check.py` (headless Edge driven over the DevTools protocol; output in
`evaluation/results/browser_flow_check.txt`): upload with live progress, rename (a title with HTML is shown
as text), text and photo search, the player starts at the clip and plays, filters by video, tag and date,
a second user gets "not found" and no results, delete removes the row and both folders. The browser
reported no script errors and no CSP violations.

### 11.4 Week 4: Quality, evaluation and presentation

#### Step 4.1: Tests

JUnit + Mockito for `ClipBuilder`, `SearchService` and `ProcessingService`; MockMvc for security; JaCoCo.

**Built.** 176 backend tests (89 Python tests) pass. New: Mockito unit tests for `SearchService`,
`ProcessingService` and `AuthService` (cases the database cannot easily produce, such as two registrations
at the same moment); `StorageService` path checks; the AI client's error answers (413, 500, wrong embedding
size, empty or non-JSON answer, timeout); a seeded random test that clips never overlap, stay within 30 s
and come best first; a folder that cannot be deleted; a 500 that hides internal details. Coverage from
`evaluation/coverage_summary.py` (`evaluation/results/coverage_backend.txt`): 96.7% of lines and 89.8% of
branches overall, service classes 96.1% of lines (every one above 80%). Before this step (same script at the
previous commit, `coverage_backend_before_tests_step.txt`): 94.3%, 82.6% and 92.2%, with `StorageService`,
the path-safety class, the only one below 80% (72.4%, now 82.8%). Breaking the code on purpose:
photo search using the text minimum failed 1 new test while the 11 API search tests stayed green (both
minimums are still 0.0); removing the storage-folder check failed 4. Mockito is loaded as a Java agent in
the Surefire `argLine` (self-attaching is deprecated in new JDKs).

#### Step 4.2: Evaluation

Choose settings with the tuning queries, then run the final measurements once (Section 13).

**Reduced (decided 22 December 2026).** No real footage was recorded, so Section 13 was not run and
CLIP was not downloaded. Instead, on the synthetic sample video only: new query sets written before any
search (`evaluation/queries/synthetic_tuning.csv`, 15 with an answer + 5 without;
`synthetic_check.csv`, 10 + 5, used once). `evaluation/tune_min_scores.py` chose the minimum scores with
a rule fixed in advance (most right decisions, then the middle of the widest gap):
`min-text-score` **0.082** (20 of 20 tuning decisions right; lowest right answer 0.0927, highest absent
0.0716) and `min-image-score` **0.742** (11 of 11; tuning photos of step 3.2). Check set, run once with
these values: text 10 of 10 top clips right and shown, 5 of 5 absent "No good match"; photos 5 of 5
right, 2 of 3 absent "No good match" (a plain sky gradient scored 0.767, level with the weakest right
photo, 0.770). Not re-tuned on the check set. `clip-margin` and the prompt were left unchanged.

#### Step 4.3: README and demo video

README: one-line description, demo video link, diagram, features, tech stack, setup, tests, results table, limitations and future work. Demo video (2–3 minutes): upload with live progress, 3 text searches, 1 photo search, one search with no match, a jump into the video, and the results table.

**Reduced (decided 22 December 2026).** `README.md` written with all parts except the demo video, which
is replaced by screenshots from the browser check (`docs/images/`). Its results table holds only the
synthetic-video numbers, each linked to its output file, and says plainly that the real-footage
evaluation and the CLIP comparison were not done (listed as future work).

**Done when:**

- Tests pass and a coverage report exists.

- Real results are saved in `evaluation/results/`, including SigLIP 2 vs CLIP.

- README and demo video are finished and the code is on GitHub.

## 12. Testing Strategy

| **Level** | **What to test** |
|:---|:---|
| Python unit | Still scene: one frame kept every 10 seconds. Small moving object: kept. Start and end times cover the whole chunk without gaps. Embeddings have shape (n, 768) and length 1. |
| Python API | Every endpoint with the sample video; missing file and path outside `storage/` give a clear error. |
| Java unit | `ClipBuilder`: no frames, all below the minimum, two separate events, two videos, the 30-second limit, clips never overlap. Upload checks (wrong type, too big). |
| Java jobs | A chunk that fails, retry from `chunks_done`, repeating a chunk gives no duplicates. |
| Java web | 401 without login, 403 without a CSRF token, 404 for another user’s video. |
| Integration | (Optional) Testcontainers with a `pgvector/pgvector` image, running the real SQL. **Not used:** the tests already run the real SQL on a separate `videosearch_test` database (PostgreSQL 16 + pgvector 0.8.6, each test cleaned up), and this machine has no Docker. |
| Coverage | JaCoCo report; aim for 80% on service classes. |

## 13. Evaluation Plan

### 13.1 Three sets of queries

Collect 30–60 minutes of your own footage (recorded with consent), then write:

- **20 tuning queries** (`tuning.csv`), including 5 with no answer in the videos. Use them to choose the thresholds, clip settings and prompt.

- **50 test queries** (`test.csv`) with correct time ranges. Use them *only* for the final numbers.

- **10 absent queries** (`absent.csv`) for things that never appear, to test “No good match”.

&nbsp;

    query_id,query_text,video_id,start_sec,end_sec
    1,person walking with an umbrella,3,120,135
    2,white car parked near the gate,3,410,460

If something appears several times, add one row per time range with the same `query_id`.

> **Why separate sets?** Choosing settings on the same queries you report would make the numbers look better than they are. Write the queries *before* looking at search results.

### 13.2 What to measure

- **Recall@K:** share of the 50 queries with a correct clip in the top K (K = 1, 5, 10). A clip is correct if it overlaps a true time range.

- **MRR:** average of 1 / (rank of the first correct clip), or 0 if there is none.

- **No-match rate:** how many of the 10 absent queries correctly return “No good match found”.

- **Search time:** run all queries 3 times; report the average and 95th percentile in ms, and how many frames were stored.

- **Processing time:** minutes needed for one hour of video.

### 13.3 Two experiments

1.  **SigLIP 2 vs CLIP** (`compare_models.py`): use the *same* kept frames and test queries with both models, compare with exact search in NumPy, and use the same clip rules for both. Tune each model’s settings on the tuning set. No database changes are needed. Load CLIP like this:

    ```python
    model, _, preprocess = open_clip.create_model_and_transforms(
        "ViT-B-32-quickgelu", pretrained="openai")          # 512 numbers
    tokenizer = open_clip.get_tokenizer("ViT-B-32-quickgelu")
    ```

2.  **With vs without frame skipping:** frames stored, processing time and Recall@5.

With 50 queries, one query is worth 2 percentage points, so treat small differences as a tie.

> Report the numbers you actually get, even if they are below target or CLIP wins. Explaining *why* (for example “small, distant objects are hard”) is more useful than a perfect-looking figure.

## 14. After Version 1

Do these only when version 1 is finished, measured and on GitHub, in this order:

1.  **GitHub Actions:** run the Java and Python tests on every push. Small job, good impression.

2.  **Speech search with Whisper:** write down what is said with timestamps, store it in a `transcripts` table, and let users search it as well. Start only if there is at least a week to spare.

3.  **Docker Compose (optional):** easier setup for others. On a Mac, Docker cannot use the Apple GPU, so keep running the AI service directly.

Also possible: test Hindi queries, since SigLIP 2 is multilingual. Measure them before claiming support.

## 15. Troubleshooting

| **Problem** | **Fix** |
|:---|:---|
| `psql` or `createdb` not found | Add PostgreSQL to your PATH (Section 4.3). |
| `CREATE EXTENSION vector` fails | Your PostgreSQL version does not match pgvector; use 18 or 19. |
| `role "postgres" does not exist` | Homebrew uses your Mac user name; set `DB_USER`. |
| Expected 768 dimensions, not 512 | Two models are mixed. Use one model and process the videos again. |
| Operation not supported on `mps` | Set `PYTORCH_ENABLE_MPS_FALLBACK=1` or use the CPU. |
| Out of memory | Set `BATCH_SIZE` to 4, close other apps, or use the B/32 model. |
| Important moments are missing | Lower `DEDUP_THRESHOLD`. |
| “No good match” too often | Lower `min-text-score`, using the tuning queries. |
| 403 on POST requests | The CSRF token is missing from the request header. |
| Logged out straight away | `cookie-secure` must be `false` on plain `http://localhost`. |
| Video does not seek | Return a Spring `Resource` so range requests work. |
| Old tutorial code does not compile | It was written for Spring Boot 3; ask Claude to adapt it to your version. |
