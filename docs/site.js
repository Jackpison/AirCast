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
  const first = document.getElementById("main-download"), phone = document.querySelector('.big [data-file="Android.apk"]');
  first.dataset.file = "Android.apk"; first.href = phone.href; first.querySelector("span").textContent = "Download for Android";
  first.nextElementSibling.textContent = "TVs and computers";
}

const root = document.documentElement, menu = document.getElementById("menu"), menuButton = document.getElementById("menu-button");
document.getElementById("theme").addEventListener("click", () => {
  root.dataset.theme = root.dataset.theme === "light" ? "dark" : "light";
  try { localStorage.setItem("theme", root.dataset.theme); } catch (e) { /* private window: the choice lasts for this visit */ }
});
const openMenu = (open) => { menu.classList.toggle("open", open); menuButton.setAttribute("aria-expanded", open); };
menuButton.addEventListener("click", () => openMenu(!menu.classList.contains("open")));
menu.addEventListener("click", () => openMenu(false));
document.addEventListener("keydown", (e) => { if (e.key === "Escape") openMenu(false); });

// The phone at the top: what it shows, the TV shows.
const demo = document.getElementById("demo"), picks = [...demo.querySelectorAll("[data-pick]")], turn = document.getElementById("turn");
const show = (scene) => { demo.dataset.scene = scene; picks.forEach((b) => b.setAttribute("aria-pressed", b.dataset.pick === scene)); };
picks.forEach((b) => b.addEventListener("click", () => show(b.dataset.pick)));
turn.addEventListener("click", () => {
  const wide = demo.classList.toggle("wide");
  turn.querySelector("span").textContent = wide ? "Turn it back" : "Turn the phone";
});
