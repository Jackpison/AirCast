// Draws the README's pictures from the website: the house (also shown in shared links), its three rooms, and four
// people on one TV. Run house.js first if the house has changed.
const path = require("path");
const { chromium } = require("playwright");
const docs = path.join(__dirname, "..", "docs");

(async () => {
  const browser = await chromium.launch();
  const open = async (width, height, css) => {
    const page = await browser.newPage({ viewport: { width, height }, deviceScaleFactor: 2 });
    await page.route("https://**", (route) => route.abort());
    await page.route("**/site.js", (route) => route.abort());
    await page.emulateMedia({ reducedMotion: "reduce" });
    await page.goto("file://" + path.join(docs, "index.html"));
    await page.addStyleTag({ content: css });
    await page.evaluate(() => Promise.all([document.fonts.ready, ...[...document.images].map((i) => { i.loading = "eager"; return i.decode().catch(() => {}); })]));
    await page.waitForTimeout(500);
    return page;
  };
  const save = (name) => ({ path: path.join(docs, "img", name), type: "jpeg", quality: 88 });
  const tasks = [
    open(1280, 640, `.top { padding: 32px 52px; } nav, .actions { display: none !important; }
      .hero { max-width: none; height: 640px; min-height: 0; padding: 0; display: block; } .wave { opacity: .5; }
      .say { position: absolute; left: 52px; top: 180px; margin: 0; } .say h1 { font-size: 88px; } .say p { font-size: 20px; }
      .house { position: absolute; left: 556px; top: -14px; width: 712px; margin: 0; }`).then((p) => p.screenshot(save("banner.jpg"))),
    open(1280, 900, `.cards svg { height: 300px; } .cards article { border-radius: 0; }`).then(async (p) => {
      const rooms = await p.locator(".cards svg").all();
      for (const [i, name] of ["iphone", "android", "laptop"].entries()) await rooms[i].screenshot(save(`room-${name}.jpg`));
    }),
    open(1280, 700, `body > * { display: none !important; } body { background: #0a0a0a; } body > .four-up { display: grid !important; grid-template: 1fr 1fr / 1fr 1fr; gap: 6px; position: absolute; left: 110px; top: 50px; width: 1060px; height: 600px; padding: 10px; background: #050505; border-radius: 18px; box-shadow: 0 0 0 2px #4b453b, 0 0 130px rgba(255, 226, 160, .16); }
      .four-up div { position: relative; overflow: hidden; border-radius: 6px; } .four-up img { width: 100%; height: 100%; object-fit: cover; } .four-up span { position: absolute; left: 16px; bottom: 14px; padding: 6px 14px; border-radius: 99px; background: rgba(10, 9, 8, .78); font-weight: 600; font-size: 16px; }`).then(async (p) => {
      await p.evaluate(() => {
        const box = document.createElement("div");
        box.className = "four-up";
        box.innerHTML = [["lake", "Sam's iPhone"], ["race", "Maya's Android"], ["beach", "The laptop"], ["aurora", "Grandma's tablet"]]
          .map(([image, who]) => `<div><img src="img/house-${image}.webp"><span>${who}</span></div>`).join("");
        document.body.append(box);
        return Promise.all([...box.querySelectorAll("img")].map((i) => i.decode()));
      });
      await p.screenshot(save("four.jpg"));
    }),
  ];
  await Promise.all(tasks);
  await browser.close();
})();
