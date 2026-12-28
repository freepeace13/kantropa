#!/usr/bin/env node
// Mock Host for working on the Guest page without a phone: serves app/src/main/resources/guest,
// speaks the same protocol as Room.kt, and "plays" a local MP4 on a simulated clock.
//
//   node tools/mock-host/server.mjs --video path/to/any.mp4
//   open http://localhost:8080/
//
// Search returns canned results; QUEUE_ADD queues them; every song plays the same --video file
// for --song-seconds (default 30) so the "Next" cue and "Pass the mic" are quick to see.
// --guests-control shows the Guest's play and skip buttons.
// Host buttons: curl localhost:8080/mock/start (or hold, resume, later, skip, pause, play).

import http from "node:http";
import { createReadStream, readFileSync, statSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { attachWs } from "./ws.mjs";

const here = path.dirname(fileURLToPath(import.meta.url));
const guestDir = path.resolve(here, "../../app/src/main/resources/guest");
const args = process.argv.slice(2);
const opt = (n, d) => (args.includes(`--${n}`) ? args[args.indexOf(`--${n}`) + 1] : d);
if (!opt("video")) { console.error("Give it any MP4: node tools/mock-host/server.mjs --video path/to/any.mp4"); process.exit(1); }
const VIDEO = path.resolve(opt("video"));
const SONG_MS = Number(opt("song-seconds", 30)) * 1000;
const TOKEN = "mocktoken";
const now = () => performance.now(); // like HostClock: monotonic, not epoch

const members = new Map(); // conn -> { id, name }
let seq = 0;
const queue = [];
let currentId = null;
let anchor = null;
let playStartedAt = null;
let endTimer = null;

const send = (c, m) => c.open && c.send(m);
const broadcast = (m) => { for (const c of members.keys()) send(c, m); };
const memberList = () => ({ type: "MEMBERS", members: [...members.values()].map(({ id, name }) => ({ id, name, ua: "" })) });
const removed = new Map();
const snapshot = () => ({ type: "QUEUE_UPDATED", queue, currentId });

// ---- "pass the mic" countdown, then playback (Room.kt: maybeStartCurrent)

const HANDOVER_MS = 8000;
let handover = null; // { queueItemId, startsAtMs? }
let handedOverId = null;
let handoverTimer = null;
let started = false; // TRACK_LOAD sent for the current item
let pausedAt = null;

const item = (id) => queue.find((q) => q.queueItemId === id);
const finished = (q) => ["DONE", "SKIPPED", "FAILED"].includes(q.state);
const waiting = () => queue.slice(queue.findIndex((q) => q.queueItemId === currentId) + 1).filter((q) => !finished(q));
const handoverDto = () => {
  const q = handover && item(handover.queueItemId);
  return q ? { ...handover, title: q.title, singer: q.singer } : undefined;
};
function setHandover(h) {
  if (!h) clearTimeout(handoverTimer);
  if (!h && !handover) return;
  handover = h;
  broadcast({ type: "HANDOVER", handover: handoverDto() });
}
function countDown(id, ms = HANDOVER_MS) {
  clearTimeout(handoverTimer);
  setHandover({ queueItemId: id, startsAtMs: now() + ms });
  handoverTimer = setTimeout(() => { handedOverId = id; maybeStart(); }, ms);
}

function advance(state = "DONE") {
  const cur = item(currentId);
  if (cur && !finished(cur)) cur.state = state;
  currentId = waiting()[0]?.queueItemId ?? null;
}

function queueChanged() {
  if (!currentId) advance();
  broadcast(snapshot());
  maybeStart();
}

function maybeStart() {
  const cur = item(currentId);
  // A finished countdown counts only while its song stays current: "Sing later" can bring it back.
  if (handedOverId !== cur?.queueItemId) handedOverId = null;
  if (!cur) return setHandover(null);
  if (started) return;
  if (handedOverId !== cur.queueItemId) {
    if (handover?.queueItemId !== cur.queueItemId) countDown(cur.queueItemId);
    return;
  }
  if (cur.state !== "READY") return;
  setHandover(null);
  started = true;
  cur.state = "PLAYING";
  broadcast(snapshot());
  for (const [c, m] of members) send(c, trackLoad(m));
  setTimeout(() => { if (currentId === cur.queueItemId) playAt(0); }, 1500);
}

function playAt(positionMs) {
  const at = now() + 300;
  pausedAt = null;
  anchor = { type: "PLAY_AT", queueItemId: currentId, positionMs, hostTimeMs: at, expectedStartDelayMs: 0, rate: 1, status: "PLAYING" };
  broadcast(anchor);
  playStartedAt = at - positionMs;
  clearTimeout(endTimer);
  endTimer = setTimeout(() => finish("DONE"), SONG_MS - positionMs + 300);
}

const sendAnchor = (positionMs, status) => {
  anchor = { type: "PLAYBACK_ANCHOR", queueItemId: currentId, positionMs, hostTimeMs: now(), rate: 1, status, start: false };
  broadcast(anchor);
};

function finish(state) {
  clearTimeout(endTimer);
  if (started) sendAnchor(SONG_MS, "ENDED");
  started = false;
  anchor = playStartedAt = pausedAt = null;
  advance(state);
  broadcast(snapshot());
  maybeStart();
}

const actions = {
  start: () => { if (handover) { handedOverId = handover.queueItemId; clearTimeout(handoverTimer); setHandover({ ...handover, startsAtMs: now() }); maybeStart(); } },
  // Too late once the countdown is committed, as in the app.
  hold: () => { if (handover && handedOverId !== handover.queueItemId) { clearTimeout(handoverTimer); setHandover({ queueItemId: handover.queueItemId }); } },
  resume: () => { if (handover && !handover.startsAtMs) countDown(handover.queueItemId, 5000); },
  later: () => {
    const next = waiting()[0];
    if (started || !next) return;
    const [cur] = queue.splice(queue.findIndex((q) => q.queueItemId === currentId), 1);
    queue.splice(queue.indexOf(next) + 1, 0, cur);
    currentId = next.queueItemId;
    queueChanged();
  },
  skip: () => finish("SKIPPED"),
  pause: () => { if (playStartedAt == null) return; pausedAt = now() - playStartedAt; playStartedAt = null; clearTimeout(endTimer); sendAnchor(pausedAt, "PAUSED"); },
  play: () => { if (!started) return actions.start(); if (pausedAt != null) playAt(pausedAt); },
};

function trackLoad(m, late = false) {
  const q = item(currentId);
  if (!q || !started) return null;
  return { type: "TRACK_LOAD", queueItemId: currentId, mediaUrl: `http://${m.host}:8081/media/${currentId}/video?t=${TOKEN}`, mediaType: "MP4", durationMs: SONG_MS, title: q.title, addedBy: q.addedBy, singer: q.singer, late };
}

setInterval(() => {
  if (playStartedAt == null || now() < playStartedAt) return;
  sendAnchor(now() - playStartedAt, "PLAYING");
}, 1000);

const settings = { btOffsetMs: 0, guestsCanAdd: true, guestsCanControl: args.includes("--guests-control"), guestCap: 5, queueOrder: "ADDED" };

const pages = http.createServer((req, res) => {
  const u = new URL(req.url, "http://x");
  const act = /^\/mock\/(\w+)$/.exec(u.pathname)?.[1];
  if (act) { res.writeHead(Object.hasOwn(actions, act) ? 200 : 404); if (Object.hasOwn(actions, act)) actions[act](); return res.end(); }
  const name = u.pathname === "/" ? "index.html" : u.pathname.slice(1);
  if (!/^[a-z]+\.(html|js|css|svg)$/.test(name)) { res.writeHead(404); return res.end(); }
  const type = { html: "text/html", js: "text/javascript", css: "text/css", svg: "image/svg+xml" }[name.split(".").pop()];
  try {
    res.writeHead(200, { "content-type": `${type}; charset=utf-8`, "cache-control": "no-store" });
    res.end(readFileSync(path.join(guestDir, name)));
  } catch { res.writeHead(404); res.end(); }
});

attachWs(pages, "/ws", (conn, req) => {
  const host = (req.headers.host ?? "localhost").replace(/:\d+$/, "");
  conn.on("message", (text) => {
    const m = JSON.parse(text);
    switch (m.type) {
      case "CLOCK_PING": return send(conn, { type: "CLOCK_PONG", c: m.c, s: now() });
      case "JOIN_ROOM": {
        const me = { id: m.guestId, name: m.name, host };
        members.set(conn, me);
        send(conn, { type: "WELCOME", you: me.id, roomCode: "MOCK42", serverNow: now(), settings, queue, currentId, anchor, handover: handoverDto() });
        broadcast(memberList());
        const tl = trackLoad(me, true);
        if (tl) send(conn, tl);
        return;
      }
      case "SEARCH": {
        const results = [1, 2, 3, 4].map((i) => ({ videoId: `mockvid000${i}`, title: `${m.q} (Karaoke Version) #${i}`, channel: "Mock Karaoke", durationMs: SONG_MS, thumbUrl: "" }));
        return setTimeout(() => send(conn, { type: "SEARCH_RESULT", requestId: m.requestId, results }), 400);
      }
      case "QUEUE_ADD": {
        const me = members.get(conn);
        const mine = waiting().filter((q) => q.addedById === me.id).length;
        if (mine >= settings.guestCap) return send(conn, { type: "ERROR", code: "cap", limit: settings.guestCap });
        const added = { queueItemId: `q_${++seq}`, videoId: m.videoId, title: m.title, channel: m.channel, durationMs: SONG_MS, thumbUrl: null, addedBy: me.name, addedById: me.id, singer: m.singer?.trim() || me.name, state: "DOWNLOADING", progress: 0 };
        queue.push(added);
        queueChanged();
        let p = 0;
        const iv = setInterval(() => {
          p += 25;
          added.progress = p;
          if (p >= 100) { clearInterval(iv); added.state = "READY"; maybeStart(); }
          broadcast(snapshot());
        }, 300);
        return;
      }
      case "QUEUE_REMOVE": {
        const me = members.get(conn);
        const i = queue.findIndex((q) => q.queueItemId === m.queueItemId && q.addedById === me.id && q.queueItemId !== currentId);
        if (i < 0) return send(conn, { type: "ERROR", code: "denied" });
        removed.set(m.queueItemId, { q: queue[i], after: queue[i - 1]?.queueItemId });
        queue.splice(i, 1);
        return broadcast(snapshot());
      }
      case "QUEUE_RESTORE": {
        const r = removed.get(m.queueItemId);
        if (!r || r.q.addedById !== members.get(conn).id) return send(conn, { type: "ERROR", code: "denied" });
        removed.delete(m.queueItemId);
        const cur = queue.findIndex((q) => q.queueItemId === currentId);
        queue.splice(currentId ? Math.max(queue.findIndex((q) => q.queueItemId === r.after), cur) + 1 : queue.length, 0, r.q);
        return queueChanged();
      }
      case "QUEUE_SINGER": {
        const q = item(m.queueItemId);
        if (!q || q.addedById !== members.get(conn).id) return send(conn, { type: "ERROR", code: "denied" });
        q.singer = m.singer.trim() || q.addedBy;
        broadcast(snapshot());
        if (handover?.queueItemId === q.queueItemId) broadcast({ type: "HANDOVER", handover: handoverDto() });
        return;
      }
      case "PLAYER_CONTROL":
        if (!settings.guestsCanControl) return send(conn, { type: "ERROR", code: "denied" });
        return actions[m.action.toLowerCase()]?.();
      case "TRACK_READY":
      case "DRIFT":
        return;
      default:
        return send(conn, { type: "ERROR", code: "bad" });
    }
  });
  conn.on("close", () => { members.delete(conn); broadcast(memberList()); });
});

const media = http.createServer((req, res) => {
  const u = new URL(req.url, "http://x");
  if (u.searchParams.get("t") !== TOKEN) { res.writeHead(403); return res.end(); }
  const size = statSync(VIDEO).size;
  const m = /bytes=(\d*)-(\d*)/.exec(req.headers.range ?? "");
  const h = { "content-type": "video/mp4", "accept-ranges": "bytes", "access-control-allow-origin": "*" };
  if (!m) { res.writeHead(200, { ...h, "content-length": size }); return createReadStream(VIDEO).pipe(res); }
  const start = Number(m[1] || 0);
  const end = m[2] ? Math.min(Number(m[2]), size - 1) : size - 1;
  res.writeHead(206, { ...h, "content-range": `bytes ${start}-${end}/${size}`, "content-length": end - start + 1 });
  createReadStream(VIDEO, { start, end }).pipe(res);
});

pages.listen(8080, () => media.listen(8081, () => console.log(`mock host: http://localhost:8080/  (video ${VIDEO}, songs ${SONG_MS / 1000}s)`)));
