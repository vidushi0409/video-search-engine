# Natural-Language Video Search Engine

A web app where a user uploads videos and searches inside them with plain English
("red car near the gate") or with a photo. It returns short matching clips with
thumbnails and plays the video from that moment.

**Read `docs/DESIGN.md` before writing any code.** It holds the full design: the
database schema, APIs, algorithms, weekly steps and evaluation plan. This file is the
short version. `START_HERE.md` has the prompts for the person building it.

## How to work

1. Do **one step at a time** from the build plan, then stop so it can be reviewed.
2. Before coding a step, say in 2-4 plain sentences what it does and why.
3. After coding, run it and show the real output. Never say something works without
   having run it.
4. Then explain the step as described in "Keep explaining the project" below.
5. Write tests together with the code, not later.
6. Ask before installing anything, downloading a model, or deleting files or data.
   Say how large the download is.
7. If the design looks wrong or a library has changed, say so and suggest a fix. Do
   not quietly build something different. Update `docs/DESIGN.md` once agreed.
8. Tick the step off under "Progress" when its checks pass, then suggest a commit
   message. Commit only when asked.

## Keep explaining the project

The person building this must understand all of it, so explaining is part of every step.
Do this without being asked:

1. **Before coding:** say what this step adds, why the project needs it, and where it fits
   in the whole system.
2. **After coding,** in simple English:
   - what each new or changed file does, in one or two sentences
   - how data moves through it, using one real example from this project
   - the 1-3 most important pieces of code, line by line
   - any new technical term, explained the first time it appears
   - why this approach was chosen, and one alternative that was not
3. **Check understanding:** give 2 likely interview questions with short answers, then ask
   one question for the person to answer. Correct the answer kindly.
4. **Save it:** add a short section for the step to `docs/EXPLAINED.md`, using the template
   in that file. Update older sections if the code changes later.

Keep it short and concrete. If the person says "explain more", go deeper with a small
example. If they say "skip", move on, but still update `docs/EXPLAINED.md`.

## Never do this

- **Never invent results.** Accuracy, speed, frame reduction and coverage must come
  from a script that was actually run, with its output saved in `evaluation/results/`.
- Never tune settings on the 50 test queries. Use only the 20 tuning queries.
- Never commit videos, thumbnails, `.env`, passwords or the JWT secret.
- Never mix embeddings from two models in the `frames` table.
- Do not add Kafka, Kubernetes, Redis, a separate vector database, YOLO or model
  training. They were considered and rejected for this size of project.

## Stack

| Part | Choice |
|---|---|
| Main app | Java 21, Spring Boot 4.x, Spring Security, JPA + JDBC, Flyway, Thymeleaf, Bootstrap |
| AI service | Python 3.11, FastAPI, OpenCLIP, PyTorch, FFmpeg |
| Model | SigLIP 2 B/16, `hf-hub:timm/ViT-B-16-SigLIP2`, **768** dimensions |
| Baseline | CLIP B/32, 512 dimensions, used only in the evaluation script |
| Database | PostgreSQL 16 with pgvector 0.8.6 (conda-forge, Windows); the design's Mac setup is 18 with 1.0 |

Java owns users, data, jobs, search logic and pages. Python only does AI and video
work. They talk over REST on `127.0.0.1` and share the `storage/` folder.

## Machine

- The design targets an Apple M1 Mac with 8 GB RAM: `mps` device, batch size 8.
- At the start, check the computer being used and what is already installed. Do not assume.
- On Windows or Linux, use `cuda` or `cpu` instead of `mps`, `libx264` instead of
  `h264_videotoolbox`, and that system's own install commands instead of Homebrew.
- Use a conda environment named `videosearch` with Python 3.11, and the `./mvnw` wrapper
  instead of installing Maven.

## Commands (they work once the matching step is done)

```bash
# AI service, from ai-service/
conda activate videosearch
uvicorn app.main:app --host 127.0.0.1 --port 8000
pytest

# Backend, from backend/  (on Windows PowerShell: .\mvnw.cmd instead of ./mvnw)
./mvnw spring-boot:run
./mvnw test
```

On this Windows machine: JDK 21 is at `D:\jdk\jdk-21` (`JAVA_HOME`, user variable), Maven
libraries in `D:\maven\repository` (`~/.m2/settings.xml`), FFmpeg and `gh` from winget.

```powershell
# Database (PostgreSQL 16 + pgvector 0.8.6, conda env D:\conda\envs\videosearch-db,
# data in D:\postgres\videosearch-16, password in backend/.env). It does not start by itself.
powershell -File tools\db.ps1 start     # also: stop, status, psql
```

## Progress

Step details and "Done when" checks are in DESIGN.md section 11.

**Week 1: Python AI service**
- [x] 1.1 Project folders, `.gitignore`, Git, conda environment, `requirements.txt`, FFmpeg
- [x] 1.2 Synthetic sample video with known scene times
- [x] 1.3 Reading chunks and skipping frames (`video.py`, `frames.py`)
- [x] 1.4 SigLIP 2 and a first command-line search
- [x] 1.5 The five FastAPI endpoints
- [x] 1.6 Tests and benchmark (compare B/16 with B/32, then choose one)

**Week 2: Spring Boot core**
- [x] 2.1 Create the project
- [x] 2.2 Database schema, entities, repositories
- [x] 2.3 Upload and chunked background processing (one test user until 3.3)
- [x] 2.4 Progress, retry and restart recovery

**Week 3: Search, login and pages**
- [x] 3.1 Text search, filters, clips and history
- [x] 3.2 Search by photo
- [x] 3.3 Login, CSRF, roles and ownership checks
- [x] 3.4 Web pages and video player

**Week 4: Quality and evaluation**
- [x] 4.1 Remaining tests and coverage report
- [x] 4.2 Tuning, final evaluation, SigLIP 2 vs CLIP (reduced: minimum scores tuned on the synthetic video;
  real-footage evaluation and CLIP comparison not done)
- [x] 4.3 README and demo video (reduced: README with screenshots, no demo video)

**After version 1:** GitHub Actions, then speech search with Whisper.

## Decisions and results log

Add one dated line for each design change and each measured result.

- 2026-12-22: Build machine is Windows 11, Intel i5-1155G7, 7.7 GB RAM, Intel Iris Xe (no
  CUDA). So: device `cpu`, `libx264`, `winget` installs. C: has ~10 GB free, so the conda
  env and model cache go on D:.
- 2026-12-22: Conda env at `D:\conda\envs\videosearch` (registered by name). Installed
  versions pinned in `requirements.txt`. open_clip_torch is 4.3.0, a major version above the
  design's "2.31 or newer": check the embeddings.py API (DESIGN.md 8.4) at step 1.4.
- 2026-12-22: Sample video made: `storage/videos/sample.mp4`, 150 s, 640x360, 25 fps, H.264,
  8 scenes (times in `sample_scenes.csv`). Frames are piped to FFmpeg, not written with
  OpenCV's VideoWriter, so the file plays in browsers.
- 2026-12-22: Frame skipping on the sample video (threshold 0.015): 150 sampled, 37 kept
  (75% fewer), about 2 s. Neighbour differences: noise 0.0025-0.0034, small moving object
  0.053-0.099, slow light change 0.0034-0.0059 per second.
  Still scene kept at 75/85/95/105/115 s; the small object kept every second. A slow light
  change added up and kept one extra frame (145 s). Output in
  `evaluation/results/frame_skipping_sample_video.txt`.
- 2026-12-22: OpenCLIP 4.3.0 checked: `create_model_from_pretrained`, `get_tokenizer` and
  `encode_image/encode_text(normalize=True)` work as in DESIGN.md 8.4; no change needed.
  Model cached in `models/` (1.43 GB, gitignored). Model is loaded on first use, not at import.
- 2026-12-22: First search on the sample video (B/16, CPU): all 5 queries have both top
  results right; right scores 0.13-0.18, best wrong 0.054-0.095. Absent queries score at most
  0.057. Load 20-30 s, 0.42-0.46 s per frame. Output in `evaluation/results/demo_search_*.txt`.
- 2026-12-22: FastAPI service works (5 endpoints, 127.0.0.1:8000, ready in 26 s). Real calls on
  the sample: process-chunk 0-60 s 4.1 s (8 frames), embed-text 0.22 s, embed-image 0.36 s.
  `/prepare-video` also returns `converted` (true/false). Thumbnails are
  `thumbnails/<video_id>/<whole seconds, 6 digits>.jpg`, unique because frames are 1 s apart.
  Limits: chunk at most 120 s, query at most 500 characters, photo at most 10 MB.
- 2026-12-22: Benchmark on this laptop's CPU (`evaluation/results/benchmark_b16_vs_b32.txt`):
  B/16 0.403 s/frame, worst case 22 min per hour of video, peak 1,920 MB; B/32 0.166 s/frame,
  9 min per hour, peak 2,084 MB. Both 5 of 5 on the sample queries.
- 2026-12-22: **Decision: use B/16** (more accurate on published benchmarks; processing is a
  one-time background job). B/32 stays downloaded in `models/` as the option if processing
  becomes too slow. Proposed processing target: at most 25 min per hour of video.
- 2026-12-22: JDK 21 = Microsoft OpenJDK 21.0.13.1 from the official zip (checksum verified) at
  `D:\jdk\jdk-21`; the MSI installer was not used because it needs an admin prompt.
- 2026-12-22: Backend generated at start.spring.io: Spring Boot 4.2.1, Java 21, Maven wrapper
  (Maven 3.10.2). Added jjwt 0.13.0, pgvector-java 0.1.6, JaCoCo 0.8.16. Boot 4 uses Jackson 3;
  jjwt-jackson brings Jackson 2.21.9 at runtime (no clash; revisit at step 3.3, jjwt-gson is
  the alternative). `DB_USER` defaults to `postgres` (Windows), not the Mac user name.
  `AppProperties` validates the `app.*` settings at start-up.
- 2026-12-22: conda-forge has PostgreSQL 18 for win-64, but pgvector only up to 0.8.6 and only
  built for PostgreSQL 16.
- 2026-12-22: **Decision: PostgreSQL 16.15 + pgvector 0.8.6** in conda env
  `D:\conda\envs\videosearch-db` (no admin needed), data `D:\postgres\videosearch-16`, localhost
  only, scram-sha-256 password in `backend/.env`. Search must `SET LOCAL hnsw.iterative_scan =
  strict_order`. Checked: HNSW index used on 2,000 x 768 test vectors; Spring Boot connects and
  Flyway runs (6 backend tests pass). DESIGN.md 4.1, 4.3, 9.2 and 10.1 updated.
- 2026-12-22: Schema V1 applied by Flyway to `videosearch` on first start (5 tables + HNSW
  index; app started in 16 s). Tests use a separate `videosearch_test` database (profile
  `test`, `@DatabaseTest`, each test rolled back): 35 backend tests pass. Measured
  (`evaluation/results/iterative_scan_check.txt`): filtered search on the index path finds 0 of
  5 frames without `iterative_scan`, 4 of 5 with it; the Java test fails (2 found) if the
  setting is removed. Search result also returns `thumbnail_path`. Job end state is COMPLETED.
- 2026-12-22: **Model check added** (B/16 and B/32 are both 768-dimensional): `app.embedding-model`
  is compared with `/health` before preparing and before every chunk. Real run with the backend
  set to B/32 and Python on B/16: job FAILED before anything was stored, message names both.
- 2026-12-22: Upload and processing work end to end. Real run on `sample.mp4` (real SigLIP 2
  service, real database): 3 chunks, 8 + 7 + 22 = **37 frames kept of 150** (same as step 1.3),
  37 thumbnails, COMPLETED in about 30 s. The real run found a bug the tests missed: Java's
  HttpClient sends `Upgrade: h2c` and uvicorn dropped the body; fixed with HTTP/1.1, and the
  fake AI service in the tests now refuses upgrades. 68 backend tests pass. Until 3.3: one test
  user, open API, `server.address: 127.0.0.1`. The real database keeps videos 1 and 3 FAILED
  (the h2c bug and the model check) for trying retry in step 2.4.
- 2026-12-22: Step 2.4 checks, all real runs (real SigLIP 2 service, real database), 78 tests pass:
  retry of jobs 1 and 3 -> COMPLETED, 37 frames each; retrying a COMPLETED job -> 409.
  iPhone-like `sample_iphone.mov` (HEVC `hvc1` + AAC, made with FFmpeg from sample.mp4) ->
  `converted: true`, playable.mp4 is H.264 High yuv420p + AAC with moov first, 37 frames. Headless
  Edge 159: the original .mov gives sound only (picture 0x0), the converted stream plays 640x360,
  jumps to 100 s and runs on. Python killed after chunk 1 -> FAILED "not reachable. Is it
  running?"; restart + retry continued from chunk 1 -> 37 frames, 37 distinct. Backend killed
  after chunk 1 -> job left PROCESSING 1/3; on restart "Recovering 1 unfinished job(s): [6]",
  continued from chunk 1 -> 37 frames, 37 distinct. The real database now holds 6 copies of the
  sample video (ids 1-6), all COMPLETED.
- 2026-12-22: Test videos cleared (tables emptied, `storage/videos/1-6` and `thumbnails/1-6`
  deleted; test user and the sample source files kept). Sample re-uploaded as video 1.
- 2026-12-22: Text search works end to end (`evaluation/api_search_check.py`, output in
  `evaluation/results/api_search_sample_video.txt`): top clip right for 5 of 5 sample queries,
  same scores as Week 1; 4 top clips 100% inside the answer, "a small dark figure walking" only
  17% (clip 95-125 s grew over the still scene, which scores within `clip-margin` 0.03 of the
  figure): tune `clip-margin` in step 4.2. Absent queries best 0.047-0.057 (min-text-score still
  0.0, so no "No good match" yet). Latency 228-250 ms warm (first search 753 ms). ClipBuilder
  gives exactly the Python reference's clips on fixed data. 94 backend tests pass.
- 2026-12-22: Photo search works end to end (`evaluation/api_image_search_check.py`, output in
  `evaluation/results/api_image_search_sample_video.txt`): new drawings top clip right 5 of 5,
  changed video frames (cropped, brighter, turned, JPEG 60) 4 of 5; the miss is the small figure
  (a few pixels; the whole empty room dominates). Photo scores 0.64-0.90 vs text 0.05-0.18, so
  `min-image-score` stays separate. Random noise scores 0.69, above a yellow star (0.65): tune in
  step 4.2. Latency 449-687 ms warm (first photo 4.6 s). Wrong field name breaks 3 tests (checked).
  98 backend tests pass. The VS Code Java extension also writes `backend/target/`: run
  `mvnw clean test` if Maven reports odd missing classes.
- 2026-12-22: **Login and security built** (DESIGN.md 10.5 "Built in step 3.3"). JWT in an
  HttpOnly SameSite=Lax cookie, user reloaded from the database on every request; CSRF with
  `csrf.spa()` (token cookie XSRF-TOKEN, raw value in header X-XSRF-TOKEN) plus `CsrfCookieFilter`,
  because `spa()` alone did not write the cookie (found by a test). jjwt-jackson kept (Jackson 2
  only inside jjwt). `JWT_SECRET` in `backend/.env`; tests use a random secret. ADMIN is made with
  SQL. 118 backend tests pass; removing the owner check fails 3, turning CSRF off fails 2. Real
  run: 401 without login, 403 without CSRF, Ben gets 404 for Asha's video, stream, job, retry and
  thumbnail and 0 clips searching it, a changed token is refused, logout ends the login; a
  promoted account got the admin list on the same cookie. Both search checks rerun logged in as
  Asha on her own upload: results identical apart from timings. The old test user (id 1, video
  1) can no longer log in; only an ADMIN sees video 1.
- 2026-12-22: **Web pages, player and FR-8 built** (DESIGN.md 10.7 "Built in step 3.4"). Thymeleaf
  page shells + plain JS on the REST API; Bootstrap 5.3.8 as a Maven webjar (no CDN); a strict
  Content-Security-Policy (`'self'` only, no inline code). Pages redirect to `/login`, the API still
  answers 401. `PATCH /api/videos/{id}` renames and retags; `DELETE` refuses a running job (409) and
  deletes the folders only after commit (a bulk JPQL delete, because the loaded job still pointed at
  the video and Hibernate refused). 129 backend tests pass. Real browser run
  (`evaluation/browser_flow_check.py`, headless Edge 159 over the DevTools protocol, output in
  `evaluation/results/browser_flow_check.txt`): upload showed chunk 0/1/2 of 3, COMPLETED with 37
  frames in 21 s; a title `<img src=x onerror=...>` showed as text and ran nothing; "a red circle" top
  clip 0:15-0:30 (0.170), the player started there and was at 17.1 s and playing 2 s later; the red
  circle drawing top clip 0:15-0:30 (0.797); video, tag and date filters work; Ben got "This video was
  not found." and no results; delete removed the row and both folders. No script errors or CSP
  violations. An injected inline handler was blocked by the CSP (it ran on a page without it).
- 2026-12-22: **Tests and coverage done.** 176 backend tests pass (was 129), 89 Python tests pass.
  New: Mockito unit tests for SearchService (9), ProcessingService (6) and AuthService (3);
  StorageServiceTest (15, path checks); AiServiceClientErrorTest (9: 413, 500, wrong size, empty,
  not JSON, timeout, FastAPI messages); ClipBuilder empty input + 500 seeded random searches (no
  overlap, at most 30 s, best first); locked folder on delete, missing video file, 500 hides details.
  Coverage (`evaluation/coverage_summary.py`, output `evaluation/results/coverage_backend.txt`):
  lines 94.3% -> 96.7%, branches 82.6% -> 89.8%; service classes 92.2% -> 96.1% of lines, all above
  80% (StorageService, the path-safety class, was the only one below: 72.4% -> 82.8%). The "before"
  numbers were measured at commit c89e1ec (`coverage_backend_before_tests_step.txt`). Break checks: photo search with the text minimum fails 1 new test (the 11 API search tests
  stay green, both minimums are 0.0); no storage-folder check fails 4. Mockito now loaded as a Java
  agent (no self-attach warning). Testcontainers not used: tests already run real SQL on
  `videosearch_test`, and there is no Docker.
- 2026-12-22: **Decision: steps 4.2 and 4.3 reduced** (the user chose this). No real footage, so
  DESIGN.md section 13 is not run and CLIP is not downloaded; no demo video. Instead: minimum scores
  tuned on the synthetic video, a README with screenshots, and the real evaluation listed as future
  work. All of it can be added later without code changes.
- 2026-12-22: Minimum scores chosen (`evaluation/tune_min_scores.py`, query sets in
  `evaluation/queries/`, written before any search): `min-text-score` 0.082 (tuning: 20 of 20 right
  decisions, lowest right 0.0927, highest absent 0.0716), `min-image-score` 0.742 (11 of 11; lowest
  right 0.7905, highest absent 0.6928). Check set, run once: text 10 of 10 right and shown, 5 of 5
  absent "No good match"; photos 5 of 5 right, 2 of 3 absent rejected (sky gradient 0.767 vs weakest
  right photo 0.770). Outputs `min_scores_tuning_synthetic.txt`, `min_scores_check_synthetic.txt`.
  176 backend tests still pass. `README.md` written (results table: synthetic numbers only).
