# Natural-Language Video Search Engine

Upload your videos, then find a moment inside them by typing what you remember ("red car near the
gate") or by uploading a photo. The app returns short clips with thumbnails and plays the video from
that moment.

![Search results for "a red circle"](docs/images/search_text.jpg)

No model is trained here. Google's **SigLIP 2** model already places pictures and sentences in one
shared space of 768 numbers; this project is the system around it: choosing which frames to keep,
storing and searching them, turning matching frames into clips, background processing that survives
crashes, accounts and security, and the web pages.

## How it works

```mermaid
flowchart LR
    subgraph J[Spring Boot backend, Java 21]
      direction TB
      P[Pages, REST API, security]
      W[Background worker:<br/>one 60-second chunk at a time]
      S[Search: query embedding,<br/>nearest frames, clips]
    end
    B[Browser<br/>Thymeleaf pages + JavaScript] -- "REST, JWT cookie + CSRF header" --> J
    J -- "REST on 127.0.0.1:8000" --> Y[Python AI service<br/>FastAPI, FFmpeg, SigLIP 2 B/16]
    J -- "JPA + SQL" --> D[(PostgreSQL 16<br/>+ pgvector HNSW index)]
    J -.-|"shared storage folder: videos, thumbnails"| Y
```

1. **Upload.** Java stores the file and queues a job. The worker asks Python to convert the video if a
   browser cannot play it (for example iPhone HEVC), then processes it in 60-second chunks.
2. **Frames.** Python samples one frame per second and keeps only frames that changed (a block-by-block
   comparison that still catches small moving objects), plus one every 10 seconds. On the sample
   video: **150 sampled, 37 kept (75% fewer)**. Each kept frame gets a thumbnail and 768 numbers.
3. **Search.** The sentence or photo becomes 768 numbers; pgvector finds the closest frames of *your*
   videos; neighbouring good frames are joined into clips (at most 30 s); weak results give
   "No good match found".
4. **Play.** The player opens at the clip; the server answers browser range requests (206) so it can
   jump without downloading the whole file.

## Features

- Text search and search by photo, with filters (video, tag, upload date) and search history
- Live progress while a video is processed; retry continues from the failed chunk; a restart of
  either service continues where it stopped, without duplicate frames
- iPhone `.mov` (HEVC) converted to MP4 that every browser plays
- Accounts with BCrypt passwords, JWT in an HttpOnly cookie, CSRF protection, USER and ADMIN roles;
  another user's video answers 404
- Rename, re-tag and delete videos (delete refused while processing; files removed after the
  database commit)
- Strict Content-Security-Policy; user text is only ever inserted as text

| Library with live progress | Player opened at the clip |
|---|---|
| ![Library](docs/images/library_processing.jpg) | ![Player](docs/images/player.jpg) |

## Tech stack

| Part | Choice |
|---|---|
| Backend | Java 21, Spring Boot 4.2, Spring Security 7, Spring Data JPA + JDBC, Flyway, Thymeleaf, Bootstrap 5.3 (webjar) |
| AI service | Python 3.11, FastAPI, OpenCLIP 4.3, PyTorch (CPU), FFmpeg |
| Model | SigLIP 2 ViT-B/16 (`hf-hub:timm/ViT-B-16-SigLIP2`), 768 numbers per frame |
| Database | PostgreSQL 16 + pgvector 0.8.6 (HNSW index, iterative scan for filtered search) |
| Tests | JUnit 5, Mockito, MockMvc, JaCoCo; pytest; a headless-Edge browser check |

## Run it

You need JDK 21, conda (Miniconda or Anaconda), FFmpeg on the `PATH`, and PostgreSQL 16+ with
pgvector. The full guide, including the Windows database without admin rights and the Mac setup,
is in [docs/DESIGN.md](docs/DESIGN.md) section 4.

```bash
# 1. Python AI service (the first search or upload downloads the model, about 1.5 GB, into models/)
conda create -n videosearch python=3.11 -y
conda activate videosearch
cd ai-service
pip install -r requirements.txt
uvicorn app.main:app --host 127.0.0.1 --port 8000

# 2. Databases (once)
createdb videosearch
createdb videosearch_test          # used by the backend tests

# 3. Secrets: backend/.env (not in Git)
#    DB_PASSWORD=<your postgres password>
#    JWT_SECRET=<random base64, at least 32 bytes>

# 4. Backend (Flyway creates the tables on the first start)
cd backend
./mvnw spring-boot:run            # Windows: .\mvnw.cmd spring-boot:run
```

Open <http://127.0.0.1:8080>, register, and upload a video. Both services listen only on
`127.0.0.1`. To make an account ADMIN: `UPDATE users SET role = 'ADMIN' WHERE email = '...';`

The synthetic test video with known scene times is made by
`python scripts/make_sample_video.py`, run inside `ai-service/` (scene times in `storage/videos/sample_scenes.csv`).

## Tests

```bash
cd backend && ./mvnw clean test      # 176 tests; coverage report in target/site/jacoco/index.html
cd ai-service && pytest              # 89 tests
```

The backend tests run the real SQL against a separate `videosearch_test` database and a fake AI
service; Mockito unit tests cover what a real database cannot easily show (a call that must not
happen, a registration race). Coverage: **96.7% of lines, 89.8% of branches**, service classes
96.1% ([evaluation/results/coverage_backend.txt](evaluation/results/coverage_backend.txt)).
`evaluation/browser_flow_check.py` clicks through the whole app in headless Edge
([output](evaluation/results/browser_flow_check.txt)).

## Results

> **All numbers below come from the synthetic sample video** (150 s, simple shapes, a word, a small
> walking figure; scene times known exactly) on a laptop CPU (Intel i5-1155G7, no GPU). The planned
> evaluation on 30-60 minutes of real footage with 50 test queries, and the comparison with CLIP,
> have **not** been done yet (see Limitations). Every number links to the output of a script that was run.

| What | Result | Source |
|---|---|---|
| Frames kept | 37 of 150 sampled (75% fewer); the small walking figure is kept | [frame_skipping](evaluation/results/frame_skipping_sample_video.txt) |
| Processing speed (CPU) | 0.40 s per kept frame; worst case about 22 min per hour of video | [benchmark](evaluation/results/benchmark_b16_vs_b32.txt) |
| Text search, tuning set | top clip right for 15 of 15 queries | [tuning](evaluation/results/min_scores_tuning_synthetic.txt) |
| Text search, check set (used once) | top clip right for 10 of 10; "No good match" for 5 of 5 absent queries | [check](evaluation/results/min_scores_check_synthetic.txt) |
| Photo search, check set | top clip right for 5 of 5 new drawings; "No good match" for 2 of 3 absent pictures | [check](evaluation/results/min_scores_check_synthetic.txt) |
| Photo search, changed video frames | top clip right for 4 of 5 (the tiny figure is missed) | [photos](evaluation/results/api_image_search_sample_video.txt) |
| Search time (warm, through the API) | 139-195 ms, median 173 ms | [search](evaluation/results/api_search_sample_video.txt) |

The minimum scores were chosen on the tuning queries only (`min-text-score` 0.082,
`min-image-score` 0.742) with a rule fixed before any result was seen, then checked once on
separate queries. Text scores for right answers were 0.09-0.21 and for absent things at most 0.072;
photos score far higher (0.65-0.90), so the two minimums are separate.

## Limitations

- **No real-footage evaluation yet.** The synthetic video is far easier than real video, so these
  numbers show that the system works, not how accurate it is in practice.
- **Thin margins.** On the tuning set the text gap between "absent" (0.072) and "right" (0.093) is
  small; real footage will need its own tuning.
- **"No good match" for photos is weak.** A plain sky gradient scored 0.767, about the same as a right
  answer (0.770), because plain pictures look like the plain scenes. Random noise (0.69) also outscored
  a yellow star (0.65).
- **Small objects in photos.** A photo is compared as a whole picture, so a tiny figure in a large
  empty room matches the empty room.
- **CPU only.** Processing takes up to about 22 minutes per hour of busy video on this laptop; one
  video is processed at a time.
- A login token stays valid until it expires (120 minutes), even after logout.

## Future work

- The real evaluation from [docs/DESIGN.md](docs/DESIGN.md) section 13: 30-60 minutes of own footage
  (recorded with consent), 20 tuning / 50 test / 10 absent queries, Recall@1/5/10, MRR, and SigLIP 2
  against CLIP B/32 on the same frames; with versus without frame skipping
- GitHub Actions for the tests
- Search in speech with Whisper

## Project documents

- [docs/DESIGN.md](docs/DESIGN.md): the full design (schema, APIs, algorithms, build plan, decisions)
- [docs/EXPLAINED.md](docs/EXPLAINED.md): every build step explained in plain English
