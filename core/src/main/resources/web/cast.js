"use strict";
// Shares a screen with an AirCast TV: WebCodecs for the picture, 16-bit PCM for the sound, one WebSocket.
const $ = (id) => document.getElementById(id);
const VIDEO = 1, AUDIO = 2;
const MODES = {
  smooth: { width: 1920, fps: 60, bits: 0.1, hint: "motion" },
  sharp: { width: 2560, fps: 30, bits: 0.16, hint: "detail" },
  uhd: { width: 3840, fps: 30, bits: 0.12, hint: "detail" },
};
let session = null;

const stored = (key, make) => {
  try { return localStorage.getItem(key) || (localStorage.setItem(key, make()), localStorage.getItem(key)); } catch { return make(); }
};
const deviceId = stored("id", () => Array.from(crypto.getRandomValues(new Uint8Array(16)), (b) => b.toString(16).padStart(2, "0")).join(""));

function guessName() {
  const ua = navigator.userAgent;
  const system = /CrOS/.test(ua) ? "Chromebook" : /Windows/.test(ua) ? "Windows PC" : /Android/.test(ua) ? "Android" : /Mac/.test(ua) ? "Mac" : /Linux/.test(ua) ? "Linux PC" : "Computer";
  const browser = /Edg\//.test(ua) ? "Edge" : /Firefox\//.test(ua) ? "Firefox" : /Chrome\//.test(ua) ? "Chrome" : /Safari\//.test(ua) ? "Safari" : "Browser";
  return `${browser} on ${system}`;
}

function show(part) { for (const p of ["setup", "pin", "live"]) $(p).hidden = p !== part; $("lead").textContent = part === "live" ? "Sharing to" : "Share your screen to"; }
function fail(message) { $("problem").textContent = message || ""; $("problem").hidden = !message; }

class Session {
  constructor(stream, mode) {
    this.stream = stream;
    this.track = stream.getVideoTracks()[0];
    this.mode = mode;
    this.fps = mode.fps;
    this.wantKey = true;
    this.lastPts = 0;
    this.sent = this.frames = this.total = 0;
    this.track.contentHint = mode.hint;
    this.track.addEventListener("ended", () => this.stop());
  }

  connect(name) {
    const ws = this.ws = new WebSocket(`wss://${location.host}/cast`);
    ws.binaryType = "arraybuffer";
    ws.onopen = () => this.say({ type: "hello", version: 1, id: deviceId, name, kind: "browser" });
    ws.onmessage = (e) => { if (typeof e.data === "string") this.heard(JSON.parse(e.data)); };
    ws.onclose = () => this.stop(this.reason || (this.ready ? "The connection to the TV was lost." : "The TV did not answer."));
  }

  say(o) { if (this.ws.readyState === 1) this.ws.send(JSON.stringify(o)); }

  heard(m) {
    if (m.type === "wait") { $("status").textContent = "Choose Allow on the TV with its remote."; show("live"); }
    else if (m.type === "pin") {
      $("pinText").textContent = m.retry ? "That PIN was wrong. Enter the one on the TV now." : "Enter the PIN shown on the TV";
      show("pin"); $("pinCode").value = ""; $("pinCode").focus();
    }
    else if (m.type === "ok") {
      this.ready = true;
      if (m.fps >= 10 && m.fps < this.fps) { this.fps = m.fps; this.track.applyConstraints({ frameRate: { max: m.fps } }).catch(() => {}); }
      this.begin().catch((e) => this.stop(`This browser could not capture the screen. ${e.message}`));
    }
    else if (m.type === "keyframe") { this.wantKey = true; if (performance.now() - this.lastFrameAt > 100) this.repeat(); }
    else if (m.type === "no" || m.type === "bye") { this.reason = `${m.reason}.`; this.ws.close(); }
  }

  async begin() {
    show("live");
    $("status").textContent = "Your screen is on the TV.";
    $("preview").srcObject = this.stream;
    $("preview").play().catch(() => {});
    this.timer = setInterval(() => this.tick(), 500);
    this.pictures();
    await this.sound().catch((e) => console.warn("Sharing without sound", e));
  }

  // --- Picture ---

  async pictures() {
    try {
      if (window.MediaStreamTrackProcessor) {
        // Keeps running while this tab is hidden, which it usually is.
        this.reader = new MediaStreamTrackProcessor({ track: this.track, maxBufferSize: 2 }).readable.getReader();
        for (;;) {
          const { value, done } = await this.reader.read();
          if (done || this.ended) { value?.close(); break; }
          await this.picture(value);
        }
      } else {
        const video = $("preview");
        const next = async () => {
          if (this.ended) return;
          if (video.videoWidth) await this.picture(new VideoFrame(video, { timestamp: performance.now() * 1000 }));
          video.requestVideoFrameCallback(next);
        };
        video.requestVideoFrameCallback(next);
      }
    } catch (e) { this.stop(`The picture stopped. ${e.message}`); }
  }

  async picture(frame) {
    const width = frame.displayWidth & ~1, height = frame.displayHeight & ~1;
    if (width < 16 || height < 16) { frame.close(); return; }
    if (width !== this.width || height !== this.height) {
      try { await this.prepare(width, height); } catch (e) { frame.close(); throw e; }
    }
    const pts = Math.max(this.lastPts + 1, Math.round(performance.now() * 1000));
    const even = new VideoFrame(frame, { timestamp: pts, visibleRect: { x: 0, y: 0, width: Math.min(width, frame.codedWidth & ~1), height: Math.min(height, frame.codedHeight & ~1) }, displayWidth: width, displayHeight: height });
    frame.close();
    this.last?.close();
    this.last = even;
    this.lastFrameAt = performance.now();
    this.encode(even, pts);
  }

  encode(frame, pts) {
    // Dropping before encoding costs nothing; dropping after would break the pictures that follow.
    const congested = this.ws.bufferedAmount > this.bitrate / 8 * 0.25;
    if (congested || this.encoder.encodeQueueSize > 2) { this.dropped = true; return; }
    this.lastPts = pts;
    this.encoder.encode(frame, { keyFrame: this.wantKey });
    this.wantKey = false;
  }

  /** Sends the last picture again: a still screen produces no new ones. */
  repeat() {
    if (!this.last || this.encoder?.state !== "configured") return;
    const pts = Math.max(this.lastPts + 1, Math.round(performance.now() * 1000));
    const copy = new VideoFrame(this.last, { timestamp: pts });
    this.encode(copy, pts);
    copy.close();
  }

  async prepare(width, height) {
    if (this.encoder?.state === "configured") await this.encoder.flush().catch(() => {});
    if (this.encoder && this.encoder.state !== "closed") this.encoder.close();
    this.top = Math.min(40e6, Math.max(2e6, width * height * this.fps * this.mode.bits));
    this.bitrate = Math.min(this.bitrate || this.top * 0.6, this.top);
    const pixels = width * height;
    const level = pixels > 2560 * 1600 ? "33" : pixels > 1920 * 1088 ? "32" : "2A";
    let config = null;
    for (const codec of [`avc1.6400${level}`, `avc1.4D00${level}`, `avc1.42E0${level}`, "vp8"]) {
      const c = { codec, width, height, bitrate: Math.round(this.bitrate), framerate: this.fps, latencyMode: "realtime" };
      if (codec !== "vp8") c.avc = { format: "annexb" };
      if ((await VideoEncoder.isConfigSupported(c).catch(() => null))?.supported) { config = c; break; }
    }
    if (!config) throw new Error("No usable video encoder.");
    this.width = width; this.height = height; this.config = config;
    this.encoder = new VideoEncoder({ output: (chunk) => this.encoded(chunk), error: (e) => this.stop(`The video encoder stopped. ${e.message}`) });
    this.encoder.configure(config);
    this.wantKey = true;
    this.say({ type: "video", codec: config.codec === "vp8" ? "vp8" : "h264", width, height });
  }

  encoded(chunk) {
    const message = new Uint8Array(12 + chunk.byteLength);
    this.stamp(message, VIDEO, chunk.type === "key", chunk.timestamp);
    chunk.copyTo(message.subarray(12));
    this.push(message);
    this.frames++;
  }

  stamp(message, kind, key, pts) {
    message[0] = kind; message[1] = key ? 1 : 0;
    new DataView(message.buffer).setBigInt64(4, BigInt(Math.round(pts)));
  }

  push(message) { if (this.ws.readyState === 1) { this.ws.send(message); this.sent += message.length; this.total += message.length; } }

  // --- Sound ---

  async sound() {
    if (!this.stream.getAudioTracks().length) { $("status").textContent = "Your screen is on the TV, without sound."; return; }
    const audio = this.audio = new AudioContext({ sampleRate: 48000, latencyHint: "interactive" });
    await audio.audioWorklet.addModule("/sound.js");
    const tap = new AudioWorkletNode(audio, "tap", { numberOfOutputs: 0, channelCount: 2, channelCountMode: "explicit" });
    audio.createMediaStreamSource(new MediaStream(this.stream.getAudioTracks())).connect(tap);
    await audio.resume();
    this.say({ type: "audio", rate: 48000, channels: 2 });
    let at = 0;
    tap.port.onmessage = (e) => {
      if (this.ended) return;
      // Count samples for an even clock; follow the real one if they drift apart.
      const now = performance.now() * 1000 - 20000;
      at = Math.abs(now - at) > 80000 ? now : at + 20000;
      if (this.ws.bufferedAmount > 2e6) return;
      const pcm = new Uint8Array(e.data);
      const message = new Uint8Array(12 + pcm.length);
      this.stamp(message, AUDIO, false, at);
      message.set(pcm, 12);
      this.push(message);
    };
  }

  // --- Housekeeping ---

  tick() {
    this.ticks = (this.ticks || 0) + 1;
    if (this.encoder?.state === "configured") {
      let rate = this.bitrate;
      if (this.dropped) { rate = Math.max(8e5, rate * 0.7); this.calm = 0; }
      else if (++this.calm >= 8 && rate < this.top) { rate = Math.min(this.top, rate * 1.2); this.calm = 0; }
      const lostLast = this.dropped && performance.now() - this.lastFrameAt > 400;
      this.dropped = false;
      if (rate !== this.bitrate) { this.bitrate = rate; this.config.bitrate = Math.round(rate); this.encoder.configure(this.config); this.wantKey = true; }
      if (lostLast) this.repeat(); // the newest picture never went out
    }
    // A TV that lost its power never says goodbye: nothing leaves this computer any more.
    const waiting = this.ws.bufferedAmount, gone = this.total - waiting;
    this.stuck = waiting === 0 || gone > (this.gone ?? -1) ? 0 : this.stuck + 1;
    this.gone = gone;
    if (this.stuck >= 40) { this.stop("The connection to the TV was lost."); return; }
    if (this.ticks % 10 === 0) this.say({ type: "alive" });
    if (this.ticks % 2 === 0) {
      $("numbers").textContent = `${(this.sent * 8 / 1e6).toFixed(1)} Mbps, ${this.frames} fps${this.width ? `, ${this.width}×${this.height}` : ""}`;
      this.sent = this.frames = 0;
    }
  }

  stop(message) {
    if (this.ended) return;
    this.ended = true;
    clearInterval(this.timer);
    this.say({ type: "bye" });
    this.ws?.close();
    this.reader?.cancel().catch(() => {});
    this.stream.getTracks().forEach((t) => t.stop());
    this.audio?.close();
    if (this.encoder && this.encoder.state !== "closed") this.encoder.close();
    this.last?.close();
    $("preview").srcObject = null;
    $("numbers").textContent = "";
    session = null;
    show("setup");
    fail(message);
  }
}

$("name").value = stored("name", guessName);
$("name").addEventListener("change", () => { try { localStorage.setItem("name", $("name").value.trim() || guessName()); } catch { /* private window */ } });

const able = navigator.mediaDevices?.getDisplayMedia && window.VideoEncoder && window.VideoFrame;
if (!able) {
  $("share").disabled = true;
  fail(/Android/.test(navigator.userAgent) ? "Browsers on Android cannot share the screen. Install the AirCast app on this phone instead."
    : /iPhone|iPad/.test(navigator.userAgent) ? "Use Control Centre › Screen Mirroring on this device instead." : "This browser cannot share the screen. Use an up-to-date Chrome or Edge.");
} else if (!window.MediaStreamTrackProcessor) {
  $("hint").textContent = "In this browser, keep this page visible while you share. Chrome and Edge do not need that.";
  $("hint").hidden = false;
}

$("share").addEventListener("click", async () => {
  fail();
  const mode = MODES[$("quality").value];
  let stream;
  try {
    stream = await navigator.mediaDevices.getDisplayMedia({
      video: { width: { max: mode.width }, height: { max: mode.width * 9 / 16 }, frameRate: { ideal: mode.fps } },
      audio: $("sound").checked ? { echoCancellation: false, noiseSuppression: false, autoGainControl: false, suppressLocalAudioPlayback: true } : false,
      systemAudio: "include", windowAudio: "system", selfBrowserSurface: "exclude",
    });
  } catch (e) {
    if (e.name !== "NotAllowedError") fail(`The screen could not be captured. ${e.message}`);
    return;
  }
  session = new Session(stream, mode);
  show("live");
  $("status").textContent = "Connecting…";
  session.connect($("name").value.trim() || guessName());
});
$("stop").addEventListener("click", () => session?.stop());
$("pinForm").addEventListener("submit", (e) => { e.preventDefault(); session?.say({ type: "pin", pin: $("pinCode").value.trim() }); $("status").textContent = "Checking…"; show("live"); });
