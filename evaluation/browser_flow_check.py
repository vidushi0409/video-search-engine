"""Click through the whole web app in a real browser (headless Microsoft Edge) and report what happened.

The flow: the login redirect; register or log in; upload the sample video and watch the progress;
rename it (first to a title that tries to run a script); text search; open the first result in the
player and check it jumps to the clip and plays; photo search; filters; log out; a second user
cannot see the video or find it; the owner deletes it. At the end it lists every console error,
script error and Content-Security-Policy violation the browser reported.

A check that the pages work, not part of the evaluation in section 13 of the design.

It drives Edge over the Chrome DevTools Protocol with the `websockets` package (already in the
videosearch conda environment, it comes with uvicorn), so no Selenium or Playwright is needed.

Usage (backend on 127.0.0.1:8080 and the AI service running; both accounts exist, except that
--register-name first registers --email on the register page; passwords in the environment
variables VS_PASSWORD and VS_OTHER_PASSWORD, or typed when asked):
    python evaluation/browser_flow_check.py --email chitra@example.com --register-name Chitra \
        --other-email ben@example.com --save evaluation/results/browser_flow_check.txt [--shots-dir DIR]
"""

import argparse
import asyncio
import base64
import getpass
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.request
from pathlib import Path

import websockets

from api_image_search_check import drawing, jpeg

REPO = Path(__file__).resolve().parent.parent
VIDEO = REPO / "storage" / "videos" / "sample.mp4"
STORAGE = REPO / "storage"
EDGE = r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"
PORT = 9333
OUT: list[str] = []


def say(line: str = "") -> None:
    print(line, flush=True)
    OUT.append(line)


class Browser:
    """One browser tab: send DevTools commands, collect console errors and CSP reports."""

    def __init__(self, ws, base_url: str):
        self.ws, self.base, self.next_id, self.waiting, self.problems = ws, base_url, 0, {}, []

    async def reader(self):
        async for raw in self.ws:
            msg = json.loads(raw)
            method, params = msg.get("method"), msg.get("params", {})
            if "id" in msg and msg["id"] in self.waiting:
                self.waiting.pop(msg["id"]).set_result(msg)
            elif method == "Runtime.consoleAPICalled" and params["type"] in ("error", "warning"):
                self.problems.append("console: " + " ".join(str(a.get("value", a.get("description", "")))
                                                             for a in params["args"]))
            elif method == "Runtime.exceptionThrown":
                self.problems.append("script error: " + params["exceptionDetails"].get("exception", {})
                                     .get("description", "")[:200])
            elif method == "Log.entryAdded" and params["entry"]["level"] in ("error", "warning"):
                e = params["entry"]
                self.problems.append(f"{e['source']}: {e['text'][:160]} {e.get('url', '')}")
            elif method == "Page.javascriptDialogOpening":
                say(f"   confirm box: \"{params['message']}\" -> OK")
                asyncio.ensure_future(self.send("Page.handleJavaScriptDialog", accept=True))

    async def send(self, method, **params):
        self.next_id += 1
        fut = asyncio.get_running_loop().create_future()
        self.waiting[self.next_id] = fut
        await self.ws.send(json.dumps({"id": self.next_id, "method": method, "params": params}))
        msg = await asyncio.wait_for(fut, 30)
        if "error" in msg:
            raise RuntimeError(f"{method}: {msg['error']}")
        return msg.get("result", {})

    async def js(self, expression):
        """Runs JavaScript in the page and returns a plain value (never a DOM element)."""
        r = await self.send("Runtime.evaluate", expression=expression, awaitPromise=True, returnByValue=True)
        if "exceptionDetails" in r:
            raise RuntimeError(r["exceptionDetails"].get("exception", {}).get("description", "error"))
        return r["result"].get("value")

    async def wait(self, expression, timeout=20, what=None):
        end = time.time() + timeout
        while time.time() < end:
            try:
                if await self.js(expression):
                    return
            except RuntimeError:
                pass
            await asyncio.sleep(0.25)
        page = await self.js("location.pathname + ' | ' + document.body.innerText.slice(0, 200).replace(/\\s+/g, ' ')")
        raise TimeoutError(f"waited {timeout} s for {what or expression}; page: {page}; problems: {self.problems}")

    async def go(self, path):
        await self.send("Page.navigate", url=self.base + path)
        await asyncio.sleep(0.3)
        await self.wait("document.readyState === 'complete'")

    async def fill(self, selector, value):
        await self.js(f"(() => {{ const e = document.querySelector({json.dumps(selector)}); "
                      f"e.value = {json.dumps(value)}; e.dispatchEvent(new Event('input', {{bubbles: true}})); }})()")

    async def click(self, selector):
        await self.js(f"document.querySelector({json.dumps(selector)}).click()")

    async def choose_file(self, selector, path):
        doc = await self.send("DOM.getDocument")
        node = await self.send("DOM.querySelector", nodeId=doc["root"]["nodeId"], selector=selector)
        await self.send("DOM.setFileInputFiles", nodeId=node["nodeId"], files=[str(path)])
        await self.js(f"document.querySelector({json.dumps(selector)}).dispatchEvent(new Event('change', {{bubbles: true}}))")

    async def text(self, selector):
        return await self.js(f"(document.querySelector({json.dumps(selector)}) || {{}}).textContent")

    async def count(self, selector):
        return await self.js(f"document.querySelectorAll({json.dumps(selector)}).length")

    async def visible(self, selector):
        return await self.js(f"(() => {{ const e = document.querySelector({json.dumps(selector)}); "
                             f"return !!e && !e.classList.contains('d-none'); }})()")


async def login(b: Browser, email: str, password: str):
    await b.go("/login")
    await b.fill("#email", email)
    await b.fill("#password", password)
    await b.click("#login-form button[type=submit]")
    await b.wait("location.pathname === '/' && document.readyState === 'complete'", what="the library after login")


async def flow(b: Browser, args, password: str, other_password: str, photo: Path, shot):
    row = lambda vid, part="": f"#videos tr[data-id='{vid}'] {part}".strip()

    say("1. Open / without logging in")
    await b.go("/")
    say("   -> " + await b.js("location.pathname"))

    if args.register_name:
        say(f"2. Register {args.register_name} on the register page")
        await b.go("/register")
        await shot("register")
        for sel, val in (("#name", args.register_name), ("#email", args.email),
                         ("#password", password), ("#password2", password)):
            await b.fill(sel, val)
        await b.click("#register-form button[type=submit]")
        try:
            await b.wait("location.pathname === '/'", 10)
        except TimeoutError:
            say(f"   register page says: {await b.text('#error')} -> logging in instead")
            await login(b, args.email, password)
    else:
        say(f"2. Log in as {args.email}")
        await login(b, args.email, password)
    await b.wait("!!document.querySelector('#who') && document.readyState === 'complete'")
    await b.wait("document.querySelectorAll('#videos tbody tr').length > 0 || "
                 "!document.querySelector('#empty').classList.contains('d-none')", 15, "the video list")
    say(f"   -> library; navbar shows: {await b.text('#who')}")
    await shot("library_before_upload")

    say("3. Upload sample.mp4 with a title and tags")
    before = await b.js("[...document.querySelectorAll('#videos tbody tr')].map(r => Number(r.dataset.id))") or []
    await b.choose_file("#file", VIDEO)
    await b.fill("#title", "Garden sample")
    await b.fill("#tags", "sample, garden")
    await b.click("#upload-button")
    is_new = f"!{before}.includes(Number(r.dataset.id))"
    await b.wait(f"[...document.querySelectorAll('#videos tbody tr')].some(r => {is_new})", 60, "the new row")
    vid = await b.js(f"[...document.querySelectorAll('#videos tbody tr')].find(r => {is_new}).dataset.id")
    seen, t0, processing_shot = [], time.time(), False
    while time.time() - t0 < 300:
        status = await b.js(f"document.querySelector(\"{row(vid, 'td:nth-child(4)')}\").innerText.replace(/\\s+/g, ' ').trim()")
        if status not in seen:
            seen.append(status)
        if "chunk 1 of" in status and not processing_shot:
            await shot("library_processing")
            processing_shot = True
        if status.startswith(("COMPLETED", "FAILED")):
            break
        await asyncio.sleep(0.5)
    say(f"   video {vid}, {time.time() - t0:.0f} s; the status cell showed, in order:")
    for s in seen:
        say(f"     {s}")
    await shot("library_completed")

    say("4. Edit: rename it to a title that tries to run a script, then back")
    edit = row(vid, "td:last-child button:nth-last-child(2)")
    await b.click(edit)
    await b.fill(row(vid, "input[aria-label=Title]"), '<img src=x onerror="window.__xss=1">')
    await b.click(row(vid, "button[type=submit]"))
    await asyncio.sleep(1)
    await b.go("/")
    await b.wait(f"!!document.querySelector(\"{row(vid)}\")")
    await asyncio.sleep(0.5)
    say(f"   title shown as text: {await b.text(row(vid, '.fw-semibold'))!r}")
    ran, images = await b.js("window.__xss === 1"), await b.count(row(vid, "img"))
    say(f"   the script ran: {ran}; <img> elements in the row: {images}")
    await b.click(edit)
    await b.fill(row(vid, "input[aria-label=Title]"), "Garden sample")
    await b.click(row(vid, "button[type=submit]"))
    await b.wait(f"(document.querySelector(\"{row(vid, '.fw-semibold')}\") || {{}}).textContent === 'Garden sample'")
    say(f"   renamed back to: {await b.text(row(vid, '.fw-semibold'))}")

    async def run_search():
        await b.click("#search-button")
        await b.wait("document.querySelectorAll('#results .col').length > 0 || "
                     "!document.querySelector('#no-match').classList.contains('d-none')", 20, "search results")
        await b.wait("[...document.querySelectorAll('#results img')].every(i => i.complete)", 10, "thumbnails")
        if await b.visible("#no-match"):
            return await b.text("#no-match")
        return await b.text("#summary")

    async def cards(n=3):
        return await b.js("[...document.querySelectorAll('#results .clip-card')].slice(0, %d)"
                          ".map(a => a.getAttribute('href') + '  ' + a.innerText.replace(/\\s+/g, ' '))" % n)

    say("5. Text search \"a red circle\" (all my videos)")
    await b.go("/search")
    await b.wait("!!document.querySelector('#video option:nth-child(2)')", what="the video list in the filters")
    await b.fill("#query", "a red circle")
    say(f"   {await run_search()}")
    for c in await cards():
        say(f"   card: {c}")
    shown = await b.js("[...document.querySelectorAll('#results img')].filter(i => i.naturalWidth > 0).length")
    say(f"   thumbnails shown: {shown} of {await b.count('#results img')}")
    await shot("search_text")

    say("6. Click the first card: the player")
    await b.click("#results .clip-card")
    await b.wait("location.pathname.startsWith('/videos/')")
    await b.wait("document.querySelector('#player').readyState >= 1", 20, "the video's metadata")
    await asyncio.sleep(2)
    p = await b.js("(() => { const v = document.querySelector('#player'); return {at: v.currentTime.toFixed(1), "
                   "playing: !v.paused, size: v.videoWidth + 'x' + v.videoHeight, length: v.duration, "
                   "label: document.querySelector('#clip-label').textContent}; })()")
    address = await b.js("location.pathname + location.search")
    say(f"   address: {address}")
    say(f"   2 s after loading: at {p['at']} s, playing {p['playing']}, {p['size']}, length {p['length']} s, "
        f"label \"{p['label']}\"")
    await shot("player")

    say("7. Photo search with a new drawing of a red circle (never in the video)")
    await b.go("/search")
    await b.choose_file("#photo", photo)
    await b.wait("!document.querySelector('#photo-chosen').classList.contains('d-none')", what="the photo preview")
    say(f"   {await run_search()}")
    for c in await cards(1):
        say(f"   card: {c}")
    await shot("search_photo")

    say("8. Filters")
    await b.go(f"/search?video={vid}")
    await b.wait(f"document.querySelector('#video').value === '{vid}'", what="the video picked from ?video=")
    picked = await b.js("document.querySelector('#video').selectedOptions[0].textContent")
    say(f"   /search?video={vid} picks: {picked}")
    await b.fill("#query", "a red circle")
    for tag, to in (("no-such-tag", ""), ("garden", "2000-01-01"), ("garden", "")):
        await b.fill("#tag", tag)
        await b.fill("#to", to)
        say(f"   tag \"{tag}\"{', uploaded up to ' + to if to else ''}: {await run_search()}")
    recent = await b.js("[...document.querySelectorAll('#history li')].slice(0, 3).map(l => l.innerText.split('\\n')[0])")
    say(f"   recent searches (newest 3): {recent}")

    say(f"9. Log out; log in as {args.other_email}")
    await b.click("#logout")
    await b.wait("location.pathname === '/login'", what="the login page after logging out")
    say("   after Log out: " + await b.js("location.pathname"))
    await login(b, args.other_email, other_password)
    await b.wait("document.querySelectorAll('#videos tbody tr').length > 0 || "
                 "!document.querySelector('#empty').classList.contains('d-none')", 15, "the video list")
    say(f"   library rows: {await b.count('#videos tbody tr')}")
    await b.go(f"/videos/{vid}?t=15")
    await b.wait("!document.querySelector('#error').classList.contains('d-none')", 15, "the not-found message")
    message, hidden = await b.text("#error"), not await b.visible("#player-box")
    say(f"   opens /videos/{vid}: \"{message}\"; player hidden: {hidden}")
    await shot("other_user_not_found")
    await b.go("/search")
    await b.fill("#query", "a red circle")
    say(f"   searches \"a red circle\": {await run_search()}")
    await b.click("#logout")
    await b.wait("location.pathname === '/login'")

    say(f"10. {args.email} deletes the video in the library")
    await login(b, args.email, password)
    await b.wait(f"!!document.querySelector(\"{row(vid)}\")")
    await b.click(row(vid, ".btn-outline-danger"))
    await b.wait(f"!document.querySelector(\"{row(vid)}\")", 10, "the row to disappear")
    await asyncio.sleep(1)
    say(f"   row gone; storage/videos/{vid} exists: {(STORAGE / 'videos' / str(vid)).exists()}; "
        f"storage/thumbnails/{vid} exists: {(STORAGE / 'thumbnails' / str(vid)).exists()}")


def stop_edge(profile: Path) -> None:
    """Ends only the Edge processes started with this run's own temporary profile."""
    ids = subprocess.run(["powershell", "-NoProfile", "-Command",
                          "Get-CimInstance Win32_Process -Filter \"Name='msedge.exe'\" | Where-Object { "
                          f"$_.CommandLine -like '*{profile.name}*' }} | ForEach-Object {{ $_.ProcessId }}"],
                         capture_output=True, text=True).stdout.split()
    for pid in ids:
        subprocess.run(["taskkill", "/PID", pid, "/T", "/F"], capture_output=True)


async def main_async(args, password, other_password, work: Path):
    photo = work / "red_circle_drawing.jpg"
    photo.write_bytes(jpeg(drawing("red_circle")))
    profile = work / "edge-profile"
    edge = subprocess.Popen([args.edge, "--headless", "--disable-gpu", f"--remote-debugging-port={PORT}",
                             f"--user-data-dir={profile}", "--mute-audio", "--no-first-run",
                             "--autoplay-policy=no-user-gesture-required", "about:blank"])
    try:
        page = None
        for _ in range(60):
            try:
                targets = json.load(urllib.request.urlopen(f"http://127.0.0.1:{PORT}/json/list", timeout=2))
                page = next(t for t in targets if t["type"] == "page")
                break
            except Exception:
                time.sleep(0.25)
        if page is None:
            sys.exit("Edge did not start")
        version = json.load(urllib.request.urlopen(f"http://127.0.0.1:{PORT}/json/version"))["Browser"]
        say(f"Browser: {version} (headless), {args.base_url}")
        say()
        async with websockets.connect(page["webSocketDebuggerUrl"], max_size=None) as ws:
            b = Browser(ws, args.base_url)
            reader = asyncio.ensure_future(b.reader())
            for domain in ("Page", "Runtime", "Log", "DOM"):
                await b.send(f"{domain}.enable")
            await b.send("Emulation.setDeviceMetricsOverride", width=1280, height=900, deviceScaleFactor=1, mobile=False)
            count = [0]

            async def shot(name):
                if args.shots_dir:
                    count[0] += 1
                    data = await b.send("Page.captureScreenshot", format="png")
                    (args.shots_dir / f"{count[0]:02d}_{name}.png").write_bytes(base64.b64decode(data["data"]))

            await flow(b, args, password, other_password, photo, shot)
            say()
            say("Console errors, script errors and CSP violations the browser reported:")
            for p in b.problems or ["(none)"]:
                say(f"   {p}")
            reader.cancel()
    finally:
        edge.terminate()
        stop_edge(profile)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--email", required=True, help="the owner (password: VS_PASSWORD or asked)")
    parser.add_argument("--other-email", required=True, help="a second user (password: VS_OTHER_PASSWORD or asked)")
    parser.add_argument("--register-name", help="register --email on the register page first, with this name")
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--edge", default=EDGE)
    parser.add_argument("--save", type=Path, help="also write the output to this file")
    parser.add_argument("--shots-dir", type=Path, help="save screenshots here")
    args = parser.parse_args()
    sys.stdout.reconfigure(encoding="utf-8")
    if args.shots_dir:
        args.shots_dir.mkdir(parents=True, exist_ok=True)
    password = os.environ.get("VS_PASSWORD") or getpass.getpass(f"Password for {args.email}: ")
    other = os.environ.get("VS_OTHER_PASSWORD") or getpass.getpass(f"Password for {args.other_email}: ")
    work = Path(tempfile.mkdtemp(prefix="vs-browser-check-"))
    try:
        asyncio.run(main_async(args, password, other, work))
    finally:
        shutil.rmtree(work, ignore_errors=True)
    if args.save:
        args.save.write_text("\n".join(OUT) + "\n", encoding="utf-8")
        print(f"\nSaved to {args.save}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
