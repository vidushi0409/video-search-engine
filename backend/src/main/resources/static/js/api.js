"use strict";
/*
 * Shared by every page: calls the REST API the way the security set-up expects, and builds
 * page elements safely.
 *
 * - Every POST, PATCH and DELETE sends the CSRF token: the value of the XSRF-TOKEN cookie in
 *   the X-XSRF-TOKEN header. The login cookie itself is HttpOnly, so scripts never see it.
 * - Text from the server (titles, tags, queries) only ever goes into textContent, never
 *   innerHTML, so a title like <img onerror=...> shows as text and cannot run.
 */
const Api = (() => {
  class ApiError extends Error {
    constructor(status, message) { super(message); this.status = status; }
  }

  function csrfToken() {
    const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/);
    return match ? decodeURIComponent(match[1]) : "";
  }

  async function errorMessage(response) {
    try {
      const body = await response.json();
      if (body && body.detail) return body.detail;
    } catch (e) { /* not JSON */ }
    return `The server answered ${response.status}.`;
  }

  async function call(method, url, body) {
    const options = { method, headers: {}, credentials: "same-origin" };
    if (method !== "GET") options.headers["X-XSRF-TOKEN"] = csrfToken();
    if (body instanceof FormData) {
      options.body = body;                       // the browser sets the multipart boundary
    } else if (body !== undefined) {
      options.headers["Content-Type"] = "application/json";
      options.body = JSON.stringify(body);
    }
    let response;
    try {
      response = await fetch(url, options);
    } catch (e) {
      throw new ApiError(0, "The server cannot be reached. Is the application running?");
    }
    if (response.status === 401 && !url.startsWith("/api/auth/")) {
      window.location.href = "/login";           // the login has expired
      throw new ApiError(401, "Log in first.");
    }
    if (!response.ok) throw new ApiError(response.status, await errorMessage(response));
    const text = await response.text();
    return text ? JSON.parse(text) : null;
  }

  /** Upload with a progress callback (fetch cannot report upload progress). */
  function upload(url, formData, onProgress) {
    return new Promise((resolve, reject) => {
      const xhr = new XMLHttpRequest();
      xhr.open("POST", url);
      xhr.setRequestHeader("X-XSRF-TOKEN", csrfToken());
      xhr.upload.onprogress = e => { if (e.lengthComputable) onProgress(e.loaded / e.total); };
      xhr.onerror = () => reject(new ApiError(0, "The upload was interrupted."));
      xhr.onload = () => {
        let body = null;
        try { body = JSON.parse(xhr.responseText); } catch (e) { /* empty */ }
        if (xhr.status >= 200 && xhr.status < 300) resolve(body);
        else reject(new ApiError(xhr.status, (body && body.detail) || `The server answered ${xhr.status}.`));
      };
      xhr.send(formData);
    });
  }

  /** el("a", {class: "x", href: "/y", text: "Hi"}, child1, child2): text is always textContent. */
  function el(tag, props = {}, ...children) {
    const node = document.createElement(tag);
    for (const [key, value] of Object.entries(props)) {
      if (value === null || value === undefined || value === false) continue;
      if (key === "text") node.textContent = value;
      else if (key === "class") node.className = value;
      else if (key.startsWith("on")) node.addEventListener(key.slice(2), value);
      else node.setAttribute(key, value === true ? "" : value);
    }
    for (const child of children) if (child) node.append(child);
    return node;
  }

  /** 75 gives "1:15", 3725 gives "1:02:05". */
  function time(seconds) {
    const s = Math.floor(seconds);
    const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = s % 60;
    const mm = h ? String(m).padStart(2, "0") : String(m);
    return (h ? h + ":" : "") + mm + ":" + String(sec).padStart(2, "0");
  }

  function show(node, text) {
    node.textContent = text;
    node.classList.remove("d-none");
  }

  function hide(node) {
    node.classList.add("d-none");
  }

  // The navbar's Log out button, on every page that has one.
  document.addEventListener("DOMContentLoaded", () => {
    const logout = document.getElementById("logout");
    if (logout) {
      logout.addEventListener("click", async () => {
        try { await call("POST", "/api/auth/logout"); } finally { window.location.href = "/login"; }
      });
    }
  });

  return {
    ApiError, el, time, show, hide, upload,
    get: url => call("GET", url),
    post: (url, body) => call("POST", url, body),
    patch: (url, body) => call("PATCH", url, body),
    del: url => call("DELETE", url),
  };
})();
