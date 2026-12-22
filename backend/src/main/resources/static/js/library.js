"use strict";
// The library page: upload, the list of videos with live progress, and Play / Search /
// Edit / Retry / Delete for each video.
document.addEventListener("DOMContentLoaded", () => {
  const { el, show, hide } = Api;
  const tbody = document.querySelector("#videos tbody");
  const listError = document.getElementById("list-error");
  const empty = document.getElementById("empty");
  const running = status => status === "QUEUED" || status === "PROCESSING";
  const rows = new Map();          // video id -> its <tr>
  let pollTimer = null;

  const badgeClass = {
    QUEUED: "text-bg-secondary", PROCESSING: "text-bg-info",
    COMPLETED: "text-bg-success", FAILED: "text-bg-danger",
  };

  function statusCell(v) {
    const cell = el("td");
    cell.append(el("span", { class: `badge ${badgeClass[v.status] || "text-bg-light"}`, text: v.status || "-" }));
    if (running(v.status)) {
      const bar = el("div", { class: "progress-bar" });
      bar.style.width = `${v.progressPercent}%`;
      cell.append(el("div", { class: "progress mt-1", role: "progressbar", "aria-label": "Processing progress",
                               "aria-valuenow": v.progressPercent, "aria-valuemin": 0, "aria-valuemax": 100 }, bar));
      const chunks = v.chunksTotal ? `chunk ${v.chunksDone} of ${v.chunksTotal}` : "starting";
      cell.append(el("div", { class: "small text-body-secondary", text: `${v.progressPercent}% · ${chunks}` }));
    } else if (v.status === "COMPLETED") {
      cell.append(el("span", { class: "small text-body-secondary ms-2", text: `${v.framesKept} frames` }));
    } else if (v.status === "FAILED") {
      cell.append(el("div", { class: "small text-danger", text: v.errorMessage || "Failed." }));
    }
    return cell;
  }

  function titleCell(v) {
    const cell = el("td", {}, el("div", { class: "fw-semibold", text: v.title }));
    if (v.tags) {
      const tags = el("div");
      for (const tag of v.tags.split(",")) tags.append(el("span", { class: "badge text-bg-light me-1", text: tag }));
      cell.append(tags);
    }
    return cell;
  }

  function actionsCell(v) {
    const done = v.status === "COMPLETED";
    const cell = el("td", { class: "text-end text-nowrap" });
    cell.append(el("a", { class: `btn btn-sm btn-outline-primary me-1${done ? "" : " disabled"}`,
                          href: done ? `/videos/${v.id}` : null, "aria-disabled": done ? null : "true", text: "Play" }));
    cell.append(el("a", { class: `btn btn-sm btn-outline-primary me-1${done ? "" : " disabled"}`,
                          href: done ? `/search?video=${v.id}` : null, "aria-disabled": done ? null : "true", text: "Search" }));
    if (v.status === "FAILED") {
      cell.append(el("button", { type: "button", class: "btn btn-sm btn-warning me-1", text: "Retry",
                                 onclick: () => retry(v) }));
    }
    cell.append(el("button", { type: "button", class: "btn btn-sm btn-outline-secondary me-1", text: "Edit",
                               onclick: () => edit(v) }));
    cell.append(el("button", { type: "button", class: "btn btn-sm btn-outline-danger", text: "Delete",
                               disabled: running(v.status), title: running(v.status) ? "Wait until processing ends" : null,
                               onclick: () => remove(v) }));
    return cell;
  }

  function row(v) {
    const uploaded = new Date(v.uploadedAt).toLocaleString();
    const tr = el("tr", { "data-id": v.id },
      titleCell(v),
      el("td", { class: "small", text: uploaded }),
      el("td", { class: "small", text: v.durationSec ? Api.time(v.durationSec) : "-" }),
      statusCell(v),
      actionsCell(v));
    tr.video = v;
    return tr;
  }

  function put(v) {
    const fresh = row(v);
    const old = rows.get(v.id);
    if (old) old.replaceWith(fresh); else tbody.append(fresh);
    rows.set(v.id, fresh);
  }

  async function load() {
    try {
      const videos = await Api.get("/api/videos");
      tbody.replaceChildren();
      rows.clear();
      videos.forEach(put);
      videos.length ? hide(empty) : show(empty, "No videos yet. Upload one above.");
      hide(listError);
      schedulePoll();
    } catch (e) {
      show(listError, e.message);
    }
  }

  // While anything is queued or processing, ask for its job every 2 seconds (DESIGN.md 10.7).
  function schedulePoll() {
    clearTimeout(pollTimer);
    if ([...rows.values()].some(tr => running(tr.video.status))) pollTimer = setTimeout(poll, 2000);
  }

  async function poll() {
    for (const tr of [...rows.values()]) {
      const v = tr.video;
      if (!running(v.status) || !v.jobId) continue;
      try {
        const job = await Api.get(`/api/jobs/${v.jobId}`);
        if (job.status === "COMPLETED") {
          put(await Api.get(`/api/videos/${v.id}`));      // now with its length
        } else {
          put({ ...v, status: job.status, progressPercent: job.progressPercent, chunksDone: job.chunksDone,
                chunksTotal: job.chunksTotal, framesKept: job.framesKept, errorMessage: job.errorMessage });
        }
      } catch (e) {
        show(listError, e.message);
      }
    }
    schedulePoll();
  }

  async function retry(v) {
    try {
      await Api.post(`/api/jobs/${v.jobId}/retry`);
      put({ ...v, status: "QUEUED", errorMessage: null });
      schedulePoll();
    } catch (e) {
      show(listError, e.message);
    }
  }

  async function remove(v) {
    if (!window.confirm(`Delete "${v.title}"? Its frames and thumbnails are deleted too.`)) return;
    try {
      await Api.del(`/api/videos/${v.id}`);
      rows.get(v.id).remove();
      rows.delete(v.id);
      if (!rows.size) show(empty, "No videos yet. Upload one above.");
    } catch (e) {
      show(listError, e.message);
    }
  }

  // Edit replaces the title cell with a small form until Save or Cancel.
  function edit(v) {
    const tr = rows.get(v.id);
    const title = el("input", { class: "form-control form-control-sm mb-1", value: v.title, maxlength: 255,
                                "aria-label": "Title" });
    const tags = el("input", { class: "form-control form-control-sm mb-1", value: v.tags || "", maxlength: 255,
                               placeholder: "tags, comma separated", "aria-label": "Tags" });
    const error = el("div", { class: "small text-danger" });
    const save = el("button", { type: "submit", class: "btn btn-sm btn-primary me-1", text: "Save" });
    const cancel = el("button", { type: "button", class: "btn btn-sm btn-link", text: "Cancel", onclick: () => put(v) });
    const form = el("form", {}, title, tags, save, cancel, error);
    form.addEventListener("submit", async event => {
      event.preventDefault();
      try {
        put(await Api.patch(`/api/videos/${v.id}`, { title: title.value, tags: tags.value }));
      } catch (e) {
        error.textContent = e.message;
      }
    });
    tr.firstChild.replaceChildren(form);
    title.focus();
  }

  // Upload with a progress bar; the new video then appears at the top of the list as QUEUED.
  const form = document.getElementById("upload-form");
  const progress = document.getElementById("upload-progress");
  const bar = progress.querySelector(".progress-bar");
  const uploadError = document.getElementById("upload-error");
  const button = document.getElementById("upload-button");
  form.addEventListener("submit", async event => {
    event.preventDefault();
    hide(uploadError);
    const file = document.getElementById("file").files[0];
    if (!file) { show(uploadError, "Choose a video file first."); return; }
    const data = new FormData();
    data.append("file", file);
    data.append("title", document.getElementById("title").value);
    data.append("tags", document.getElementById("tags").value);
    button.disabled = true;
    bar.style.width = "0%";
    progress.classList.remove("d-none");
    try {
      await Api.upload("/api/videos", data, share => { bar.style.width = `${Math.round(share * 100)}%`; });
      form.reset();
      await load();
    } catch (e) {
      show(uploadError, e.message);
    } finally {
      button.disabled = false;
      progress.classList.add("d-none");
    }
  });

  load();
});
