// Guest page (android-first-mvp §5.2, §6.2): join, search through the Host, queue, synced muted video.
import { Room, Follower, whenBuffered, deviceLabel } from "/sync.js";
import { qrMatrix, qrPath } from "/qr.js";

const CUE_MS = 20_000; // "Next: …" shows for the last 20 s of a song
const HANDOVER_MS = 8_000; // the Host's countdown between songs, for the waiting-time estimate

const $ = (id) => document.getElementById(id);
const video = $("v");
let room, follower;
let track = null; // the TRACK_LOAD being played
let queue = [];
let currentId = null;
let handover = null; // "pass the mic" countdown: { queueItemId, title, singer, startsAtMs? }
let members = [];
let reqSeq = 0;
let pendingSearch = null;
let found = null; // search results, or null when not searching
const adding = new Set(); // videoIds sent with QUEUE_ADD, until they show up in the queue
let singerFor = null; // queue item the "Who's singing?" sheet is about

try { $("name").value = localStorage.getItem("kantropa-name") ?? ""; } catch {}

// ------------------------------------------------------------ helpers

const fmt = (ms) => { const t = Math.round(ms / 1000); return `${Math.floor(t / 60)}:${String(t % 60).padStart(2, "0")}`; };
const text = (id, s) => { if ($(id).textContent !== s) $(id).textContent = s; };
/** Marks Filipino text, so screen readers pronounce it as Filipino. */
const fil = (id, on) => { if (on) $(id).lang = "fil"; else $(id).removeAttribute("lang"); };

function el(tag, props = {}, ...children) {
  const e = document.createElement(tag);
  Object.assign(e, props);
  for (const c of children) if (c) e.append(c); // strings become text nodes: titles are never parsed as HTML
  return e;
}

function icon(name) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("class", "i");
  svg.setAttribute("aria-hidden", "true");
  svg.append(document.createElementNS("http://www.w3.org/2000/svg", "use"));
  svg.firstChild.setAttribute("href", `#i-${name}`);
  return svg;
}

function iconButton(name, label, onclick, cls = "") {
  const b = el("button", { className: `ib up ${cls}`, type: "button", onclick }, icon(name));
  b.setAttribute("aria-label", label);
  return b;
}

/** Thumbnails come from the internet: without it, the plain tile stays. */
function thumb(url) {
  const t = el("div", { className: "thumb" }, icon("mic"));
  if (url) t.append(el("img", { src: url, alt: "", loading: "lazy", onerror() { this.remove(); } }));
  return t;
}

let toastTimer;
/** [quip]: a line in Filipino before the message. */
function toast(message, label, action, quip) {
  $("toastText").replaceChildren(...(quip ? [el("span", { lang: "fil" }, quip), " "] : []), message);
  $("toastAction").hidden = !label;
  $("toastAction").textContent = label ?? "";
  $("toastAction").onclick = () => { $("toast").hidden = true; action?.(); };
  $("toast").hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => ($("toast").hidden = true), label || quip ? 6000 : 3500);
}

const ERRORS = {
  cap: (m) => `You already have ${m.limit} songs waiting. Add more after one plays.`,
  denied: () => "The host has turned that off.",
  rate: () => "Slow down a little.",
  bad: () => "Something went wrong with that request.",
  full: () => "The room is full.",
};

const FINISHED = ["DONE", "SKIPPED", "FAILED"];
const current = () => queue.find((q) => q.queueItemId === currentId);
/** Songs still to come, in play order (never the current one). */
const upcoming = () => queue.filter((q) => q.queueItemId !== currentId && !FINISHED.includes(q.state));
const isMine = (q) => q.addedById === room.you;
/** Added here and not for somebody else. */
const iSing = (q) => !!q && isMine(q) && q.singer.includes(q.addedBy);

// ------------------------------------------------------------ sync target (media-playback-search §7.1)

function target(perf) {
  const a = room?.anchor;
  if (!a || !track || a.queueItemId !== track.queueItemId) return null;
  const hostNow = room.hostNow(perf);
  const bt = room.btOffsetMs;
  if (a.status !== "PLAYING") return { playing: false, positionMs: Math.max(0, a.positionMs - bt) };
  const pos = a.positionMs + (hostNow - a.hostTimeMs) * a.rate - bt;
  if (hostNow < a.hostTimeMs || pos < 0) {
    const startPos = Math.max(0, a.positionMs - bt);
    const extra = Math.max(0, bt - a.positionMs) / a.rate;
    return { waiting: true, positionMs: startPos, startsAtPerf: perf + (a.hostTimeMs - hostNow) + extra };
  }
  return { playing: true, positionMs: pos };
}

const durationMs = () => track?.durationMs || (Number.isFinite(video.duration) ? video.duration * 1000 : 0);

/** Time left in the current song, or its whole length before it starts. */
function remainingMs() {
  const pos = target(performance.now())?.positionMs;
  if (pos != null) return Math.max(0, durationMs() - pos);
  return current()?.durationMs ?? 0;
}

// ------------------------------------------------------------ track loading

// No "Download video" menu on long press or right click: songs stay in the room.
$("stage").addEventListener("contextmenu", (e) => e.preventDefault());

async function load(m) {
  track = m;
  handover = null;
  follower.active = false;
  render();
  video.playbackRate = 1;
  video.src = m.mediaUrl;
  video.load();
  const t0 = performance.now();
  const buffered = await whenBuffered(video);
  if (track !== m) return;
  if (!m.late) { video.pause(); video.currentTime = 0; }
  room.send({ type: "TRACK_READY", queueItemId: m.queueItemId, bufferedMs: Math.round(buffered), loadMs: Math.round(performance.now() - t0) });
  follower.active = true;
}

function ended() {
  follower.stop();
  track = null;
  render();
}

// ------------------------------------------------------------ stage: cue, countdown, progress (every 250 ms)

function renderStage() {
  const cur = current();
  const next = upcoming()[0];
  const total = durationMs();
  const left = track ? remainingMs() : 0;
  $("progress").style.width = track && total ? `${Math.min(100, 100 - (left / total) * 100)}%` : "0";

  const started = !!target(performance.now());
  const cue = started && next && total > 0 && left > 0 && left <= CUE_MS;
  $("cue").hidden = !cue;
  if (cue) {
    const mine = iSing(next);
    const secs = `in ${Math.ceil(left / 1000)}s`;
    $("cue").classList.toggle("mine", mine);
    fil("cue1", mine);
    text("cue1", mine ? `Ikaw na ang susunod, ${next.singer}!` : `Next: ${next.title}`);
    text("cue2", mine ? `You're next · ${secs}` : `Singer: ${next.singer} · ${secs}`);
  }

  const over = (a, b, c) => { $("overlay").hidden = false; fil("over1", false); fil("over2", false); text("over1", a); text("over2", b); text("over3", c); };
  if (track) $("overlay").hidden = true;
  else if (handover) {
    const secs = Math.ceil((handover.startsAtMs - room.hostNow()) / 1000);
    const when = handover.startsAtMs == null ? "Waiting for the host"
      : secs > 0 ? `Starts in ${secs}`
      : cur?.state === "READY" ? "Starting…" : `Preparing ${cur?.progress ?? 0}%`;
    if (iSing(cur)) { over(`Ikaw na, ${handover.singer}!`, handover.title, `It's your turn · ${when}`); fil("over1", true); }
    else over(`Pass the mic to ${handover.singer}`, handover.title, when);
  } else if (!cur) { over("", "Walang gustong kumanta? Himala.", "Add a song to get going."); fil("over2", true); }
}

// ------------------------------------------------------------ queue and search

function whenText(ms) {
  const min = Math.round(ms / 60_000);
  return min < 1 ? "in under a minute" : `in about ${min} min`;
}

/** Upcoming songs with an estimate of when each one starts. */
function waits() {
  let ms = remainingMs();
  return upcoming().map((q) => {
    ms += HANDOVER_MS;
    const w = { q, when: q.state === "DOWNLOADING" ? `Preparing ${q.progress}%` : whenText(ms) };
    ms += q.durationMs;
    return w;
  });
}

function queueRow({ q, when }) {
  const mine = isMine(q);
  return el("li", {}, thumb(q.thumbUrl),
    el("div", { className: "grow" }, el("div", { className: "name el" }, q.title),
      el("div", { className: `small el ${mine ? "mine" : "dim"}` }, `${iSing(q) && q.singer === q.addedBy ? "You" : q.singer} · ${when}`)),
    mine && iconButton("mic", "Change singer", () => openSinger(q)),
    mine && iconButton("bin", "Remove", () => {
      room.send({ type: "QUEUE_REMOVE", queueItemId: q.queueItemId });
      $("queueSheet").close();
      toast(`Removed ${q.title}`, "Undo", () => room.send({ type: "QUEUE_RESTORE", queueItemId: q.queueItemId }));
    }));
}

function renderQueue() {
  const list = waits();
  for (const id of ["queue", "queueSide"]) {
    $(id).replaceChildren(...(list.length ? list.map(queueRow) : [el("li", { className: "dim" }, "Nothing waiting. Be the first to add one.")]));
  }
  const next = list[0];
  const mine = list.find((w) => iSing(w.q));
  text("barTitle", next ? `Next: ${next.q.title}` : "The queue is empty");
  text("barSub", !next ? "Add a song to keep going"
    : mine === next ? `You're singing ${whenText(remainingMs() + HANDOVER_MS)}`
    : mine ? `Your turn: ${mine.when}`
    : `${next.q.singer} · ${list.length} in the queue`);
}

function renderNow() {
  const cur = current();
  text("nowTitle", cur?.title ?? "Nothing playing");
  text("nowSub", cur ? `Singing: ${cur.singer}` : "");
  $("controls").hidden = !room?.settings?.guestsCanControl || !cur;
  const playing = !!track && room.anchor?.status === "PLAYING";
  $("toggle").setAttribute("aria-label", playing ? "Pause" : "Play");
  $("toggleIcon").setAttribute("href", playing ? "#i-pause" : "#i-play");
}

function resultRow(r) {
  const queued = queue.some((q) => q.videoId === r.videoId && !FINISHED.includes(q.state));
  const add = iconButton("plus", "Add to queue", () => {
    adding.add(r.videoId);
    add.disabled = true;
    setTimeout(() => (add.disabled = false), 1500);
    room.send({ type: "QUEUE_ADD", videoId: r.videoId, title: r.title, channel: r.channel, durationMs: r.durationMs, thumbUrl: r.thumbUrl });
  }, "add");
  add.disabled = !room.settings.guestsCanAdd;
  return el("li", {}, thumb(r.thumbUrl),
    el("div", { className: "grow" }, el("div", { className: "name el" }, r.title),
      el("div", { className: "small dim el" }, `${queued ? "Already in the queue" : r.channel} · ${fmt(r.durationMs)}`)),
    add);
}

/** Before a search: songs already sung in this room (still on the Host, so they start fast). */
function renderResults() {
  if (!room?.settings) return;
  let list = found;
  let head = "Karaoke versions";
  if (!found) {
    list = [...new Map(queue.filter((q) => q.state === "DONE").reverse().map((q) => [q.videoId, q])).values()];
    head = list.length ? "Sung tonight" : "Search for a song and we'll find karaoke versions.";
  } else if (!found.length) head = "No karaoke versions found. Try another title.";
  if (pendingSearch) head = "Searching…";
  if (!room.settings.guestsCanAdd) head = "The host has turned off adding songs.";
  text("resultsHead", head);
  $("results").replaceChildren(...(pendingSearch ? [] : list.map(resultRow)));
}

function render() {
  renderNow();
  renderStage();
  renderQueue();
}

$("searchForm").onsubmit = (e) => {
  e.preventDefault();
  const q = $("q").value.trim();
  if (!q) return;
  pendingSearch = `r${++reqSeq}`;
  renderResults();
  room.send({ type: "SEARCH", requestId: pendingSearch, q });
  $("q").blur();
};
$("q").oninput = () => {
  if ($("q").value) return;
  found = pendingSearch = null;
  renderResults();
};

$("toggle").onclick = () => room.send({ type: "PLAYER_CONTROL", action: $("toggle").getAttribute("aria-label") === "Pause" ? "PAUSE" : "PLAY" });
$("skip").onclick = () => room.send({ type: "PLAYER_CONTROL", action: "SKIP" });

// ------------------------------------------------------------ sheets

function openSheet(id) {
  document.querySelectorAll("dialog[open]").forEach((d) => d.close());
  $("toast").hidden = true;
  document.documentElement.style.setProperty("--video-bottom", `${Math.round($("stage").getBoundingClientRect().bottom)}px`);
  $(id).showModal();
}
document.querySelectorAll("dialog").forEach((d) => d.addEventListener("click", (e) => {
  const r = d.getBoundingClientRect();
  const outside = e.target === d && (e.clientY < r.top || e.clientY > r.bottom || e.clientX < r.left || e.clientX > r.right);
  if (outside || e.target.closest("[data-close]")) d.close();
}));

$("nextBar").onclick = () => openSheet("queueSheet");

function openSinger(q) {
  singerFor = q.queueItemId;
  $("singer").value = q.singer;
  const names = [...new Set([q.addedBy, ...members.map((m) => m.name)])];
  $("names").replaceChildren(...names.map((n) => el("button", { type: "button", className: "el", onclick: () => saveSinger(n) }, n)));
  openSheet("singerSheet");
}
function saveSinger(name) {
  room.send({ type: "QUEUE_SINGER", queueItemId: singerFor, singer: name });
  $("singerSheet").close();
}
$("singerForm").onsubmit = (e) => { e.preventDefault(); saveSinger($("singer").value); };

$("inviteBtn").onclick = () => {
  const url = `${location.origin}/`; // the address that works on this Wi-Fi
  const m = qrMatrix(url);
  $("qr").setAttribute("viewBox", `-4 -4 ${m.length + 8} ${m.length + 8}`);
  $("qr").firstElementChild.setAttribute("d", qrPath(m));
  text("joinUrl", location.host);
  openSheet("inviteSheet");
};

// ------------------------------------------------------------ full screen

function setFull(on) {
  $("stage").classList.toggle("fs", on);
  $("fsExit").hidden = !on;
  // Hides the browser's bars where that's supported; iPhones just get the enlarged stage.
  if (on) document.documentElement.requestFullscreen?.().catch(() => {});
  else if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
}
$("fs").onclick = () => setFull(true);
$("fsExit").onclick = () => setFull(false);
document.addEventListener("fullscreenchange", () => { if (!document.fullscreenElement) setFull(false); });

// ------------------------------------------------------------ room events

function setQueue(m) {
  const before = new Set(queue.map((q) => q.queueItemId));
  queue = m.queue;
  currentId = m.currentId ?? null;
  const added = queue.find((q) => !before.has(q.queueItemId) && isMine(q) && adding.delete(q.videoId));
  if (added) toast(`Added ${added.title}`, "Change singer", () => openSinger(added));
  render();
  renderResults();
}

function setStatus(s) {
  const ok = s === "connected";
  text("status", ok ? "In sync · sound is on the host's speaker" : s[0].toUpperCase() + s.slice(1));
  $("status").classList.toggle("lost", !ok);
}

$("joinForm").onsubmit = async (e) => {
  e.preventDefault();
  const name = $("name").value.trim() || deviceLabel();
  try { localStorage.setItem("kantropa-name", name); } catch {}
  $("join").hidden = true;
  $("room").hidden = false;
  // The tap unlocks playback on iOS; muted video can then start by itself.
  video.play().catch(() => {});
  video.pause();
  const keepAwake = async () => { try { await navigator.wakeLock?.request("screen"); } catch {} };
  document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible") keepAwake(); });
  keepAwake();

  room = new Room({ role: "guest", name });
  follower = new Follower(video, target, {
    onStatus: (s) => { $("badge").hidden = !s; $("badge").textContent = s; },
  });
  room.addEventListener("status", (e) => setStatus(e.detail));
  room.addEventListener("WELCOME", (e) => {
    const m = e.detail;
    text("roomName", `Room ${m.roomCode}`);
    handover = m.handover ?? null;
    // TRACK_LOAD follows if a song is playing. After a reconnect, drop one that has ended meanwhile.
    if (track && (m.currentId !== track.queueItemId || handover)) { follower.stop(); track = null; }
    queue = []; // everything is known already: no "Added" message for old songs
    adding.clear();
    setQueue(m);
  });
  room.addEventListener("QUEUE_UPDATED", (e) => setQueue(e.detail));
  room.addEventListener("HANDOVER", (e) => { handover = e.detail.handover ?? null; render(); });
  room.addEventListener("MEMBERS", (e) => { members = e.detail.members; });
  room.addEventListener("SETTINGS", () => { render(); renderResults(); });
  room.addEventListener("TRACK_LOAD", (e) => load(e.detail));
  room.addEventListener("PLAY_AT", () => { follower.markEarly(); renderNow(); });
  room.addEventListener("PLAYBACK_ANCHOR", (e) => {
    const a = e.detail;
    if (a.status === "ENDED") return ended();
    if (a.start) follower.markEarly();
    renderNow();
  });
  room.addEventListener("SEARCH_RESULT", (e) => {
    if (e.detail.requestId !== pendingSearch) return;
    pendingSearch = null;
    found = e.detail.results;
    renderResults();
    if (e.detail.error) text("resultsHead", e.detail.error);
  });
  room.addEventListener("ITEM_FAILED", (e) => toast(`"${e.detail.title}" couldn't be loaded and was skipped.`));
  room.addEventListener("ERROR", (e) => {
    adding.clear();
    const quip = e.detail.code === "cap" ? "Uy, pasingitin mo naman ang iba." : "";
    toast((ERRORS[e.detail.code] ?? (() => e.detail.msg ?? "Error"))(e.detail), null, null, quip);
  });
  setInterval(renderStage, 250);
  setInterval(() => { if (!document.querySelector("dialog[open]")) renderQueue(); }, 15_000); // waiting times
};
