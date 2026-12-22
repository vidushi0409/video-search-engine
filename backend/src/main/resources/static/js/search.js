"use strict";
// The search page: a sentence or a photo, optional filters, result cards that open the player
// at the clip, and the recent searches.
document.addEventListener("DOMContentLoaded", () => {
  const { el, show, hide } = Api;
  const $ = id => document.getElementById(id);
  const form = $("search-form"), query = $("query"), photo = $("photo");
  const results = $("results"), error = $("error"), noMatch = $("no-match"), summary = $("summary");
  const videoSelect = $("video");
  let previewUrl = null;

  // Only processed videos can be searched; ?video=12 (from the library) picks one.
  async function loadVideos() {
    const wanted = new URLSearchParams(window.location.search).get("video");
    try {
      for (const v of await Api.get("/api/videos")) {
        if (v.status !== "COMPLETED") continue;
        videoSelect.append(el("option", { value: v.id, text: v.title, selected: String(v.id) === wanted }));
      }
    } catch (e) {
      show(error, e.message);
    }
  }

  photo.addEventListener("change", () => {
    if (previewUrl) URL.revokeObjectURL(previewUrl);
    const file = photo.files[0];
    if (!file) { hide($("photo-chosen")); return; }
    previewUrl = URL.createObjectURL(file);
    $("photo-preview").src = previewUrl;
    $("photo-chosen").classList.remove("d-none");
    query.value = "";
  });
  $("photo-clear").addEventListener("click", () => {
    photo.value = "";
    hide($("photo-chosen"));
    query.focus();
  });

  function filters() {
    return {
      videoIds: videoSelect.value ? [Number(videoSelect.value)] : null,
      tag: $("tag").value.trim() || null,
      fromDate: $("from").value || null,
      toDate: $("to").value || null,
      topK: Number($("topk").value) || 10,
    };
  }

  function card(clip) {
    const href = `/videos/${clip.videoId}?t=${clip.startSec}&end=${clip.endSec}`;
    return el("div", { class: "col" },
      el("a", { class: "clip-card", href },
        el("div", { class: "card h-100" },
          el("img", { class: "card-img-top thumb", src: clip.thumbnailUrl, loading: "lazy",
                      alt: `Frame at ${Api.time(clip.startSec)} in ${clip.videoTitle}` }),
          el("div", { class: "card-body p-2" },
            el("div", { class: "fw-semibold text-truncate", text: clip.videoTitle }),
            el("div", { class: "small text-body-secondary",
                        text: `${Api.time(clip.startSec)} – ${Api.time(clip.endSec)} · score ${clip.score.toFixed(3)}` })))));
  }

  async function search() {
    hide(error); hide(noMatch); hide(summary);
    const f = filters();
    const file = photo.files[0];
    if (!file && !query.value.trim()) { show(error, "Type something to search for, or choose a photo."); return; }
    $("search-button").disabled = true;
    results.replaceChildren();
    try {
      let answer;
      if (file) {
        const data = new FormData();
        data.append("file", file);
        for (const [key, value] of Object.entries(f)) {
          if (value === null) continue;
          if (Array.isArray(value)) value.forEach(v => data.append(key, v)); else data.append(key, value);
        }
        answer = await Api.post("/api/search/image", data);
      } else {
        answer = await Api.post("/api/search", { query: query.value.trim(), ...f });
      }
      if (answer.noGoodMatch) show(noMatch, "No good match found.");
      else show(summary, `${answer.clips.length} clips · ${answer.latencyMs} ms`);
      answer.clips.forEach(clip => results.append(card(clip)));
      loadHistory();
    } catch (e) {
      show(error, e.message);
    } finally {
      $("search-button").disabled = false;
    }
  }

  async function loadHistory() {
    const list = $("history");
    try {
      const items = await Api.get("/api/search/history");
      list.replaceChildren();
      if (!items.length) list.append(el("li", { class: "list-group-item text-body-secondary", text: "None yet." }));
      for (const h of items) {
        const label = h.queryType === "IMAGE" ? `Photo: ${h.queryText || "(no name)"}` : h.queryText;
        const detail = `${h.resultCount} clips · ${new Date(h.searchedAt).toLocaleString()}`;
        const item = el("li", { class: "list-group-item px-0" });
        if (h.queryType === "TEXT") {
          item.append(el("button", { type: "button", class: "btn btn-link btn-sm p-0 text-start", text: label,
                                     onclick: () => { photo.value = ""; hide($("photo-chosen")); query.value = h.queryText; search(); } }));
        } else {
          item.append(el("span", { text: label }));
        }
        item.append(el("div", { class: "text-body-secondary", text: detail }));
        list.append(item);
      }
    } catch (e) {
      list.replaceChildren(el("li", { class: "list-group-item text-danger", text: e.message }));
    }
  }

  form.addEventListener("submit", event => { event.preventDefault(); search(); });
  loadVideos();
  loadHistory();
  query.focus();
});
