// The page works without this file: every download is a plain link to a release that exists.

// Points the downloads at the newest release. A file that has not arrived yet keeps its older link.
fetch("https://api.github.com/repos/Jackpison/AirCast/releases/latest").then((r) => r.json()).then((release) => {
  const version = release.tag_name.slice(1);
  const files = new Map(release.assets.map((a) => [a.name, a.browser_download_url]));
  if (!files.has(`AirCast-${version}-TV.apk`)) return;
  document.getElementById("version").textContent = version;
  document.querySelectorAll("[data-file]").forEach((a) => {
    const url = files.get(`AirCast-${version}-${a.dataset.file}`);
    if (url) a.href = url;
  });
}).catch(() => {});

// On an Android phone, the first button is the app for the phone.
if (/Android/.test(navigator.userAgent) && !/TV|AFT|BRAVIA|Shield/i.test(navigator.userAgent)) {
  const first = document.getElementById("main-download");
  first.href = document.querySelector('.sources [data-file="Android.apk"]').href;
  first.dataset.file = "Android.apk";
  first.textContent = "Download for Android";
}

// The phone grows into a TV, and the TV fills up, as far as the page has been scrolled.
const calm = matchMedia("(prefers-reduced-motion: reduce)").matches;
const hero = document.getElementById("hero"), crowd = document.querySelector(".crowd");
if (calm || !window.CSS || !CSS.supports("position", "sticky") || !CSS.supports("width", "min(1px, 1px)")) {
  document.documentElement.className = "";
} else {
  const screen = document.getElementById("screen"), set = document.getElementById("set");
  const mini = hero.querySelector(".mini"), pick = hero.querySelector(".pick"), done = hero.querySelector(".done"), say = hero.querySelector(".say");
  const words = crowd.querySelectorAll("h2 span"), lights = crowd.querySelectorAll(".light i");
  const clamp = (v) => Math.max(0, Math.min(1, v));
  const ease = (v) => v * v * (3 - 2 * v);
  const far = (section) => clamp(-section.getBoundingClientRect().top / (section.offsetHeight - innerHeight));
  let waiting = false, before = 0;
  const draw = () => {
    waiting = false;
    const w = document.documentElement.clientWidth, h = hero.firstElementChild.clientHeight, small = w < 820;
    const t = far(hero), g = ease(clamp(t / 0.72)), mix = (a, b) => a + (b - a) * g;
    const pw = small ? Math.min(220, h * 0.29) : Math.min(300, h * 0.39), ph = pw * 2.06;
    const tw = Math.min(w * (small ? 0.94 : 0.84), h * 1.3, 1280), th = tw * 0.5625;
    const width = mix(pw, tw), height = mix(ph, th);
    const x = mix(w * (small ? 0.5 : 0.75), w / 2), y = mix(small ? h * 0.62 + ph / 2 : h * 0.53, h * 0.46);
    screen.style.width = `${width}px`; screen.style.height = `${height}px`;
    screen.style.borderRadius = `${mix(pw * 0.15, 16)}px`;
    screen.style.transform = `translate(${x - width / 2}px, ${y - height / 2}px) rotate(${mix(7, 0)}deg)`;
    hero.style.setProperty("--t", t.toFixed(4));
    say.classList.toggle("gone", t > 0.33);
    pick.style.opacity = clamp(1 - t * 4);
    const end = ease(clamp((t - 0.66) / 0.2));
    const mw = small ? 74 : 128;
    mini.style.width = `${mw}px`; mini.style.height = `${mw * 2.06}px`; mini.style.borderRadius = `${mw * 0.19}px`;
    mini.style.opacity = end;
    mini.style.transform = `translate(${w / 2 + tw / 2 - mw * (small ? 1.1 : 0.72)}px, ${h * 0.46 + th / 2 - mw * 1.25 + (1 - end) * 120}px) rotate(6deg)`;
    done.style.opacity = end;
    const n = Math.min(4, 1 + Math.floor(far(crowd) * 4.4));
    if (n !== before) {
      before = n; set.dataset.n = n;
      words.forEach((s, i) => { s.style.opacity = i < n ? 1 : 0.16; s.style.color = i === n - 1 ? "#fff" : "#a39d96"; });
      lights.forEach((l, i) => { l.style.opacity = i < n ? 1 : 0; });
    }
  };
  const later = () => { if (!waiting) { waiting = true; requestAnimationFrame(draw); } };
  addEventListener("scroll", later, { passive: true }); addEventListener("resize", later);
  draw();
}
