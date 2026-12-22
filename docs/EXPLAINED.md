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

