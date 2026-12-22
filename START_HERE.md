# Start here

This folder is a starter kit for building a video search engine with Claude in VS Code.
Type "red car near the gate" and the app finds that moment in your videos.

**Nothing is built yet.** The folder holds the design and the instructions for Claude.

| File | What it is |
|---|---|
| `CLAUDE.md` | Rules and progress checklist. Claude Code reads it automatically. |
| `docs/DESIGN.md` | The full design and weekly plan. |
| `docs/EXPLAINED.md` | Simple explanations, filled in by Claude as you build. |

## Setup

1. In VS Code, use **File > Open Folder** and choose this folder itself.
2. Open Claude Code and paste prompt 1.

## Prompt 1: the first message

```text
Read CLAUDE.md and docs/DESIGN.md completely.

Then, without writing any code yet:
1. Explain the whole project to me in simple English, using one example video and one
   example search from start to finish.
2. Tell me anything in the design that looks wrong, risky or outdated.
3. Check my computer, then list what must be installed for Week 1, with download sizes.

After I say "go", do step 1.1 only, then stop.
Keep explaining the project as you build, as described in CLAUDE.md.
```

## Prompt 2: every next step, or a new chat

```text
Read CLAUDE.md and docs/EXPLAINED.md, then continue with the next unticked step only.

First explain what this step adds and why. Build it with tests, run it, and show me the
real output. Then explain the new files in simple English with an example, give me 2
interview questions with answers, ask me one question, and update docs/EXPLAINED.md.
```

## Prompt 3: when something is unclear

```text
Explain [file, function or term] as if I am new to it. Use one real example from this
project and show how the data changes at each point. Then ask me to explain it back.
```

## Prompt 4: when something breaks

```text
This failed. I expected [what should happen], but got this:
[paste the full error]
Find the real cause, explain it simply, fix it, and run it again to prove it works.
```

## Prompt 5: revise at the end of each week

```text
Quiz me on everything built so far, one question at a time, like an interviewer. Correct
my answers. At the end, list what I should read again in docs/EXPLAINED.md.
```
