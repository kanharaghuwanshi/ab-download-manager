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
  let value = $("tokenInput").value.trim();
  // the whole link from the settings page works too
  const inLink = /[#&]t=([A-Za-z0-9_-]{16,})/.exec(value);
  if (inLink) value = inLink[1];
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
// Rows are kept per download / queue and only their text changes, so a tap is never lost to a re-render.

function el(tag, cls, text) {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text != null) e.textContent = text;
  return e;
}

const rows = new Map(); // "d<id>" / "q<id>" / "stopall" -> row

function makeRow(key, withBar) {
  const li = el("li", key === "stopall" ? "" : "item");
  const head = el("div", "head");
  const name = el("div", "name");
  const button = el("button", "small");
  button.type = "button";
  const row = { key, li, name, button, action: null };
  button.addEventListener("click", () => runAction(row));
  if (key === "stopall") {
    li.append(button);
    return row;
  }
  head.append(name, button);
  li.append(head);
  if (withBar) {
    row.bar = el("div", "bar");
    row.fill = el("i");
    row.bar.append(row.fill);
    li.append(row.bar);
  }
  const meta = el("div", "meta");
  row.left = el("span");
  row.status = el("span");
  meta.append(row.left, row.status);
  li.append(meta);
  return row;
}

function rowFor(key, withBar) {
  let row = rows.get(key);
  if (!row) {
    row = makeRow(key, withBar);
    rows.set(key, row);
  }
  return row;
}

async function runAction(row) {
  const action = row.action;
  if (!action || busy.has(row.key)) return;
  busy.add(row.key);
  row.button.disabled = true;
  try {
    await action();
    await poll();
  } catch (e) {
    handleError(e);
  } finally {
    busy.delete(row.key);
    row.button.disabled = false;
  }
}

function setText(node, text) {
  if (node.textContent !== text) node.textContent = text;
}

function setButton(row, label, cls, action) {
  row.action = action;
  row.button.hidden = !action;
  setText(row.button, label || "");
  const className = "small " + (cls || "");
  if (row.button.className !== className) row.button.className = className;
  row.button.disabled = busy.has(row.key);
}

function updateDownload(d) {
  const row = rowFor("d" + d.id, true);
  setText(row.name, d.name);
  row.name.title = d.name;
  if (d.canPause) {
    setButton(row, "Pause", "ghost", () => api("/api/downloads/" + d.id + "/pause", {}));
  } else if (d.canResume) {
    setButton(row, d.status === "added" ? "Start" : "Resume", "", () => api("/api/downloads/" + d.id + "/resume", {}));
  } else {
    setButton(row, "", "", null);
  }
  const done = d.status === "completed";
  row.bar.hidden = done;
  const indeterminate = d.percent == null && d.status === "downloading";
  row.bar.classList.toggle("indeterminate", indeterminate);
  row.fill.style.width = indeterminate ? "" : (d.percent || 0) + "%";
  if (done) {
    setText(row.left, size(d.size));
  } else {
    const parts = [size(d.downloaded) + " / " + size(d.size)];
    if (d.percent != null) parts.unshift(d.percent + "%");
    if (d.speed > 0) parts.push(size(d.speed) + "/s");
    const eta = duration(d.remainingSeconds);
    if (eta && d.status === "downloading") parts.push(eta);
    setText(row.left, parts.join(" · "));
  }
  row.status.className = "status " + d.status;
  setText(row.status, STATUS_TEXT[d.status] || d.status);
  return row.li;
}

function updateQueue(q) {
  const row = rowFor("q" + q.id, false);
  setText(row.name, q.name);
  if (q.active) setButton(row, "Stop", "ghost", () => api("/api/queues/" + q.id + "/stop", {}));
  else setButton(row, "Start", "", () => api("/api/queues/" + q.id + "/start", {}));
  setText(row.left, q.items + (q.items === 1 ? " item" : " items"));
  row.status.className = "status " + (q.active ? "downloading" : "paused");
  setText(row.status, q.active ? "Running" : "Stopped");
  return row.li;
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

  const wanted = [];
  let emptyText = "";
  if (tab === "queues") {
    state.queues.forEach((q) => wanted.push(updateQueue(q)));
    const stop = rowFor("stopall", false);
    setButton(stop, "Stop all downloads", "ghost stopall", () => api("/api/stop-all", {}));
    wanted.push(stop.li);
  } else {
    const done = tab === "done";
    state.downloads
      .filter((d) => (d.status === "completed") === done)
      .forEach((d) => wanted.push(updateDownload(d)));
    emptyText = done ? "Nothing completed yet" : "No unfinished downloads";
  }
  // forget rows of downloads / queues that are gone
  const known = new Set(["stopall"]);
  state.downloads.forEach((d) => known.add("d" + d.id));
  state.queues.forEach((q) => known.add("q" + q.id));
  for (const key of [...rows.keys()]) if (!known.has(key)) rows.delete(key);

  const list = $("list");
  const current = [...list.children];
  if (current.length !== wanted.length || current.some((node, i) => node !== wanted[i])) {
    list.replaceChildren(...wanted);
  }
  $("empty").hidden = wanted.length > 0;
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
    button.textContent = "Adding…";
    const result = await api("/api/add", { links, start: $("startNow").checked });
    const pc = result.waitingOnPc || 0;
    if (result.added === 0 && pc === 0) {
      toast("No supported link found", true);
    } else {
      $("links").value = "";
      let text = result.added === 1 ? "Added" : result.added > 1 ? result.added + " downloads added" : "";
      if (pc > 0) {
        text += (text ? ". " : "") + (pc === 1 ? "One link needs" : pc + " links need")
          + " a decision on the PC (already in the list?)";
      }
      if (result.ignored) text += " (" + result.ignored + " ignored)";
      toast(text, pc > 0);
      poll();
    }
  } catch (err) {
    handleError(err);
  } finally {
    button.disabled = false;
    button.textContent = "Add";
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
