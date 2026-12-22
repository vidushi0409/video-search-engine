"use strict";
// The player: /videos/12?t=15&end=30 plays video 12 from 15 s and marks the clip 15-30 s.
// The browser fetches the video with Range requests (206), so it can start anywhere.
document.addEventListener("DOMContentLoaded", async () => {
  const { show } = Api;
  const page = document.getElementById("player-page");
  const id = page.dataset.videoId;
  const params = new URLSearchParams(window.location.search);
  const start = Math.max(0, Number(params.get("t")) || 0);
  const end = Number(params.get("end")) || null;
  const video = document.getElementById("player");
  const error = document.getElementById("error");

  document.getElementById("back").addEventListener("click", event => {
    event.preventDefault();
    if (window.history.length > 1) window.history.back(); else window.location.href = "/search";
  });

  try {
    const info = await Api.get(`/api/videos/${id}`);
    document.getElementById("video-title").textContent = info.title;
    document.title = `${info.title} · Video Search`;
  } catch (e) {
    show(error, e.status === 404 ? "This video was not found." : e.message);
    document.getElementById("player-box").classList.add("d-none");
    return;
  }

  // Jump only once the browser knows the video's length (loadedmetadata), as DESIGN.md 10.7 says.
  video.addEventListener("loadedmetadata", () => {
    video.currentTime = Math.min(start, video.duration || start);
    if (end) {
      document.getElementById("clip-label").textContent = `Clip ${Api.time(start)} – ${Api.time(end)}`;
      document.getElementById("clip-bar").classList.remove("d-none");
    }
    video.play().catch(() => { /* the browser may block autoplay; the user presses play */ });
  }, { once: true });
  video.addEventListener("error", () => show(error, "The video could not be played. It may still be processing."));
  document.getElementById("replay").addEventListener("click", () => {
    video.currentTime = start;
    video.play().catch(() => {});
  });
  video.src = `/api/videos/${id}/stream`;
});
