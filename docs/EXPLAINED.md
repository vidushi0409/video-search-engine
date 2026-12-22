# The project, explained step by step

Claude adds a section here after each build step, in simple English. Read it before moving
on, and use it to revise.

## Template (copy for each step)

### Step X.X: name

- **What it adds:**
- **Why the project needs it:**
- **How it works, with an example:**
- **Main files:**
- **New terms:**
- **Why this way, and what else was possible:**
- **Interview questions and answers:**

---

### Step 1.1: Project folders, Git, environment, FFmpeg

- **What it adds:** the empty project skeleton (`ai-service/app`, `scripts`, `tests`,
  `evaluation/results`, `storage/`), a Git repository on GitHub, a Python 3.11 conda
  environment called `videosearch` with all Week 1 packages, and FFmpeg.
- **Why the project needs it:** every later step writes code into these folders and runs it
  in this environment. FFmpeg is the tool that reads and converts videos; Python cannot do
  that well on its own.
- **How it works, with an example:** later, when `video.py` reads the first minute of
  `storage/videos/sample.mp4`, it runs FFmpeg (installed here) from Python (the `videosearch`
  environment here), and the frames it produces are turned into embeddings by `torch` and
  `open_clip_torch` (listed in `requirements.txt`). Git records every change, and
  `.gitignore` makes sure the video and its thumbnails in `storage/` are never uploaded.
- **Main files:**
  - `.gitignore`: tells Git which files to never track: `storage/` (videos, thumbnails),
    `.env` (secrets), Python and Java build output, and the planning PDFs.
  - `ai-service/requirements.txt`: the Python packages with their exact versions, so the
    same environment can be rebuilt on another computer with one command.
  - `ai-service/app/__init__.py`, `ai-service/tests/__init__.py`: empty files that turn the
    folders into Python packages, so `from app.config import ...` works.
- **New terms:**
  - *Conda environment:* a separate Python installation for one project, so its packages
    cannot clash with other projects. Ours lives at `D:\conda\envs\videosearch`.
  - *Pinning:* writing `torch==2.16.0` instead of just `torch`, so a future update cannot
    silently change the behaviour.
  - *FFmpeg:* a command-line program that can read, cut and convert almost any video format.
- **Why this way, and what else was possible:**
  - The design targets an M1 Mac. This machine is Windows with an Intel GPU, so the AI runs on
    the CPU, FFmpeg uses `libx264` instead of the Mac's `h264_videotoolbox`, and tools were
    installed with `winget` instead of Homebrew.
  - The environment is on D: because C: had only about 10 GB free.
  - Alternative: Python's built-in `venv` instead of conda. Conda was kept because the design
    asks for it and it can install a specific Python version (3.11) independently of the
    system Python (3.12 here).
- **Interview questions and answers:**
  - *Why are videos not in Git?* They are large and private. Git is for code; `storage/` is
    in `.gitignore`, and the README explains how to create your own sample video.
  - *Why pin package versions?* So the project behaves the same on every computer and on every
    day. An unpinned update (for example, a new major version of OpenCLIP) could change the API
    or the embeddings without any code change.

---

### Step 1.2: Synthetic sample video

- **What it adds:** `scripts/make_sample_video.py`, which draws a 150-second test video of a
  plain room where simple things appear at exactly known times, and writes the answer key
  `sample_scenes.csv` next to it.
- **Why the project needs it:** to check frame skipping (1.3) and search (1.4) we need a video
  where the right answer is known in advance. With real footage we would have to label the
  times by hand first.
- **How it works, with an example:** for every frame (25 per second) the script asks
  `scene_at(t)` what is on screen. At t = 20.0 s the answer is `red_circle`, so
  `render_frame` draws the room, then a red circle in the middle, then adds a little camera
  noise. The pixels are piped to FFmpeg, which encodes them as H.264. Result (real run):
  `sample.mp4`, 3,750 frames, 150.0 s, 640x360, 5.5 MB.

  | Time (s) | Scene | Search query / what it tests |
  |---|---|---|
  | 0-15 | empty room | - |
  | 15-30 | red circle | "a red circle" |
  | 30-45 | blue square | "a blue square" |
  | 45-60 | green triangle | "a green triangle" |
  | 60-75 | the word STOP | "the word STOP" (text in a picture) |
  | 75-120 | nothing changes | frame skipping must keep one frame every 10 s |
  | 120-140 | small dark figure walking | a small moving object must not be skipped |
  | 140-150 | lights slowly brighter | a light change must not count as motion |

- **Main files:**
  - `ai-service/scripts/make_sample_video.py`: the scene list, the frame drawing, and the
    pipe into FFmpeg.
  - `ai-service/tests/test_make_sample_video.py`: 19 tests (scenes have no gaps, each scene
    draws correctly, the small object moves, the video file is real H.264).
  - `ai-service/pytest.ini`: lets the tests import `scripts.*` and later `app.*`.
- **New terms:**
  - *Ground truth:* the known correct answer that results are checked against
    (`sample_scenes.csv`).
  - *Pipe (stdin):* instead of saving 3,750 images to disk, Python writes each frame's raw
    pixels straight into FFmpeg's input.
  - *H.264 / yuv420p:* the video format and colour layout that every browser can play.
  - *Seed:* a starting number for the random generator; the same seed gives the same noise,
    so the video is the same every time.
- **Why this way, and what else was possible:** OpenCV's own `VideoWriter` was the
  alternative, but on Windows it usually writes MPEG-4 Part 2, which browsers cannot play.
  Piping to FFmpeg gives a browser-ready file. Camera noise is added on purpose: without it,
  "nothing changes" would be exactly zero difference, which is too easy a test for frame
  skipping.
- **Bug found while building:** OpenCV 5 only draws text on 8-bit images, so the STOP scene
  crashed although all tests passed, because no test drew that scene. A test now draws every
  scene. Lesson: test every case, not just a few examples.
- **Interview questions and answers:**
  - *Why a synthetic video and not real footage?* The correct times are known exactly, so a
    failure clearly means the code is wrong, not the labels. Real footage comes later for the
    evaluation.
  - *Why add noise to a fake video?* Real cameras never produce two identical frames. Without
    noise the frame-skipping test would pass too easily.

---

### Step 1.3: Reading chunks and skipping frames

- **What it adds:** the first real code of the AI service. `app/video.py` reads a video's
  details, converts it to a browser-friendly MP4 when needed, and pulls 1 frame per second out
  of a chunk. `app/frames.py` decides which of those frames are worth keeping.
- **Why the project needs it:** turning every frame into an embedding would be slow and fill
  the database with near-copies. Skipping repeats saves time and space, but it must never
  skip something small that moves, like a distant person.
- **How it works, with an example:** chunk 2 of the sample video is 120-150 s.
  1. `read_chunk(sample.mp4, 120, 150)` runs FFmpeg once: `-ss 120 -t 30`, then
     `fps=1,scale=640:-2`. It writes 30 small JPEGs to a temporary folder, loads them, and
     deletes the folder. Image *i* shows second 120 + *i*.
  2. `select_frames` shrinks each image to a 64x36 grey copy and compares it with the last
     *kept* frame, block by block (16 x 9 blocks).
  3. Second 121: the small figure moved 20 pixels, the biggest block changed by about 0.06,
     which is above 0.015, so it is kept. The same happens every second until 139.
  4. Each kept frame gets a time span: 120-121, 121-122 and so on, until the chunk's end.

  Real result on the whole sample video (`evaluation/results/frame_skipping_sample_video.txt`):

  | Part of the video | Kept | Why |
  |---|---|---|
  | Shapes, 0-60 s | 8 of 60 | each new shape, plus one every 10 s |
  | STOP and still scene, 60-120 s | 7 of 60 | 60, 70, then 75, 85, 95, 105, 115 |
  | Small figure, 120-140 s | 20 of 20 | it moves every second |
  | Lights brighter, 140-150 s | 2 of 10 | 140 (figure gone), and 145 (light change added up) |
  | **Total** | **37 of 150** | **75% fewer frames, about 2 s** |

  Measured differences between neighbouring frames: camera noise 0.0025-0.0034, small moving
  figure 0.053-0.099, slow light change 0.0034-0.0059. The threshold 0.015 sits safely between
  noise and the figure.

- **Main files:**
  - `app/config.py`: all settings in one place. The storage path is found from the file's own
    location, so it works whichever folder the service is started from.
  - `app/video.py`: `probe`, `is_playable`, `make_playable`, `read_chunk`.
  - `app/frames.py`: `small_gray`, `block_difference`, `select_frames`.
  - `scripts/chunk_report.py`: runs both over a whole video and prints what was kept.
  - `tests/test_video.py`, `tests/test_frames.py`, `tests/conftest.py`: 27 new tests.
- **The most important code:**
  ```python
  d = a - b
  d = np.abs(d - np.median(d))          # ignore the whole room getting lighter
  blocks = d.reshape(9, 4, 16, 4).mean(axis=(1, 3))
  return float(blocks.max())
  ```
  - `a - b`: the change of every pixel of the small grey copies.
  - `- np.median(d)`: if the lights go up, *every* pixel changes by about the same amount.
    Subtracting the typical (median) change removes that, so only real movement is left.
  - `reshape(9, 4, 16, 4).mean(axis=(1, 3))`: cuts the 36 x 64 picture into 9 x 16 blocks of
    4 x 4 pixels and averages each block.
  - `.max()`: the score is the block that changed the most. A small person changes one block
    a lot; averaging the whole frame would dilute that to almost nothing.
- **New terms:**
  - *Probe:* reading a file's details (length, formats) without decoding the whole video.
  - *Codec:* the method used to compress video or sound (H.264, AAC, MPEG-4 Part 2).
  - *Median:* the middle value when all values are sorted; unlike the average, a few big
    changes (the moving person) barely affect it.
  - *Atomic rename:* write to `playable.partial.mp4`, then rename it. A crash halfway never
    leaves a broken file that looks finished.
- **Why this way, and what else was possible:** comparing with the last *kept* frame (not
  the previous one) means slow changes add up and are eventually kept, which is why one
  frame at 145 s was kept during the slow light change. The alternative, comparing
  neighbours, would miss something that creeps in slowly. Another alternative was reading
  frames through a pipe instead of temporary JPEGs; the design's JPEG approach was kept
  because it is simple and fast enough (0.7 s for a 60-second chunk).
- **Interview questions and answers:**
  - *How do you skip repeated frames without missing small things?* Compare small grey
    copies block by block and use the most-changed block, after removing the overall light
    change with the median. Keep one frame every 10 s anyway.
  - *What is the frame reduction?* 75% on the synthetic sample (150 to 37). Real footage
    will differ; the evaluation in Week 4 measures it on real videos.

---

### Step 1.4: SigLIP 2 and a first search

- **What it adds:** `app/embeddings.py` loads SigLIP 2 B/16 once and turns images and
  sentences into 768 numbers each. `scripts/demo_search.py` joins every piece built so far:
  read chunks, skip frames, embed frames, embed the query, rank frames by similarity.
- **Why the project needs it:** this is the core idea. If a sentence finds the right moment in
  a video, the whole approach works; everything after this (API, database, pages) only makes
  it usable and reliable.
- **How it works, with an example:** query "a red circle".
  1. The 37 kept frames of `sample.mp4` are embedded: a (37, 768) table of numbers.
  2. The sentence is tokenized (split into word pieces the model knows) and embedded: 768
     numbers.
  3. Each frame's score is the dot product of its 768 numbers with the query's 768 numbers.
     Because every vector has length 1, this is the cosine similarity.
  4. Sorting by score: the frames at 15-25 s (0.170) and 25-30 s (0.167) come first. The best
     wrong frame scores only 0.074.

  Real results (`evaluation/results/demo_search_sample_video.txt`):

  | Query | Answer | Top 2 | Top-2 score | Best wrong score |
  |---|---|---|---|---|
  | a red circle | 15-30 s | both right | 0.170 / 0.167 | 0.074 |
  | a blue square | 30-45 s | both right | 0.154 / 0.153 | 0.075 |
  | a green triangle | 45-60 s | both right | 0.176 / 0.175 | 0.054 |
  | the word STOP | 60-75 s | both right | 0.176 / 0.175 | 0.095 (red circle) |
  | a small dark figure walking | 120-140 s | all top 5 right | 0.131 | - |

  Queries with no answer in the video (`demo_search_absent_queries.txt`) score at most
  0.057 ("an elephant"), 0.047 ("a person riding a bicycle") and 0.055 ("a yellow star").
  Speed on this laptop's CPU: model load about 20-30 s, 0.42-0.46 s per frame, about 8 s per
  minute of the sample video (it keeps few frames; real footage will keep more).

- **Main files:**
  - `app/embeddings.py`: `Embedder` (model, preprocessing, tokenizer), `embed_images`,
    `embed_text`, and `get_embedder()`, which loads the model only once.
  - `scripts/demo_search.py`: the command-line search, marking each result right or wrong
    with the answer key.
  - `tests/test_embeddings.py`: 7 tests, skipped when the model is not downloaded.
  - `app/config.py`: new `MODEL_CACHE_DIR`, the `models/` folder (1.43 GB, not in Git).
- **The most important code:**
  ```python
  batch = torch.stack([self.preprocess(im) for im in images[i:i + batch_size]])
  parts.append(self.model.encode_image(batch.to(self.device), normalize=True).cpu())
  ```
  - `self.preprocess(im)`: resizes the frame to 224 x 224 and scales the colours exactly the
    way the model was trained.
  - `torch.stack(...)`: puts 8 images together into one batch; the model handles a batch
    faster than 8 single images, and 8 keeps memory low.
  - `normalize=True`: makes every vector length 1, so similarity becomes a simple dot product.
  ```python
  scores = embeddings @ q
  ```
  - One matrix multiplication scores all 37 frames against the query at once.
- **New terms:**
  - *Tokenizer:* splits text into pieces the model has a number for.
  - *Batch:* several inputs processed together in one go.
  - *Inference:* using a trained model, without training it (`torch.inference_mode()`).
  - *Normalize:* scale a vector to length 1, keeping its direction.
  - *Lazy loading:* loading the model on first use instead of when the file is imported.
- **Why this way, and what else was possible:** the model is loaded on first use, not when
  the module is imported as in the design, so tests and scripts that never need it stay fast;
  the effect is the same (loaded once, then kept). The alternative would load 1.4 GB even to
  run a frame-skipping test.
- **Something to notice:** "the word STOP" ranks the red circle third. The model links STOP
  with red, probably from millions of red stop signs. The model knows meaning, not only shapes.
- **Interview questions and answers:**
  - *Why is the similarity a dot product?* Both vectors have length 1, and for vectors of
    length 1 the cosine of the angle between them equals their dot product.
  - *What is a good score?* Scores only rank results; 0.17 is not "17% sure". On the sample
    video real matches scored 0.13-0.18 and absent things at most 0.057, so a minimum score
    can separate them. That minimum is chosen later with the tuning queries.

---

### Step 1.5: The five FastAPI endpoints

- **What it adds:** the AI code becomes a small web service on `127.0.0.1:8000` with five
  endpoints, so the Java backend can use it: `GET /health`, `POST /prepare-video`,
  `POST /process-chunk`, `POST /embed-text`, `POST /embed-image`. Interactive docs at
  `http://127.0.0.1:8000/docs`.
- **Why the project needs it:** Java owns users, jobs and the database but cannot run the AI
  model. Over these five endpoints it asks Python to do exactly the AI and video work, and
  nothing else.
- **How it works, with an example (real run):** Java sends
  `POST /process-chunk {"video_id": 12, "video_path": "videos/12/playable.mp4", "start_sec": 0, "end_sec": 60}`.
  1. Pydantic checks the request: `end_sec` after `start_sec`, at most 120 s, `video_id` at
     least 1. Otherwise the answer is 422 with the reason.
  2. `resolve_in_storage` turns the path into a real file inside `storage/`, or answers 400.
  3. `read_chunk` + `select_frames` + `embed_images`, as in steps 1.3 and 1.4.
  4. Each kept frame gets a 320 px thumbnail, `thumbnails/12/000015.jpg` for the frame at 15 s.
  5. The answer lists every kept frame with its times, thumbnail path and 768 numbers.

  On the sample video, chunk 0-60 s took 4.1 s and returned 8 frames. `/embed-text` took
  0.22 s, `/embed-image` 0.36 s, `/prepare-video` 0.13 s. The red-circle thumbnail and the
  text "a red circle" have similarity 0.168, close to the 0.170 from step 1.4 (the
  thumbnail is smaller and re-compressed).

  | Request | Answer |
  |---|---|
  | path `../../Windows/win.ini` | 400 `Path leads outside storage/` |
  | path `videos/42/original.mp4` (no such file) | 404 `File not found` |
  | `start_sec` 60, `end_sec` 30 | 422 `end_sec must be after start_sec` |
  | a file that is not an image, to `/embed-image` | 400 `File is not a readable image` |

- **Main files:**
  - `app/main.py`: the FastAPI app and the five endpoints; loads the model at start-up.
  - `app/schemas.py`: the shape of every request and response (Pydantic models).
  - `app/paths.py`: `resolve_in_storage`, the path safety check.
  - `tests/test_api.py`, `tests/test_paths.py`: 34 new tests (87 in total).
- **The most important code:**
  ```python
  full = (storage / relative).resolve()
  if not full.is_relative_to(storage):
      raise UnsafePathError(f"Path leads outside storage/: {relative}")
  ```
  - `storage / relative`: joins `storage/` and the path Java sent.
  - `.resolve()`: works out where that really points: `..` parts are removed and links are
    followed. `storage/videos/../../secret.txt` becomes `.../secret.txt`, outside storage.
  - `is_relative_to(storage)`: the final check on the *real* location. Checking the text
    for `..` instead would miss tricks like links or `videos/..\..\x` on Windows.
  - Absolute paths (`/etc/passwd`, `C:\...`, `\\server\share`) are refused even earlier.
- **New terms:**
  - *Endpoint:* one URL plus method (`POST /embed-text`) that a program can call.
  - *FastAPI / uvicorn:* FastAPI defines the endpoints; uvicorn is the web server that runs them.
  - *Pydantic model:* a class that describes the expected data and checks it automatically.
  - *Status codes:* 200 OK, 400 bad request, 404 not found, 413 too large, 422 data invalid.
  - *Path traversal:* an attack that uses `..` to reach files outside the allowed folder.
  - *Idempotent:* doing it twice gives the same result; repeating a chunk is safe.
  - *Lifespan:* code that runs once when the service starts (here: loading the model).
- **Why this way, and what else was possible:** the service listens only on `127.0.0.1`, so
  nothing outside this computer can call it, and it receives paths instead of video bytes,
  because both programs share `storage/`. The alternative, uploading each chunk's video to
  Python over HTTP, would copy gigabytes for nothing. The model is loaded in the lifespan, so
  the 26-second start-up happens once and no request waits for it.
- **Interview questions and answers:**
  - *How do you stop a request from reading files outside storage?* Resolve the path to its
    real location and check it is still inside `storage/`; refuse absolute paths. Tested with
    `..`, drive letters, network paths and empty paths.
  - *Why 422 and not 500 for bad times?* The caller sent invalid data, which is their error,
    and the message says exactly what is wrong. 500 would mean our own code failed.

---

### Step 1.6: Benchmark, and choosing between B/16 and B/32

- **What it adds:** `scripts/benchmark.py`, which measures load time, peak memory, embedding
  speed, processing time per minute of video and quality on the sample queries, for SigLIP 2
  B/16 and B/32. Each model runs in its own process so their memory use does not mix.
- **Why the project needs it:** the database will store 768 numbers per frame from one model,
  and frames from two models can never be compared. So the model is chosen now, before Java
  stores anything; changing it later means processing every video again.
- **How it works, with an example:** for B/16 the script loads the model in a fresh process,
  runs the whole pipeline on `sample.mp4` (read, skip, embed 37 frames), then embeds all 60
  frames of the first minute to see the worst case (a busy video where nothing is skipped),
  and finally checks the five sample queries. Then the same for B/32.

  Real results (`evaluation/results/benchmark_b16_vs_b32.txt`, this laptop's CPU):

  | | B/16 | B/32 |
  |---|---|---|
  | Embedding speed | 0.403 s per frame | 0.166 s per frame |
  | Worst case, 1 hour of video | 22 min | 9 min |
  | Sample video, work per minute | 7.0 s | 3.8 s |
  | Peak memory (whole process) | 1,920 MB | 2,084 MB |
  | Model load | 19.5 s | 17.1 s |
  | Text query | 147 ms | 149 ms |
  | Top result right (5 queries) | 5 of 5 | 5 of 5 |

- **Main files:** `scripts/benchmark.py`; `tests/test_benchmark.py`. The scripts now add the
  `ai-service` folder to Python's search path themselves, so `python scripts/x.py` works
  without setting `PYTHONPATH`.
- **The most important code:**
  ```python
  child = subprocess.run([sys.executable, __file__, str(video), "--one", label], ...)
  ```
  - Each model is measured in a new Python process. Peak memory is "the most this process
    ever used", so measuring both models in one process would mix their numbers.
  ```python
  psapi.GetProcessMemoryInfo.argtypes = [wintypes.HANDLE, ctypes.POINTER(Counters), wintypes.DWORD]
  ```
  - Peak memory comes straight from Windows, without installing anything. Declaring the
    argument types fixed a real bug: without it the call failed silently and reported 0 MB.
    The test `test_peak_memory_is_a_sensible_number` caught it.
- **New terms:**
  - *Benchmark:* a repeatable measurement of speed or resource use.
  - *Peak memory (working set):* the most memory the process used at any moment.
  - *Patch:* the square pieces a vision transformer cuts an image into. B/16 uses 16-pixel
    patches (196 per image), B/32 uses 32-pixel patches (64 per image), so B/32 does less work.
  - *Worst case:* the slowest realistic situation, here a video where every frame is kept.
- **Why B/16 is recommended:** both models found every answer on the synthetic video, so it
  cannot tell them apart. On real photos B/16 is clearly better (52.1% vs 47.2% Recall@1 on
  COCO), and accuracy is the project's main target. Speed matters less here: processing runs
  in the background and only once per video, 22 minutes for the worst-case hour is
  acceptable, and searching is equally fast with both (the text part is the same size). B/32
  stays the backup if processing ever becomes too slow.
- **Interview questions and answers:**
  - *Why did you choose B/16 when B/32 is 2.4 times faster?* Processing is a one-time
    background job, search speed is the same, and B/16 is more accurate on published
    benchmarks; my synthetic test was too easy to separate them.
  - *Why measure each model in a separate process?* Peak memory is per process. In one
    process the second model's number would include the first.

---

### Step 2.1: Create the Spring Boot project

- **What it adds:** the Java backend's skeleton in `backend/`: Spring Boot 4.2.1 on Java 21,
  the Maven wrapper, the libraries from the design, `application.yml` with every setting, and
  `AppProperties`, which loads the `app.*` settings into a checked Java object.
- **Why the project needs it:** Java is the "manager" of the system: users, videos, jobs,
  search and pages. Everything in Weeks 2 and 3 is built inside this project.
- **How it works, with an example:** when the app starts, Spring reads `application.yml`. The
  lines under `app:` (for example `chunk-seconds: 60`) are copied into an `AppProperties`
  object, so later code writes `props.chunkSeconds()` instead of reading text. If someone
  writes `chunk-seconds: 0`, the start stops with an error naming `chunkSeconds`, instead of
  a job failing later. Real run: `mvnw test` -> BUILD SUCCESS, 4 tests passed, 1 skipped (the
  full-application test, which needs PostgreSQL from step 2.2), 84 s including downloads.
- **Main files:**
  - `backend/pom.xml`: the project's libraries and build steps (Maven).
  - `backend/mvnw`, `mvnw.cmd`, `.mvn/`: the Maven wrapper; it downloads the right Maven
    version by itself, so Maven never has to be installed.
  - `src/main/resources/application.yml`: all settings. Secrets come from environment
    variables (`${DB_PASSWORD:}`, `${JWT_SECRET:}`), never from this file.
  - `src/main/java/com/videosearch/config/AppProperties.java`: the typed, validated settings.
  - `src/test/java/com/videosearch/config/AppPropertiesTest.java`: 4 tests, no database needed.
- **The most important code:**
  ```java
  @Validated
  @ConfigurationProperties(prefix = "app")
  public record AppProperties(@NotBlank String storageDir, @Min(10) @Max(300) int chunkSeconds, ...)
  ```
  - `@ConfigurationProperties(prefix = "app")`: fill this object from the `app:` block.
    `chunk-seconds` in YAML becomes `chunkSeconds` in Java automatically.
  - `record`: a short Java class whose fields cannot change after creation; settings should
    not change while the app runs.
  - `@Validated` with `@Min`, `@NotBlank`: check each value at start-up.
- **New terms:**
  - *Spring Boot:* a Java framework that sets up a web server, database access and security
    with sensible defaults, so we write only our own logic.
  - *Maven / pom.xml:* the build tool and its recipe: which libraries to download, how to
    compile, test and package.
  - *Starter:* a Spring Boot package that brings everything for one feature
    (`spring-boot-starter-webmvc` for web pages and REST).
  - *Environment variable:* a setting given by the operating system, used for secrets.
  - *Code coverage (JaCoCo):* which lines of code the tests actually ran.
- **Why this way, and what else was possible:** the project was generated at start.spring.io
  with the exact settings from the design instead of written by hand, so the versions fit
  together. JDK 21 was unpacked from Microsoft's official zip to D: instead of installed,
  because the installer needed an admin prompt and C: is short on space.
- **Interview questions and answers:**
  - *Why is the database password not in application.yml?* The file is in Git (public); the
    password comes from an environment variable, and `${DB_PASSWORD:}` reads it.
  - *What does the Maven wrapper do?* It downloads the exact Maven version the project needs,
    so every computer builds the same way without installing Maven.

---


### Step 2.2: Database schema, entities, repositories

- **What it adds:** the database itself. `V1__init.sql` creates the 5 tables (users, videos,
  processing_jobs, frames, search_history) and the HNSW index; Flyway runs it when the app
  starts. Java classes (entities) for 4 of the tables, repositories to load and save them, and
  a hand-written JDBC `FrameRepository` for the frames: batch insert, "redo this chunk"
  delete, and the similarity search with its filters. The database was set up just before
  this step: PostgreSQL 16.15 + pgvector 0.8.6 from conda-forge, started with `tools\db.ps1`.
- **Why the project needs it:** everything after this stores or reads data: uploads create a
  video and a job (2.3), processing stores frames chunk by chunk (2.3-2.4), search reads
  frames (3.1), login reads users (3.3).
- **How it works, with an example:** the AI service returns 8 frames for chunk 0-60 s of
  video 7. `FrameRepository.deleteRange(7, 0, 60)` removes any frames from an earlier try,
  then `insertAll(7, frames)` stores the 8 in one round trip. Later, "red car" becomes a
  768-number vector; `search(vector, filter, 200)` asks PostgreSQL for the closest frames
  *of this user's videos only*, best first, with `score = 1 - cosine distance`.
  Real runs: the first start against the real `videosearch` database printed
  `Migrating schema "public" to version "1 - init"` and `Successfully applied 1 migration`;
  `\dt` then listed the 5 tables. `mvnw test`: 35 tests, all passing, against a separate
  `videosearch_test` database (each test is rolled back, so it stays empty).
- **Main files:**
  - `backend/src/main/resources/db/migration/V1__init.sql`: the schema from DESIGN.md 9.1.
  - `entity/User`, `Video`, `ProcessingJob`, `SearchHistory` + enums `Role`, `JobStatus`,
    `QueryType`: one Java class per table row.
  - `repository/UserRepository` etc.: interfaces; Spring Data writes the SQL from the method
    name, e.g. `findByIdAndOwnerId`.
  - `repository/FrameRepository.java`: the frames table in plain SQL.
  - `dto/NewFrame`, `FrameMatch`, `FrameSearchFilter`: data going in and out of it.
    `NewFrame` refuses an embedding that does not have exactly 768 numbers.
  - Tests: `BackendApplicationTests` (schema), `JpaRepositoriesTest`, `FrameRepositoryTest`,
    `NewFrameTest`; `DatabaseTest` marks the tests that use the test database.
  - `evaluation/iterative_scan_check.sql` and its output in `evaluation/results/`.
- **The most important code:**
  ```java
  @Transactional(readOnly = true)
  public List<FrameMatch> search(float[] query, FrameSearchFilter filter, int limit) {
      jdbc.execute("SET LOCAL hnsw.ef_search = 200");
      jdbc.execute("SET LOCAL hnsw.iterative_scan = strict_order");
      ... "WHERE v.owner_id = :userId" ... "ORDER BY f.embedding <=> CAST(:query AS vector) LIMIT :limit"
  ```
  - `@Transactional`: the two `SET LOCAL` lines and the query run on the same connection in
    one transaction; `SET LOCAL` is forgotten when the transaction ends.
  - `ef_search = 200`: the index looks at 200 candidates instead of 40.
  - `iterative_scan = strict_order`: if the owner filter throws candidates away, keep
    searching the index. Measured: with 5,000 frames of one user and 5 of another, the
    second user got **0** results without it and **4 of 5** with it.
  - `:userId`, `:query`: values are passed as parameters, never pasted into the SQL text, so
    a search can never change the SQL (no SQL injection).
- **New terms:**
  - *Flyway migration:* a numbered SQL file (`V1__...`) run once and recorded in
    `flyway_schema_history`; changes later go in `V2__...`, never by editing V1.
  - *Entity / JPA / Hibernate:* a Java class mapped to a table; Hibernate writes the SQL.
    `ddl-auto: validate` makes Hibernate check, at start-up, that the classes match the tables.
  - *Repository:* the class that talks to the database for one kind of data.
  - *JDBC:* Java's plain way of sending SQL. `batchUpdate` sends many inserts at once.
  - *HNSW index:* a graph of "neighbour" vectors that finds close vectors without comparing
    against every row. Approximate: very fast, usually but not always finds every match.
  - *Query planner:* PostgreSQL's part that picks *how* to run a query. On a small table it
    may read every row instead of using the index (exact and still fast).
  - *Transaction rollback:* undoing everything a transaction did; tests use it to stay clean.
- **Why this way, and what else was possible:** JPA for the simple tables (little code), JDBC
  for frames, which are never edited and carry 768 numbers each: JPA would load and track
  them for nothing, and pgvector's operators are plain SQL anyway. The alternative, a JPA
  entity for frames with a custom vector type, was not chosen. Tests use a real PostgreSQL
  test database, not an in-memory one like H2, because H2 has no pgvector.
- **Interview questions and answers:**
  - *Why can't a user see someone else's frames?* The search SQL always has
    `WHERE v.owner_id = :userId`, filled from the logged-in user, never from the request. A test
    checks it.
  - *What happens if the same chunk is processed twice?* Its old frames are deleted first
    (`start_sec` in [start, end)), and a UNIQUE (video_id, start_sec) rule stops duplicates.

---

### Step 2.3: Upload and chunked background processing

- **What it adds:** the first time Java and Python work together. `POST /api/videos` checks
  and stores an upload and creates a QUEUED job; a single background worker then asks Python to
  prepare the video and processes it in 60-second chunks, saving each chunk's frames and the
  progress together. `GET /api/videos` shows the library with status and progress. A model
  check stops a job if Python runs a different model than the database holds.
- **Why the project needs it:** without it nothing gets into the database to search. It is
  also where reliability starts: a job survives a failed chunk and can continue from it.
- **How it works, with an example (real run):** `curl -F file=@sample.mp4 .../api/videos`
  answered `201 {"videoId":2,"jobId":2,"status":"QUEUED"}`. After the upload's transaction
  committed, the worker called `/health` (B/16, 768: fine), `/prepare-video` (150 s, already
  playable, so 3 chunks), then `/process-chunk` for 0-60, 60-120 and 120-150 s. The library
  showed 33%, 67%, then COMPLETED 100% with 8 + 7 + 22 = **37 frames**, exactly what step 1.3
  measured, in about 30 s. With the backend set to expect B/32 the next upload FAILED at once:
  "The AI service uses model ...B-16..., but this database holds embeddings from ...B-32...".
- **Main files:**
  - `controller/VideoController.java`: the two endpoints.
  - `service/VideoService.java`: upload checks, saving the file as `videos/{id}/original.mp4`,
    creating the video and job; the library.
  - `service/VideoFiles.java`: extension, first-bytes check, title and tag clean-up.
  - `service/AiServiceClient.java`: calls Python with timeouts; turns every failure into a
    readable message.
  - `service/ProcessingService.java`: the worker. `service/ChunkStore.java`: one chunk, one
    transaction. `service/ChunkPlan.java`: where chunks start and end. `service/JobQueue.java`:
    starts the worker after commit.
  - `config/AsyncConfig.java` (one worker thread), `config/SecurityConfig.java` and
    `service/TestUserProvider.java` (temporary until login), `exception/GlobalExceptionHandler.java`.
  - Tests: `VideoUploadTest`, `ProcessingServiceTest` (against `support/FakeAiService`, a small
    stand-in for Python), `AiServiceClientTest`, `ChunkPlanTest`, `VideoFilesTest`.
- **The most important code:**
  ```java
  for (int i = work.chunksDone; i < plan.count(); i++) {
      checkModel();                                   // same model as the database?
      ChunkResult result = ai.processChunk(videoId, path, plan.start(i), plan.end(i));
      chunkStore.save(jobId, videoId, i, start, end, result);   // one transaction
  }
  ```
  - The loop starts at `chunksDone`, so a rerun continues after the last saved chunk.
  - `ChunkStore.save` deletes the chunk's old frames, inserts the new ones and sets
    `chunks_done = i + 1` together: a crash leaves either the whole chunk or none of it.
  - `@TransactionalEventListener(AFTER_COMMIT)` in `JobQueue`: the worker starts only after the
    upload is saved, or it might look for a job that is not in the database yet.
- **New terms:**
  - *Multipart upload:* how a browser or curl sends a file plus form fields in one request.
  - *@Async / thread pool:* run a method on another thread; our pool has exactly one thread,
    so videos are processed one after another.
  - *Transaction commit:* the moment saved changes become real and visible to others.
  - *Timeout:* how long to wait for an answer before giving up.
  - *HTTP/2 upgrade (h2c):* a request asking the server to switch to HTTP/2; uvicorn does not
    support it and dropped the body, so the client now speaks HTTP/1.1.
  - *Fake (test double):* a small stand-in for a real service, here a mini HTTP server that
    answers like Python.
  - *Problem details (RFC 9457):* a standard JSON shape for error answers.
- **Why this way, and what else was possible:** short transactions per step instead of one
  around the whole job (a job takes minutes and mostly waits for Python; a long transaction
  would hold locks and lose everything on failure). A message queue such as Kafka was rejected
  in the design: one in-memory queue and restart recovery are enough for one computer.
- **Interview questions and answers:**
  - *What happens if Python crashes in the middle of a video?* The chunk call fails, the job
    becomes FAILED with the reason, and the chunks already saved stay; a rerun starts at
    `chunks_done`. A test fails chunk 2, reruns, and checks no chunk is done twice.
  - *Your tests passed but the real run failed. Why, and what did you change?* The fake server
    accepted an HTTP/2 upgrade that uvicorn does not; the fake now behaves like uvicorn, and the
    tests fail without the fix.

---

### Step 2.4: Progress, retry and restart recovery

- **What it adds:** `GET /api/jobs/{id}` (status and progress), `POST /api/jobs/{id}/retry`
  (continue a FAILED job), `JobRecovery` (at start-up, queue every job that was unfinished when
  the application stopped), `GET /api/videos/{id}` and `GET /api/videos/{id}/stream` (play a
  video, with jumping). Other users' jobs and videos answer 404.
- **Why the project needs it:** real systems crash. Without this a job hit by a Python crash or
  a restart would stay stuck forever, or start again from zero and store frames twice.
- **How it works, with an example (real runs):**
  - Python was killed right after chunk 1 of video 5: the job became FAILED, "The AI service at
    http://127.0.0.1:8000 is not reachable. Is it running?". After restarting Python,
    `POST /api/jobs/5/retry` answered QUEUED, "continues from chunk 1"; the log said
    `processing video 5 from chunk 1`, and the job ended with 37 frames at 37 distinct moments.
  - The backend itself was killed after chunk 1 of video 6: the database still said PROCESSING
    1/3. On restart: `Recovering 1 unfinished job(s): [6]`, `from chunk 1`, 37 frames, no duplicates.
  - An iPhone-style HEVC .mov was converted to H.264 MP4; in headless Edge the original gave sound
    only (picture 0x0), the converted stream played 640x360 and jumped to 100 s.
- **Main files:**
  - `service/JobService.java`, `controller/JobController.java`: status and retry.
  - `service/JobRecovery.java`: start-up recovery.
  - `VideoService.detail/playableFile`, `VideoController.detail/stream`.
  - `exception/NotFoundException` (404), `ConflictException` (409).
  - Tests: `JobApiTest` (8), two crash tests added to `ProcessingServiceTest`.
- **The most important code:**
  ```java
  @EventListener(ApplicationReadyEvent.class)
  public void recoverUnfinishedJobs() {
      List<Long> ids = tx.execute(s -> ...findByStatusIn(QUEUED, PROCESSING) -> set QUEUED ...);
      ids.forEach(processing::process);
  }
  ```
  - `ApplicationReadyEvent`: runs once the application has fully started.
  - The status change is committed *before* the jobs are handed to the worker, so the worker
    sees them. Each job continues from its `chunks_done`.
  - Retry: `if (job.getStatus() != FAILED) throw new ConflictException(...)`, so a running or
    finished job is never started twice.
- **New terms:**
  - *Recovery:* bringing work back after a crash, from what was saved.
  - *HTTP Range request / 206 Partial Content:* the browser asks for bytes 500-599 only; that is
    how a video player jumps without downloading the whole file.
  - *HEVC (H.265):* the newer video format iPhones record in; not every browser can show it.
  - *409 Conflict:* the request is valid but not possible in the current state.
- **Why this way, and what else was possible:** progress is saved per chunk in the database,
  so recovery only needs to look at `chunks_done`; nothing about the in-memory queue has to be
  saved. The alternative, a persistent queue (a jobs table polled by the worker, or Kafka), adds
  moving parts the database already provides.
- **Interview questions and answers:**
  - *What happens to a job when the server restarts in the middle?* It is still PROCESSING in the
    database; at start-up `JobRecovery` queues it again and it continues from `chunks_done`. Tested
    with a real kill: 37 frames, no duplicates.
  - *Why return 404, not 403, for another user's video?* 403 would confirm the video exists;
    404 reveals nothing.

---

### Step 3.1: Text search, filters, clips and history

- **What it adds:** `POST /api/search` (type a sentence, get the best clips of your own videos),
  `GET /api/search/history` (your latest 20 searches) and `GET /api/frames/{id}/thumbnail` (the
  picture for a clip). Optional filters: some videos only, a tag, an upload date range, how many
  clips (`topK`, 1-50, default 10).
- **Why the project needs it:** this is the search engine itself. Everything before it only got
  the frames into the database.
- **How it works, with an example (real run on the sample video):**
  1. `{"query": "a red circle"}` arrives. It is checked (not empty, at most 500 characters).
  2. `ModelGuard` asks Python's `/health` which model is loaded: it must be the frames' model.
  3. Python's `/embed-text` turns the sentence into 768 numbers (about 0.2 s).
  4. `FrameRepository.search` asks pgvector for the 200 most similar frames of this user
     (HNSW index, with the filters in the same SQL).
  5. `ClipBuilder` turns those frames into clips: the best frame at 15 s (score 0.1699) starts a
     clip, which grows over neighbours up to 3 s away that score at most 0.03 lower:
     clip **15-30 s**, exactly the red circle scene.
  6. The search is saved in the history, and the answer is sent:
     `{"latencyMs": 250, "noGoodMatch": false, "clips": [{"startSec": 15, "endSec": 30,
     "score": 0.1699, "thumbnailUrl": "/api/frames/3/thumbnail", ...}, ...]}`.
  - `evaluation/api_search_check.py` (output in `evaluation/results/api_search_sample_video.txt`):
    top clip right for 5 of 5 queries; four clips lie fully inside the answer; latency
    228-250 ms (the first search 753 ms).
- **Main files:**
  - `service/SearchService.java`: checks the request, runs steps 2-6, builds the response.
  - `service/ClipBuilder.java`: frames to clips, a direct port of the Python in DESIGN.md 10.4.
  - `service/ModelGuard.java`: the model check, now shared by processing and search.
  - `controller/SearchController.java`, `controller/FrameController.java`.
  - `dto/SearchRequest`, `SearchResponse`, `ClipResponse`, `HistoryResponse`, `Embedding`.
  - `exception/GlobalExceptionHandler.java`: now based on Spring's `ResponseEntityExceptionHandler`;
    AI-service problems answer 503.
  - Tests: `ClipBuilderTest` (9, one compares with the Python reference's output),
    `SearchApiTest` (7). 94 backend tests in total.
- **The most important code:**
  ```java
  modelGuard.check();                       // the query must come from the frames' model
  float[] embedding = ai.embedText(query);
  List<FrameMatch> hits = frames.search(embedding, filter, 200);
  List<Clip> clips = ClipBuilder.build(hits, topK, margin, gap, maxLen, minTextScore);
  ```
  - The model check is needed here too: a B/32 query vector has 768 numbers like B/16, so the
    database would answer, but with meaningless scores.
  - In `ClipBuilder`, seeds are taken best first. A neighbour joins only if
    `h.score() >= best - margin` and the clip stays `<= maxLen`; frames already in a clip are
    never used twice.
  - Why not simply join all matches that touch? In a short video nearly every frame is in the
    200 results, so everything would join into one 150-second "clip".
- **New terms:**
  - *Query embedding:* the 768 numbers for the search sentence, compared with every frame's.
  - *Clip margin / gap:* how much worse (0.03) and how far away (3 s) a frame may be to join a clip.
  - *503 Service Unavailable:* our server is fine, but something it depends on (Python) is not.
  - *ResponseEntityExceptionHandler:* Spring's base class that already turns its own errors
    (broken JSON, unknown URL, file too large) into proper answers.
- **What the real run showed:** for "a small dark figure walking" the top clip was 95-125 s with
  only 5 of its 30 s in the answer: the still scene before the figure scores within 0.03 of it.
  `clip-margin` and `min-text-score` are tuned on the 20 tuning queries in step 4.2. Until then
  absent things ("an elephant", best 0.057) still return clips, because `min-text-score` is 0.0.
- **Why this way, and what else was possible:** clips are built in Java from 200 database
  results, so the database does the heavy part (the index) and the clip rules stay easy to test
  without a database. The alternative, building clips in SQL with window functions, is harder to
  read and test, and the rules would be written twice (SQL and the Python evaluation script).
- **Interview questions and answers:**
  - *How does a typed sentence find a moment in a video?* SigLIP 2 turns the sentence into 768
    numbers in the same space as the frame pictures; pgvector finds the frames with the most
    similar numbers, and nearby good frames are joined into a clip.
  - *Why can't you just return the top 10 frames?* Neighbouring frames of one scene would fill
    all 10 places; clips show each moment once, with a start and an end to play.

---

### Step 3.2: Search by photo

- **What it adds:** `POST /api/search/image`: upload a photo (multipart field `file`, at most
  10 MB) and get clips that look like it, with the same filters as text search (`videoIds`, `tag`,
  `fromDate`, `toDate`, `topK` as form fields). The history records it as IMAGE with the file name.
- **Why the project needs it:** some things are easier to show than to describe, e.g. a photo of
  a particular car or logo (FR-10).
- **How it works, with an example (real run on the sample video):**
  1. A new drawing of a red circle on white (never in the video) is uploaded as `query.jpg`.
  2. Java checks it is not empty and at most 10 MB, then the model check runs.
  3. `AiServiceClient.embedImage` sends the bytes to Python's `/embed-image` (multipart, field
     `file`) and gets 768 numbers back.
  4. From here it is exactly the text search: 200 closest frames, clips, history.
  5. Answer: clip **15-30 s**, score 0.7974, the red circle scene.
  - `evaluation/api_image_search_check.py` (output in
    `evaluation/results/api_image_search_sample_video.txt`): new drawings 5 of 5 right; changed
    video frames (cropped, 25% brighter, turned 3 degrees, JPEG quality 60) 4 of 5.
- **Main files:**
  - `service/SearchService.java`: `searchImage`, and one shared private `search(...)` that both
    searches use; only the embedding and the minimum score differ.
  - `service/AiServiceClient.java`: `embedImage` (multipart), Python's 400 becomes our 400.
  - `controller/SearchController.java`: `POST /api/search/image`.
  - Tests: 3 new photo tests in `SearchApiTest`, `PhotoNameTest`; the fake AI service has
    `/embed-image` and, like Python, answers 422 "Field required" without the `file` field.
- **The most important code:**
  ```java
  return search(userId, QueryType.IMAGE, photoName(photo.getOriginalFilename()),
          () -> ai.embedImage(bytes), settings.minImageScore(), filters);
  ```
  - A `Supplier<float[]>` passes "how to get the embedding" into the shared search, so the
    model check, timing, clips and history are written once.
  - `minImageScore`, not `minTextScore`: photo scores are on another scale (below).
  - In `embedImage`, a 400 from Python (not a picture) becomes a `BadRequestException`: the user
    sent a wrong file, which is not an AI-service outage (503).
- **What the real run showed:**
  - Photo scores are 0.64-0.90, text scores 0.05-0.18: picture-to-picture is much more similar
    than text-to-picture. One shared minimum score could not work for both.
  - Random noise scores 0.69, higher than a yellow star (0.65), and right answers only reach
    0.80-0.90: a minimum score alone will separate "absent" photos poorly. Tuned in step 4.2.
  - The miss: a changed frame of the small figure matched the empty room. The figure is a few
    pixels; a photo is compared as a whole picture, so the background decides.
  - The first photo search took 4.6 s (the image path's first use); afterwards 449-687 ms.
- **New terms:**
  - *Multipart/form-data:* the format a browser uses to send a file together with form fields.
  - *Supplier:* a Java function with no input that returns a value; here "get the embedding".
  - *Image-to-image similarity:* comparing two pictures' embeddings; scores run much higher than
    text-to-image.
- **Why this way, and what else was possible:** the photo goes through Java to Python, so the
  browser talks to one server and all checks and ownership rules stay in Java. The alternative,
  letting the browser call Python's `/embed-image` directly and send the numbers to Java, would
  expose the AI service and let a client send any vector it likes.
- **Interview questions and answers:**
  - *How can the same index answer text and photo searches?* SigLIP 2 puts pictures and text in
    one 768-number space, so a photo's embedding is compared with frame embeddings the same way.
  - *Why a separate minimum score for photos?* Measured: photos score 0.64-0.90, text 0.05-0.18.

---

### Step 3.3: Login, CSRF, roles and ownership checks

- **What it adds:** real accounts. `POST /api/auth/register`, `/login`, `/logout`,
  `GET /api/auth/me`, and for the ADMIN role `GET /api/admin/users`. Every other endpoint now
  needs a login and works on the logged-in user's own videos (an ADMIN: everyone's). The
  temporary test user and the open API are gone.
- **Why the project needs it:** without it anyone on the computer could see, play and search
  every video. It is also the most common interview topic for a Spring Boot project.
- **How it works, with an example (real run):**
  1. Asha registers: her password is stored only as a BCrypt hash (`$2a$10$...`), and the answer
     sets the cookie `AUTH_TOKEN` (HttpOnly, SameSite=Lax, 120 minutes) holding a signed JWT with
     her user id.
  2. Every later request sends the cookie automatically. `JwtAuthenticationFilter` checks the
     signature and expiry, loads Asha from the database and marks the request as hers.
  3. Asha uploads the sample (video 2). Ben, logged in, asks for `/api/videos/2`: 404 "Video 2
     was not found." The service looked for video 2 *owned by Ben* and found nothing.
  4. A POST with Asha's cookie but without the `X-XSRF-TOKEN` header: 403 "The security token
     (CSRF) is missing or out of date."
  5. An account promoted to ADMIN with one SQL line got `/api/admin/users` on the very next
     request with the same cookie, because the filter reloads the user every time.
- **Main files:**
  - `security/JwtService.java`: makes and checks tokens; builds the login and logout cookies;
    refuses to start without a `JWT_SECRET` of at least 32 bytes.
  - `security/JwtAuthenticationFilter.java`: cookie, then token, then user, on every request.
  - `security/CsrfCookieFilter.java`: makes every answer carry the `XSRF-TOKEN` cookie.
  - `security/CurrentUser.java`: the logged-in user; `ownerScope()` is their id, or null for an ADMIN.
  - `config/SecurityConfig.java`: CSRF, no sessions, which URLs need which role, 401/403 as JSON.
  - `service/AuthService.java`, `controller/AuthController.java`, `controller/AdminController.java`.
  - All controllers now take `@AuthenticationPrincipal CurrentUser`; `VideoService`, `JobService`,
    `SearchService`, `FrameRepository` check the owner (or not, for an ADMIN).
  - Tests: `AuthApiTest` (8), `AccessApiTest` (5), `JwtServiceTest` (6), one admin search test;
    the older API tests now log in with a real cookie (`support/Login`). 118 in total.
  - `evaluation/api_client.py`: the check scripts log in like a browser (password from `VS_PASSWORD`).
- **The most important code:**
  ```java
  jwt.userId(token).flatMap(users::findById).map(CurrentUser::of).ifPresent(user -> {
      var auth = UsernamePasswordAuthenticationToken.authenticated(user, null,
              List.of(new SimpleGrantedAuthority("ROLE_" + user.role().name())));
      ...SecurityContextHolder.setContext(context);
  });
  ```
  - `jwt.userId(token)` is empty for a changed, made-up or expired token, so the request stays
    anonymous and protected URLs answer 401.
  - `users::findById`: a deleted user's token stops working at once.
  - `ROLE_ADMIN` is what `hasRole("ADMIN")` on `/api/admin/**` checks.
  ```java
  return (user.isAdmin() ? videos.findById(id) : videos.findByIdAndOwnerId(id, user.id()))
          .orElseThrow(() -> new NotFoundException("Video " + id + " was not found."));
  ```
  - The owner is part of the query itself, so there is no way to forget the check after loading.
- **New terms:**
  - *JWT (JSON Web Token):* a small signed note "user 2, valid until 16:22". Anyone can read it,
    only the server can sign it, so a changed note fails the check.
  - *HttpOnly cookie:* a cookie page scripts cannot read, so an injected script cannot steal it.
  - *SameSite=Lax:* the browser does not send the cookie with other sites' background requests.
  - *CSRF (cross-site request forgery):* another site making your browser send a request to ours
    with your cookies. Blocked by the token: other sites can make the browser send it, but cannot read it.
  - *BCrypt:* a deliberately slow password hash with a built-in random salt.
  - *Stateless:* the server keeps no session; everything it needs is in the signed token.
  - *401 vs 403:* 401 "who are you?" (log in); 403 "I know who you are, but no".
- **What the real run and tests found:**
  - `csrf.spa()` alone did not write the `XSRF-TOKEN` cookie (a test caught it), so the
    documented `CsrfCookieFilter` was added.
  - spring-security-test's `csrf()` sends the masked token, which `spa()` refuses in a header;
    the tests now send the token exactly like a browser script (cookie + same value in the header).
  - Breaking the code on purpose: without the owner check 3 tests fail; with CSRF off 2 fail.
- **Why this way, and what else was possible:** a JWT in an HttpOnly cookie needs no session
  storage and works for `<video>` and `<img>`, which cannot send an `Authorization` header. The
  common alternative is a normal server session (`JSESSIONID`): simpler, and logout really ends
  it, but the server must keep session state. A JWT in `localStorage` with an `Authorization`
  header was rejected: any injected script could read it, and `<video>` could not send it.
- **Interview questions and answers:**
  - *Why keep CSRF protection if you use JWTs?* Because the JWT is in a cookie, and the browser
    sends cookies automatically, also with requests another site triggers. CSRF only goes away
    when the token is sent by hand in a header.
  - *How do you stop one user from seeing another's video?* The owner is part of every query
    (`findByIdAndOwnerId`); someone else's video answers 404, like one that does not exist.

---

### Step 3.4: Web pages and video player

- **What it adds:** the part a person actually uses: login and register pages, the library
  (upload with a progress bar, Play, Search, Edit, Retry, Delete), the search page (text or photo,
  filters, result cards, recent searches) and the player that starts at the clip. Also FR-8:
  `PATCH /api/videos/{id}` (rename, tags) and `DELETE /api/videos/{id}`.
- **Why the project needs it:** until now everything worked only through scripts. The design's
  "done" check is "the whole flow works in the browser".
- **How it works, with an example (real run in headless Edge):**
  1. Opening `/` without a login sends the browser to `/login`. After logging in, Thymeleaf
     sends the library page: the navbar with "Chitra" and an empty table.
  2. `library.js` asks `GET /api/videos` and fills the table. Chitra picks `sample.mp4` and presses
     Upload; `Api.upload` posts it with the CSRF header and shows the upload percentage. The new row
     is asked about every 2 s: "chunk 0 of 3", "33%", "67%", then COMPLETED with 37 frames (21 s).
  3. She renames the video to `<img src=x onerror="...">`. The title shows as those exact
     characters; no picture element is made and nothing runs.
  4. Search "a red circle": the first card is "0:15 – 0:30 · score 0.170" and links to
     `/videos/6?t=15&end=30`. The player waits for `loadedmetadata`, jumps to 15 s and plays: 2 s
     later it was at 17.1 s.
  5. Ben logs in: empty library; `/videos/6` says "This video was not found."; his search finds nothing.
  6. Chitra presses Delete and confirms: the row goes, and `storage/videos/6` and `thumbnails/6` are gone.
- **Main files:**
  - `controller/PageController.java`: the page addresses; puts the user (and video id) in the page.
  - `templates/*.html`: `fragments.html` (shared head and navbar), `login`, `register`, `library`,
    `search`, `player`, `error`. Only the shell; the data comes from the API.
  - `static/js/api.js`: the one place that talks to the server (CSRF header, error messages, 401 to
    `/login`), plus `el()` that builds elements safely. `auth.js`, `library.js`, `search.js`,
    `player.js`: one per page. `static/css/app.css`: the few styles Bootstrap does not cover.
  - `config/SecurityConfig.java`: the CSP header; pages redirect to `/login`, the API answers 401.
  - `service/VideoService.java` `update` and `delete`; `VideoController` `PATCH` and `DELETE`;
    `VideoRepository.deleteDirectly`; `dto/VideoUpdateRequest`.
  - `pom.xml`: Bootstrap 5.3.8 as a webjar.
  - Tests: `VideoManageTest` (5), `PageTest` (6). 129 in total.
  - `evaluation/browser_flow_check.py`: clicks through the whole app in headless Edge.
- **The most important code:**
  ```javascript
  function el(tag, props = {}, ...children) {
    const node = document.createElement(tag);
    for (const [key, value] of Object.entries(props)) {
      if (key === "text") node.textContent = value;          // text, never HTML
      else if (key.startsWith("on")) node.addEventListener(key.slice(2), value);
      else node.setAttribute(key, value);
  ```
  - Every title, tag, query and error message reaches the page through `text`, so `textContent`,
    which never reads its value as HTML. No code anywhere sets `innerHTML`.
  - Click handlers are real functions (`addEventListener`), not `onclick="..."` text, which the CSP
    would block anyway.
  ```java
  videos.deleteDirectly(video.getId());                 // DELETE FROM Video v WHERE v.id = :id
  TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      public void afterCommit() { storage.deleteFolder("videos/" + videoId); ... }
  ```
  - One SQL `DELETE`; the database removes the job and frames itself (`ON DELETE CASCADE`).
  - Files are deleted only after the database change is final. If the transaction failed, the
    files would still be there to match the rows.
  - Before this, a running job is refused with 409, because the worker would keep writing frames.
- **New terms:**
  - *Thymeleaf:* fills HTML templates on the server; `th:text` escapes text the same way `textContent` does.
  - *Webjar:* a front-end library (Bootstrap) packed as a Maven dependency and served by Spring
    from `/webjars/...`, so it is versioned with the code and needs no internet.
  - *CSP (Content-Security-Policy):* a header that tells the browser where scripts, styles,
    pictures and videos may come from. Ours: only from our own server, and no inline code.
  - *XSS (cross-site scripting):* text typed by one user running as code in another's browser.
  - *`loadedmetadata`:* the video event that fires once the browser knows the length and size;
    setting `currentTime` before it does not stick.
  - *DevTools protocol:* the remote-control channel built into Edge and Chrome; the check script uses it.
- **What the real run and tests found:**
  - Delete first failed with 500 (`TransientPropertyValueException`): the loaded job still pointed
    at the deleted video. Fixed with one JPQL `DELETE` that clears the loaded objects.
  - The browser reported no script errors and no CSP violations. An `onerror` handler injected
    straight into our page was blocked and reported by the CSP, and the same one ran on a page
    without the header, so the CSP is a real second guard behind `textContent`.
- **Why this way, and what else was possible:** server-made page shells plus small JavaScript files
  that call the same REST API the scripts and tests use: one set of checks, no build step, nothing
  to install. The alternative was a React or Vue front end: smoother for big apps, but a second
  project with npm and a build, much more than five pages need. Filling every page fully with
  Thymeleaf was the other option, but live progress and search without reloading need JavaScript anyway.
- **Interview questions and answers:**
  - *How do you stop XSS?* User text goes into the page only as text (`textContent`, `th:text`),
    never as HTML. A strict CSP is the second layer: even if a mistake let HTML in, inline scripts
    and handlers would not run.
  - *Why can't deleting a video just delete the files first?* If the database delete then failed,
    rows would point at missing files. So the rows go first, and the files only after the commit;
    at worst an orphan folder is left and logged.

---

### Step 4.1: Remaining tests and coverage report

- **What it adds:** the tests the design still asked for, chosen by reading the coverage report
  instead of guessing, and a saved coverage summary. 176 backend tests (from 129) and 89 Python tests.
- **Why the project needs it:** step 4.2 changes settings and runs the final evaluation; these tests
  make sure nothing breaks while doing so. Coverage also shows untested places honestly.
- **How it works, with an example (real run):**
  1. `mvnw clean test` runs every test with the JaCoCo agent, which records each line and branch
     that ran. It writes `backend/target/site/jacoco/index.html` (to click through) and `jacoco.csv`.
  2. Before this step the report said, for example, that `StorageService`'s "path outside the storage
     folder" line and the AI client's 413, timeout and wrong-size paths had never run.
  3. Tests were written for those. `evaluation/coverage_summary.py` reads the CSV and saved
     `evaluation/results/coverage_backend.txt`: all lines 96.7%, branches 89.8%, services 96.1%.
     The same script at the previous commit gave 94.3%, 82.6% and 92.2%, and `StorageService` was
     the only service class below the 80% target (72.4%, now 82.8%).
  4. Breaking the code on purpose: making photo search use the text minimum failed only the new
     `SearchServiceTest`; the 11 API search tests stayed green because both minimums are 0.0 for now.
- **Main files:**
  - `service/SearchServiceTest.java`, `ProcessingServiceUnitTest.java`, `AuthServiceTest.java`:
    Mockito unit tests: the database and the AI service are replaced by mocks.
  - `service/StorageServiceTest.java`: `../`, absolute paths, the folder itself, empty paths.
  - `service/AiServiceClientErrorTest.java`: a tiny local HTTP server sends bad answers on purpose.
  - `service/ClipBuilderTest.java`: empty input, and 500 seeded random searches checking the rules.
  - `controller/VideoManageTest.java`: locked folder, missing file, 500 without internal details.
  - `backend/pom.xml`: Mockito loaded as a Java agent. `AiServiceClient`: a constructor that takes
    timeouts, so the timeout test takes half a second instead of ten.
  - `evaluation/coverage_summary.py`.
- **The most important code:**
  ```java
  doThrow(new AiServiceException("...another model")).when(modelGuard).check();
  assertThatThrownBy(() -> service.searchText(ASHA, text("gate"))).isInstanceOf(AiServiceException.class);
  verifyNoInteractions(ai, frames, history);
  ```
  - `doThrow(...).when(mock)` makes the mock fail; the test then checks what did *not* happen:
    no embedding asked, no database search, nothing saved. That is hard to see without mocks.
  ```java
  Random random = new Random(42);
  for (int run = 0; run < 500; run++) { ... ClipBuilder.build(hits, k, 0.03, 3.0, 30.0, minScore); ... }
  ```
  - Instead of one hand-made example, 500 random inputs, each checked against rules that must always
    hold (no overlap, at most 30 s, best first). The fixed seed 42 makes any failure repeatable.
- **New terms:**
  - *Mock:* a stand-in object whose answers the test decides, and which records how it was called.
  - *Spy:* the real object, with single methods replaced (used to make one folder delete fail).
  - *Line and branch coverage:* the share of lines, and of if/else directions, that tests ran.
  - *Invariant (property-based) test:* checks a rule on many generated inputs instead of one example.
  - *Java agent:* code the JVM loads before the program starts; JaCoCo and Mockito both use one.
- **Why this way, and what else was possible:** most tests run against the real database and a fake
  AI service, because that catches SQL and wiring mistakes; Mockito is used where a mock shows
  something those cannot: an order of calls, a call that must not happen, a race. Testcontainers
  (a fresh PostgreSQL in Docker per run) was the alternative for the database tests; not needed here,
  since a separate real test database already exists, and there is no Docker on this machine.
- **Interview questions and answers:**
  - *Is 100% coverage the goal?* No. Coverage shows what never ran, not what is checked. A test with
    no assertion covers lines too. Breaking the code on purpose shows whether tests really check.
  - *When do you use a mock instead of the real thing?* When the real thing is slow, hard to make
    fail (a race, a timeout), or when the point is what must *not* be called.

---

### Steps 4.2 and 4.3 (reduced): minimum scores, and the README

- **What it adds:** the two minimum scores that decide when the app says "No good match found",
  chosen on tuning queries and checked once on separate queries; and `README.md`, the repository's
  front page. Reduced by decision: no real footage, no CLIP comparison, no demo video.
- **Why the project needs it:** with both minimums at 0.0, every search returned clips, even
  "an elephant". And a repository without a README tells nobody what it is or how to run it.
- **How it works, with an example (real run on the synthetic video):**
  1. Two query files were written first, before any search: 20 tuning queries (15 with an answer,
     5 without) and 15 check queries (10 + 5), in new wording.
  2. With both minimums at 0.0, every tuning query returned its best clip. "someone walking" scored
     0.0927 and was right; "snow falling" scored 0.0716 with nothing to find.
  3. The rule, fixed in advance, took the value between them with the most right decisions:
     **0.082** for text. For photos the same rule gave **0.742**.
  4. With those values set, the check set ran once: "a man walking slowly" (0.1012) is shown,
     "a cat sleeping" gets "No good match". A plain sky picture (0.767) still got a clip: photo
     scores of plain pictures are too close to real matches. It was reported, not re-tuned.
- **Main files:**
  - `evaluation/queries/`: the two query sets and how they were made.
  - `evaluation/tune_min_scores.py`: `--mode tune` chooses, `--mode check` runs the check once.
  - `backend/src/main/resources/application.yml`: the two chosen values.
  - `README.md`, `docs/images/`: front page with diagram, setup, tests, results and limitations.
- **The most important code:**
  ```python
  best = max(candidates, key=lambda t: (right(t), room(t)))
  ```
  - `candidates` are the midpoints between neighbouring scores; `right(t)` counts right decisions
    (right answers kept, absent queries refused); `room(t)` is the distance to the nearest score, so
    among equally good values the one in the middle of the widest gap wins.
- **New terms:**
  - *Threshold:* the cut-off score below which the app says "No good match".
  - *Tuning set vs check (test) set:* settings are chosen on one set and measured on another, so
    the reported number is not flattered by the choice.
  - *Overfitting:* settings that fit the queries they were chosen on better than new ones.
- **Why this way, and what else was possible:** a rule written before seeing results, and a check
  set used once, keep the numbers honest even on a small synthetic set. The alternative, choosing
  the threshold by looking at the scores, would fit these queries and say little about new ones.
  The full alternative is the planned evaluation on real footage, kept as future work.
- **Interview questions and answers:**
  - *How did you choose the "No good match" threshold?* On separate tuning queries, with a rule
    fixed in advance, then checked once on queries it was not chosen on.
  - *What does your evaluation not show?* Accuracy on real video: all numbers come from a synthetic
    video, and the photo threshold already failed on one plain picture.

---

