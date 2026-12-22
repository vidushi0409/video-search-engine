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

