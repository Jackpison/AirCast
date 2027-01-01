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

// The waves move while they can be seen, and the upper floor lifts off as the house scrolls away.
if (!matchMedia("(prefers-reduced-motion: reduce)").matches) {
  const hero = document.getElementById("hero");
  if (window.IntersectionObserver) {
    const watch = new IntersectionObserver((seen) => seen.forEach(({ target, isIntersecting }) => {
      if (!isIntersecting) return target.pause();
      const playing = target.play();
      if (playing) playing.catch(() => {});
    }));
    document.querySelectorAll("video").forEach((v) => watch.observe(v));
  }
  let waiting = false;
  addEventListener("scroll", () => {
    if (waiting) return;
    waiting = true;
    requestAnimationFrame(() => {
      waiting = false;
      hero.style.setProperty("--open", Math.max(0, Math.min(1, scrollY / hero.offsetHeight)).toFixed(3));
    });
  }, { passive: true });
}
