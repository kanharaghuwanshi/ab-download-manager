// MyIDM remote page (D-036). No framework, no build step. Text from the app is only set with textContent.
"use strict";

const TOKEN_KEY = "myidm-remote-token";
const POLL_MS = 1500;
const $ = (id) => document.getElementById(id);

let token = localStorage.getItem(TOKEN_KEY) || "";
let tab = "active";
let state = null;
let pollTimer = 0;
let busy = new Set(); // keys of buttons waiting for an answer

// --- pairing -------------------------------------------------------------

function takeTokenFromHash() {
  const match = /(?:^|[#&])t=([A-Za-z0-9_-]{16,})/.exec(location.hash);
  if (match) {
    token = match[1];
    localStorage.setItem(TOKEN_KEY, token);
  }
  if (location.hash) history.replaceState(null, "", location.pathname + location.search);
}

function showPairing(message) {
  stopPolling();
  $("app").hidden = true;
  $("limitChip").hidden = true;
  $("pairing").hidden = false;
  $("totalSpeed").textContent = "–";
  const err = $("pairError");
  err.hidden = !message;
  err.textContent = message || "";
}

function forgetToken(message) {
  token = "";
  localStorage.removeItem(TOKEN_KEY);
  showPairing(message);
}

$("tokenForm").addEventListener("submit", (e) => {
  e.preventDefault();
  const value = $("tokenInput").value.trim();
  if (!value) return;
  token = value;
  localStorage.setItem(TOKEN_KEY, token);
  $("tokenInput").value = "";
  start();
});

// --- api -----------------------------------------------------------------

class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

async function api(path, body) {
  const init = {
    method: body === undefined ? "GET" : "POST",
    headers: { Authorization: "Bearer " + token },
    cache: "no-store",
  };
  if (body !== undefined) {
    init.headers["Content-Type"] = "application/json";
    init.body = JSON.stringify(body);
  }
  let res;
  try {
    res = await fetch(path, init);
  } catch (e) {
    throw new ApiError(0, "The PC can't be reached");
  }
  let data = null;
  try { data = await res.json(); } catch (e) { /* empty answer */ }
  if (!res.ok) throw new ApiError(res.status, (data && data.error) || "Error " + res.status);
  return data;
}

function handleError(e) {
  if (e.status === 401) {
    forgetToken("This phone is not paired (or the token was changed). Scan the QR code again.");
  } else if (e.status === 429) {
    showPairing(e.message);
  } else {
    toast(e.message, true);
  }
}

// --- polling -------------------------------------------------------------

function stopPolling() {
  clearTimeout(pollTimer);
  pollTimer = 0;
}

async function poll() {
  stopPolling();
  try {
    state = await api("/api/state");
    $("pairing").hidden = true;
    $("app").hidden = false;
    render();
    pollTimer = setTimeout(poll, POLL_MS);
  } catch (e) {
    if (e.status === 401 || e.status === 429) {
      handleError(e);
      return;
    }
    $("totalSpeed").textContent = "offline";
    pollTimer = setTimeout(poll, POLL_MS * 2);
  }
}

document.addEventListener("visibilitychange", () => {
  if (document.hidden) stopPolling();
  else if (token) poll();
});

// --- formatting ----------------------------------------------------------

function size(bytes) {
  if (bytes == null || bytes < 0) return "?";
  const units = ["B", "KB", "MB", "GB", "TB"];
  let i = 0;
  let v = bytes;
  while (v >= 1024 && i < units.length - 1) { v /= 1024; i++; }
  return (i === 0 ? v : v.toFixed(v < 10 ? 2 : v < 100 ? 1 : 0)) + " " + units[i];
}

function duration(seconds) {
  if (seconds == null || seconds < 0) return "";
  if (seconds < 60) return seconds + "s left";
  const m = Math.floor(seconds / 60);
  if (m < 60) return m + "m " + (seconds % 60) + "s left";
  const h = Math.floor(m / 60);
  if (h < 48) return h + "h " + (m % 60) + "m left";
  return Math.floor(h / 24) + "d left";
}

const STATUS_TEXT = {
  downloading: "Downloading", waiting: "Waiting", retrying: "Retrying", paused: "Paused",
  error: "Error", added: "Not started", completed: "Completed",
};

// --- rendering -----------------------------------------------------------

function el(tag, cls, text) {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text != null) e.textContent = text;
  return e;
}

function actionButton(label, key, cls, run) {
  const b = el("button", "small " + (cls || ""), label);
  b.type = "button";
  b.disabled = busy.has(key);
  b.addEventListener("click", async () => {
    busy.add(key);
    b.disabled = true;
    try {
      await run();
      await poll();
    } catch (e) {
      handleError(e);
    } finally {
      busy.delete(key);
      b.disabled = false;
    }
  });
  return b;
}

function downloadRow(d) {
  const li = el("li", "item");
  const head = el("div", "head");
  const name = el("div", "name", d.name);
  name.title = d.name;
  head.append(name);
  if (d.canPause) {
    head.append(actionButton("Pause", "d" + d.id, "ghost", () => api("/api/downloads/" + d.id + "/pause", {})));
  } else if (d.canResume) {
    head.append(actionButton(d.status === "added" ? "Start" : "Resume", "d" + d.id, "",
      () => api("/api/downloads/" + d.id + "/resume", {})));
  }
  li.append(head);

  if (d.status !== "completed") {
    const bar = el("div", "bar");
    const fill = el("i");
    if (d.percent == null && d.status === "downloading") bar.classList.add("indeterminate");
    else fill.style.width = (d.percent || 0) + "%";
    bar.append(fill);
    li.append(bar);
  }

  const meta = el("div", "meta");
  const left = el("span");
  const status = el("span", "status " + d.status, STATUS_TEXT[d.status] || d.status);
  if (d.status === "completed") {
    left.textContent = size(d.size);
  } else {
    const parts = [size(d.downloaded) + " / " + size(d.size)];
    if (d.percent != null) parts.unshift(d.percent + "%");
    if (d.speed > 0) parts.push(size(d.speed) + "/s");
    const eta = duration(d.remainingSeconds);
    if (eta && d.status === "downloading") parts.push(eta);
    left.textContent = parts.join(" · ");
  }
  meta.append(left, status);
  li.append(meta);
  return li;
}

function queueRow(q) {
  const li = el("li", "item");
  const head = el("div", "head");
  head.append(el("div", "name", q.name));
  if (q.active) head.append(actionButton("Stop", "q" + q.id, "ghost", () => api("/api/queues/" + q.id + "/stop", {})));
  else head.append(actionButton("Start", "q" + q.id, "", () => api("/api/queues/" + q.id + "/start", {})));
  li.append(head);
  const meta = el("div", "meta");
  meta.append(el("span", "", q.items + (q.items === 1 ? " item" : " items")),
    el("span", "status " + (q.active ? "downloading" : "paused"), q.active ? "Running" : "Stopped"));
  li.append(meta);
  return li;
}

function render() {
  if (!state) return;
  $("totalSpeed").textContent = state.totalSpeed > 0 ? "↓ " + size(state.totalSpeed) + "/s" : "idle";

  const chip = $("limitChip");
  const limit = state.speedLimit;
  chip.hidden = false;
  chip.classList.toggle("on", limit.mode !== "off");
  chip.textContent = limit.mode === "off" ? "No limit"
    : (limit.mode === "whenBusy" ? "Busy: " : "Limit: ") + size(limit.bytesPerSecond) + "/s";

  const list = $("list");
  const rows = [];
  let emptyText = "";
  if (tab === "queues") {
    state.queues.forEach((q) => rows.push(queueRow(q)));
    const stop = actionButton("Stop all downloads", "stopall", "ghost stopall", () => api("/api/stop-all", {}));
    const li = el("li");
    li.append(stop);
    rows.push(li);
  } else {
    const done = tab === "done";
    const items = state.downloads.filter((d) => (d.status === "completed") === done);
    items.forEach((d) => rows.push(downloadRow(d)));
    emptyText = done ? "Nothing completed yet" : "No unfinished downloads";
  }
  list.replaceChildren(...rows);
  $("empty").hidden = rows.length > 0;
  $("empty").textContent = emptyText;
}

document.querySelectorAll(".tabs button").forEach((b) => {
  b.addEventListener("click", () => {
    tab = b.dataset.tab;
    document.querySelectorAll(".tabs button").forEach((x) => x.classList.toggle("on", x === b));
    render();
  });
});

// --- add -----------------------------------------------------------------

$("addForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const links = $("links").value.trim();
  if (!links) return;
  const button = $("addButton");
  button.disabled = true;
  try {
    const result = await api("/api/add", { links, start: $("startNow").checked });
    if (result.added === 0) {
      toast("No supported link found", true);
    } else {
      $("links").value = "";
      toast(result.added === 1 ? "Sent to MyIDM" : result.added + " links sent to MyIDM"
        + (result.ignored ? " (" + result.ignored + " ignored)" : ""));
      setTimeout(poll, 800);
    }
  } catch (err) {
    handleError(err);
  } finally {
    button.disabled = false;
  }
});

// --- speed limit ---------------------------------------------------------

$("limitChip").addEventListener("click", () => {
  if (!state) return;
  const limit = state.speedLimit;
  const form = $("limitForm");
  form.querySelectorAll("input[name=mode]").forEach((r) => { r.checked = r.value === limit.mode; });
  const mb = limit.bytesPerSecond >= 1048576;
  $("limitUnit").value = mb ? "1048576" : "1024";
  const value = limit.bytesPerSecond / (mb ? 1048576 : 1024);
  $("limitValue").value = limit.bytesPerSecond > 0 ? Math.round(value * 100) / 100 : "";
  $("limitDialog").showModal();
});

$("limitCancel").addEventListener("click", () => $("limitDialog").close());

$("limitForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const mode = ($("limitForm").querySelector("input[name=mode]:checked") || {}).value || "off";
  const value = parseFloat($("limitValue").value);
  let bytes = state ? state.speedLimit.bytesPerSecond : 0;
  if (value > 0) bytes = Math.round(value * parseInt($("limitUnit").value, 10));
  if (mode !== "off" && !(bytes > 0)) {
    toast("Enter a limit", true);
    return;
  }
  try {
    state = await api("/api/speed-limit", { mode, bytesPerSecond: bytes });
    $("limitDialog").close();
    render();
  } catch (err) {
    handleError(err);
  }
});

// --- toast ---------------------------------------------------------------

let toastTimer = 0;
function toast(text, bad) {
  const t = $("toast");
  t.textContent = text;
  t.classList.toggle("bad", !!bad);
  t.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { t.hidden = true; }, 3000);
}

// --- start ---------------------------------------------------------------

function start() {
  if (!token) {
    showPairing();
    return;
  }
  poll();
}

takeTokenFromHash();
start();
