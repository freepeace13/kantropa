// Guest sync engine, from the karaoke-poc sync lab: room connection, clock offset
// (network-modes §6), on-screen position, and the drift follower (media-playback-search §7.4)
// with the start-up fixes of poc-results-and-changes §4 (expectedStartDelayMs, early window).

export const perfToEpoch = (p) => performance.timeOrigin + p;
export const localNow = () => performance.timeOrigin + performance.now();
export const clamp = (x, a, b) => Math.max(a, Math.min(b, x));

export function deviceLabel() {
  const ua = navigator.userAgent;
  const os = /iPhone|iPad/.test(ua) ? "iOS" : /Android/.test(ua) ? "Android" : /Mac/.test(ua) ? "macOS" : /Windows/.test(ua) ? "Windows" : "other";
  const br = /CriOS|Chrome/.test(ua) && !/Edg/.test(ua) ? "Chrome" : /Firefox|FxiOS/.test(ua) ? "Firefox" : /Safari/.test(ua) ? "Safari" : "browser";
  const model = /Android [\d.]+; ([^;)]+)/.exec(ua)?.[1] ?? "";
  return `${os} ${br}${model ? ` · ${model}` : ""}`;
}

function guestId() {
  try {
    let id = localStorage.getItem("ks-id");
    if (!id) localStorage.setItem("ks-id", (id = crypto.randomUUID?.() ?? String(Math.random()).slice(2, 14) + "-x"));
    return id;
  } catch {
    return `${Date.now()}-${Math.floor(Math.random() * 1e6)}`;
  }
}

/** WebSocket room connection with clock sync and the spec 6.6 reconnect policy. */
export class Room extends EventTarget {
  constructor({ role, name }) {
    super();
    this.role = role;
    this.name = name;
    this.id = guestId();
    this.offset = 0; // serverClock − localClock (ms)
    this.rtt = null;
    this.anchor = null;
    this.btOffsetMs = 0;
    this.attempt = 0;
    this.connectedAt = 0;
    this.connect();
    setInterval(() => this.clockSync(), 30_000); // re-run every 30 s (spec 7.1)
  }

  emit(type, detail) {
    this.dispatchEvent(new CustomEvent(type, { detail }));
  }

  connect() {
    const ws = new WebSocket(`ws://${location.host}/ws`);
    this.ws = ws;
    ws.onopen = () => {
      this.connectedAt = performance.now();
      ws.send(JSON.stringify({ type: "JOIN_ROOM", name: this.name, guestId: this.id, ua: deviceLabel() }));
      this.emit("status", "connected");
    };
    ws.onmessage = (e) => this.onMessage(JSON.parse(e.data));
    ws.onclose = () => {
      this.emit("status", "disconnected");
      // Reset the counter after 120 s connected; 2 s × attempt; give up after 6.
      if (this.connectedAt && performance.now() - this.connectedAt > 120_000) this.attempt = 0;
      this.connectedAt = 0;
      if (++this.attempt > 6) return this.emit("status", "gave up — reload the page");
      this.emit("status", `reconnecting (${this.attempt}/6)…`);
      setTimeout(() => this.connect(), 2000 * this.attempt);
    };
  }

  send(msg) {
    if (this.ws?.readyState === 1) this.ws.send(JSON.stringify(msg));
  }

  /** 5 pings 200 ms apart; keep the lowest round trip (spec network-modes 6). */
  clockSync() {
    this.best = Infinity;
    for (let i = 0; i < 5; i++) setTimeout(() => this.send({ type: "CLOCK_PING", c: localNow() }), i * 200);
  }

  hostNow(perf = performance.now()) {
    return perfToEpoch(perf) + this.offset;
  }

  onMessage(m) {
    switch (m.type) {
      case "CLOCK_PONG": {
        const t = localNow();
        const rtt = t - m.c;
        if (rtt >= 0 && rtt < this.best) {
          this.best = rtt;
          this.rtt = rtt;
          this.offset = m.s - (m.c + rtt / 2);
          this.emit("clock", { rtt, offset: this.offset });
        }
        return;
      }
      case "WELCOME":
        this.offset = m.serverNow - localNow(); // first guess until pongs arrive
        this.btOffsetMs = m.settings.btOffsetMs;
        this.settings = m.settings;
        this.roomCode = m.roomCode;
        this.you = m.you;
        this.anchor = m.anchor;
        this.attempt = 0;
        this.clockSync();
        break;
      case "PLAY_AT":
        // Start when the Host really starts, not when it was scheduled (§4.2).
        this.anchor = { ...m, hostTimeMs: m.hostTimeMs + (m.expectedStartDelayMs || 0) };
        break;
      case "PLAYBACK_ANCHOR":
        this.anchor = m;
        break;
      case "SETTINGS":
        this.btOffsetMs = m.settings.btOffsetMs;
        this.settings = m.settings;
        break;
    }
    this.emit(m.type, m);
  }
}

/** Position of what's on screen, via requestVideoFrameCallback where available. */
export class Clocked {
  constructor(el) {
    this.el = el;
    this.frame = null;
    this.rvfc = typeof el.requestVideoFrameCallback === "function";
    this.frameListeners = new Set();
    if (this.rvfc) {
      const cb = (nowTs, meta) => {
        this.frame = { media: meta.mediaTime * 1000, at: meta.expectedDisplayTime ?? nowTs };
        for (const f of this.frameListeners) f(this.frame);
        el.requestVideoFrameCallback(cb);
      };
      el.requestVideoFrameCallback(cb);
    }
  }

  onFrame(f) {
    this.frameListeners.add(f);
    return () => this.frameListeners.delete(f);
  }

  posMs(perf = performance.now()) {
    const el = this.el;
    if (this.rvfc && this.frame && !el.paused && !el.seeking && perf - this.frame.at < 300) {
      return this.frame.media + (perf - this.frame.at) * el.playbackRate;
    }
    return el.currentTime * 1000;
  }
}

/** Waits until a local performance.now() time, then calls fn (setTimeout + short spin). */
export function at(perfTime, fn) {
  const wait = perfTime - performance.now();
  const spin = () => {
    while (performance.now() < perfTime) {}
    fn();
  };
  if (wait > 8) setTimeout(spin, wait - 6);
  else spin();
}

/**
 * Drift-correction loop (spec 7.4), every 250 ms.
 * getTarget(perf) → null | { waiting, startsAtPerf, positionMs, playing }
 */
export class Follower {
  constructor(el, getTarget, { onSample = () => {}, onStatus = () => {} } = {}) {
    this.el = el;
    this.clock = new Clocked(el);
    this.getTarget = getTarget;
    this.onSample = onSample;
    this.onStatus = onStatus;
    this.seekEstMs = 150; // learned (spec 7.4)
    this.startEstMs = 300; // learned time from play() to first frame
    this.settledAt = 0; // steady once 3 s past a start/seek
    this.pending = null; // { kind, t0 }
    this.scheduled = false;
    this.stalled = false;
    this.active = false;
    this.lastDrift = null;
    this.earlyUntil = 0; // early correction window (§4.3)
    this.earlyJumps = 0;
    el.addEventListener("waiting", () => {
      if (this.active && !el.paused) {
        this.stalled = true;
        this.sample(null, "stall");
        this.onStatus("Catching up…");
      }
    });
    el.addEventListener("playing", () => {
      if (this.stalled) this.settledAt = performance.now() + 3000;
      this.stalled = false;
      this.onStatus("");
    });
    this.clock.onFrame(() => this.frameArrived());
    this.timer = setInterval(() => this.tick(), 250);
  }

  /** First frame after a seek/start: learn how long it took. */
  frameArrived() {
    const p = this.pending;
    if (!p || this.el.paused || this.el.seeking) return;
    const took = performance.now() - p.t0;
    if (took > 5000) return (this.pending = null);
    if (p.kind === "seek") this.seekEstMs = clamp((this.seekEstMs + took) / 2, 50, 3000);
    if (p.kind === "start") this.startEstMs = clamp((this.startEstMs + took) / 2, 50, 3000);
    this.pending = null;
  }

  /** Within 10 s of a start, resume, seek or start anchor: jump at > 150 ms (max 2 jumps). */
  markEarly() {
    this.earlyUntil = performance.now() + 10_000;
    this.earlyJumps = 0;
  }

  stop() {
    this.active = false;
    this.setRate(1);
    if (!this.el.paused) this.el.pause();
  }

  seekTo(ms, kind = "seek") {
    this.el.currentTime = Math.max(0, ms) / 1000;
    this.pending = { kind, t0: performance.now() };
    this.settledAt = performance.now() + 3000;
  }

  sample(drift, action) {
    this.onSample({
      t: Math.round(localNow()),
      d: drift == null ? null : Math.round(drift * 10) / 10,
      r: +this.el.playbackRate.toFixed(3),
      a: action,
      steady: drift != null && action !== "seek" && !this.stalled && !this.el.paused && performance.now() > this.settledAt && !this.pending,
    });
  }

  setRate(r) {
    if (Math.abs(this.el.playbackRate - r) < 0.002) return false;
    this.el.playbackRate = r;
    return true;
  }

  tick() {
    if (!this.active || this.el.readyState < 2) return;
    const perf = performance.now();
    const t = this.getTarget(perf);
    if (!t) return;
    const el = this.el;
    const pos = this.clock.posMs(perf);

    if (t.waiting) {
      // A PLAY_AT in the future: sit at its position, start exactly on time.
      if (!el.paused) el.pause();
      if (Math.abs(pos - t.positionMs) > 40 && !el.seeking) this.seekTo(t.positionMs, "start");
      if (!this.scheduled && t.startsAtPerf - perf < 600) {
        this.scheduled = true;
        at(t.startsAtPerf, () => {
          this.scheduled = false;
          this.markEarly();
          this.pending = { kind: "start", t0: performance.now() };
          this.settledAt = performance.now() + 3000;
          el.play().catch(() => {});
        });
      }
      return;
    }
    if (!t.playing) {
      this.setRate(1);
      if (!el.paused) el.pause();
      if (Math.abs(pos - t.positionMs) > 40 && !el.seeking) this.seekTo(t.positionMs);
      return;
    }
    if (el.paused && !this.scheduled) {
      // Late join / resume: open ahead by the learned start time.
      this.seekTo(t.positionMs + this.startEstMs, "start");
      this.markEarly();
      el.play().catch(() => {});
      this.sample(null, "start");
      return;
    }
    if (el.seeking || this.stalled) return;

    const drift = pos - t.positionMs;
    this.lastDrift = drift;
    const abs = Math.abs(drift);
    let action = "none";
    const early = perf < this.earlyUntil && this.earlyJumps < 2;
    if (abs > (early ? 150 : 500)) {
      this.setRate(1);
      this.seekTo(t.positionMs + this.seekEstMs);
      if (early) this.earlyJumps++;
      action = "seek";
    } else if (abs >= 40) {
      if (this.setRate(1 - clamp(drift / 2000, -0.05, 0.05))) action = "rate";
    } else if (abs < 20 && el.playbackRate !== 1) {
      this.setRate(1);
      action = "rate";
    }
    this.sample(drift, action);
  }
}

/** Waits for enough buffered media to start (≥ 2 s or canplaythrough). */
export function whenBuffered(el, ms = 2000, timeoutMs = 4000) {
  return new Promise((resolve) => {
    const started = performance.now();
    const check = () => {
      const b = el.buffered;
      const ahead = b.length ? b.end(b.length - 1) * 1000 - el.currentTime * 1000 : 0;
      if (ahead >= ms || el.readyState >= 4 || (el.readyState >= 2 && performance.now() - started > timeoutMs)) {
        el.removeEventListener("progress", check);
        el.removeEventListener("canplaythrough", check);
        el.removeEventListener("loadeddata", check);
        clearInterval(iv);
        resolve(ahead);
      }
    };
    const iv = setInterval(check, 200);
    el.addEventListener("progress", check);
    el.addEventListener("canplaythrough", check);
    el.addEventListener("loadeddata", check);
    check();
  });
}

export function canPlayHls(el) {
  return !!el.canPlayType("application/vnd.apple.mpegurl");
}
