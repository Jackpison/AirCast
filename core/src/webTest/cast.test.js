// Runs the web sender in Chromium against the real receiver code and decodes what arrives.
// Usage: node cast.test.js "<java command that runs WebDemoKt>"
const { chromium } = require("playwright");
const { spawn, execFileSync } = require("child_process");
const fs = require("fs"), os = require("os"), path = require("path"), assert = require("assert");

const pages = path.join(__dirname, "../main/resources/web");
const wait = async (what, test, ms = 15000) => { const end = Date.now() + ms; while (!test()) { if (Date.now() > end) throw new Error(`Timed out: ${what}`); await new Promise((r) => setTimeout(r, 50)); } };

async function run(mode) {
  const out = fs.mkdtempSync(path.join(os.tmpdir(), "aircast-web-"));
  const server = spawn("sh", ["-c", `exec ${process.argv[2]} '${pages}' '${out}' ${mode}`]);
  let log = "", seen = [];
  server.stdout.on("data", (d) => { log += d; });
  server.stderr.on("data", (d) => process.stderr.write(d));
  const lines = (word) => log.split("\n").filter((l) => l.startsWith(word));
  const browser = await chromium.launch({ channel: "chromium", ignoreDefaultArgs: ["--mute-audio"], args: ["--auto-accept-this-tab-capture", "--auto-select-tab-capture-source-by-title=Moving", "--autoplay-policy=no-user-gesture-required"] });
  try {
    await wait("server", () => lines("PORT").length);
    const context = await browser.newContext({ ignoreHTTPSErrors: true, viewport: { width: 1280, height: 720 } });
    const moving = await context.newPage();
    await moving.setContent(`<title>Moving</title><body style="margin:0;background:#103050"><div id=b style="position:absolute;width:300px;height:300px;top:200px;background:#ff8a3d"></div>
      <script>let x=0;setInterval(()=>{x=(x+7)%900;b.style.left=x+"px"},16);
      const c=new AudioContext(),o=c.createOscillator(),g=c.createGain();g.gain.value=.3;o.frequency.value=440;o.connect(g).connect(c.destination);o.start()</script>`);
    const page = await context.newPage();
    const errors = seen;
    page.on("pageerror", (e) => errors.push(e.message));
    page.on("console", (m) => { if (m.type() === "error" || m.type() === "warning") errors.push(m.text()); });
    await page.goto(`https://127.0.0.1:${lines("PORT")[0].split(" ")[1]}/`);
    if (process.env.SHOTS) await page.screenshot({ path: path.join(process.env.SHOTS, `web-${mode}.png`) });
    await page.click("#share");
    if (mode === "PIN") {
      await page.waitForSelector("#pin:not([hidden])");
      await wait("PIN", () => lines("PIN").length);
      const pin = lines("PIN")[0].split(" ")[1];
      await page.fill("#pinCode", pin === "0000" ? "1111" : "0000"); await page.click("#pinForm button");
      await wait("second PIN", () => lines("PIN").length > 1 || /wrong/.test(log), 5000);
      await page.waitForFunction(() => /wrong/.test(document.getElementById("pinText").textContent));
      await page.fill("#pinCode", lines("PIN").at(-1).split(" ")[1]); await page.click("#pinForm button");
    }
    await wait("30 frames", () => lines("FRAME").length > 30);
    if (process.env.SHOTS) await page.screenshot({ path: path.join(process.env.SHOTS, `web-${mode}-live.png`) });
    if (mode === "PIN") { // this TV asks for 15 pictures a second
      const before = lines("FRAME").length;
      await new Promise((r) => setTimeout(r, 2000));
      const rate = (lines("FRAME").length - before) / 2;
      console.log(`  asked for 15 pictures a second, got ${rate}`);
      assert(rate > 5 && rate < 20, `${rate} pictures a second`);
    }
    await wait("key frame request", () => lines("ASKED").length);
    const asked = lines("FRAME true").length;
    await wait("answer to it", () => lines("FRAME true").length > asked || asked > 1, 3000);
    if (mode === "OPEN") {
      await wait("the TV to end it", () => lines("END").length);
      await page.waitForFunction(() => document.getElementById("problem").textContent === "Stopped on the TV.");
    } else { await page.click("#stop"); await wait("end", () => lines("END").length); }
    assert.equal(lines("FRAME").filter((l) => l.endsWith("BACKWARDS")).length, 0, "timestamps go forward");
    assert.deepEqual(errors, []);
    const [, codec, w, h] = lines("VIDEO")[0].split(" ");
    const count = check(out, codec, +w, +h);
    const pcm = fs.readFileSync(path.join(out, "sound.pcm"));
    let crossings = 0, peak = 0;
    for (let i = 4; i + 1 < pcm.length; i += 4) { const a = pcm.readInt16LE(i - 4), b = pcm.readInt16LE(i); if (a < 0 && b >= 0) crossings++; peak = Math.max(peak, Math.abs(b)); }
    const hz = crossings / (pcm.length / 192000);
    assert(hz > 420 && hz < 460 && peak > 8000, `the 440 Hz tone arrives (${hz} Hz, peak ${peak})`);
    console.log(`${mode}: ${codec} ${w}x${h}, ${count} pictures decoded, sound ${pcm.length / 192000}s ${Math.round(hz)} Hz peak ${peak}`);
  } catch (e) {
    for (const p of browser.contexts()[0]?.pages() ?? []) console.error(p.url(), await p.evaluate(() => document.body.innerText).catch(() => ""));
    console.error(log.slice(0, 1500), seen);
    throw e;
  } finally { await browser.close(); server.kill(); }
}

/** Rebuilds a file ffmpeg can read, decodes it, and looks for the moving orange square. */
function check(out, codec, w, h) {
  const raw = fs.readFileSync(path.join(out, "video.bin"));
  const frames = [];
  for (let i = 0; i < raw.length;) { const n = raw.readUInt32BE(i); frames.push(raw.subarray(i + 13, i + 13 + n)); i += 13 + n; }
  const file = path.join(out, codec === "vp8" ? "v.ivf" : "v.h264");
  if (codec === "vp8") {
    const head = Buffer.alloc(32); head.write("DKIF"); head.writeUInt16LE(32, 6); head.write("VP80", 8); head.writeUInt16LE(w, 12); head.writeUInt16LE(h, 14); head.writeUInt32LE(30, 16); head.writeUInt32LE(1, 20); head.writeUInt32LE(frames.length, 24);
    fs.writeFileSync(file, Buffer.concat([head, ...frames.flatMap((f, i) => { const b = Buffer.alloc(12); b.writeUInt32LE(f.length); b.writeUInt32LE(i, 4); return [b, f]; })]));
  } else fs.writeFileSync(file, Buffer.concat(frames));
  const rgb = execFileSync("ffmpeg", ["-v", "error", "-i", file, "-vf", "scale=64:36", "-fps_mode", "passthrough", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"], { maxBuffer: 1 << 28 });
  const size = 64 * 36 * 3, count = rgb.length / size;
  assert.equal(count, frames.length, "every picture decodes");
  const places = new Set();
  for (let f = 0; f < count; f++) for (let x = 0; x < 64; x++) { const p = f * size + (18 * 64 + x) * 3; if (rgb[p] > 200 && rgb[p + 2] < 120) { places.add(x); break; } }
  assert(places.size > 5, `the square moves (${places.size})`);
  return count;
}

(async () => { for (const mode of ["OPEN", "PIN"]) await run(mode); })().catch((e) => { console.error(e); process.exit(1); });
