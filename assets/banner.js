// Draws the README's two pictures from the website: the phone and the TV (also shown in shared links), and four people
// on one TV. The pictures on the screens come from assets/scenes.js.
const path = require("path");
const { chromium } = require("playwright");
const docs = path.join(__dirname, "..", "docs");

(async () => {
  const browser = await chromium.launch();
  const open = async (height, css) => {
    const page = await browser.newPage({ viewport: { width: 1280, height }, deviceScaleFactor: 2 });
    await page.route("https://**", (route) => route.abort());
    await page.route("**/site.js", (route) => route.abort());
    await page.goto("file://" + path.join(docs, "index.html"));
    await page.evaluate(() => { document.documentElement.className = ""; document.querySelectorAll("img").forEach((i) => { i.loading = "eager"; }); });
    await page.addStyleTag({ content: css });
    await page.evaluate(() => Promise.all([document.fonts.ready, ...[...document.images].map((i) => i.decode().catch(() => {}))]));
    return page;
  };
  const top = await open(640, `.top { padding: 34px 56px; } nav, .actions, .hero .done { display: none !important; }
    .hero .stage { height: 640px; min-height: 0; padding: 0; } .light { opacity: .95; left: 10%; }
    .say { position: absolute; left: 56px; top: 176px; width: 440px; } .say h1 { font-size: 78px; } .say p { font-size: 19px; }
    .screen { position: absolute; left: 500px; top: 84px; width: 840px; height: 472px; margin: 0; }
    .mini { display: block; position: absolute; left: 470px; top: 300px; width: 142px; height: 292px; border-width: 5px; border-radius: 27px; transform: rotate(-6deg); }`);
  await top.screenshot({ path: path.join(docs, "img/banner.jpg"), type: "jpeg", quality: 88 });
  const four = await open(900, `.crowd .stage { padding: 54px 24px 46px; } .crowd .done { display: none; } .set { width: 1000px; } .light.four { opacity: .9; }`);
  await four.locator(".crowd .stage").screenshot({ path: path.join(docs, "img/four.jpg"), type: "jpeg", quality: 86 });
  await browser.close();
})();
