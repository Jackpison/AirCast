// Draws the README's two pictures from the website: the living room (also shown in shared links) and the evening guide.
const { chromium } = require("playwright"), path = require("path"), docs = path.join(__dirname, "../docs");
(async () => {
  const browser = await chromium.launch();
  const open = async (height, css) => {
    const page = await browser.newPage({ viewport: { width: 1280, height }, deviceScaleFactor: 2 });
    await page.goto("file://" + path.join(docs, "index.html"));
    await page.addStyleTag({ content: css });
    await page.evaluate(() => { const v = document.querySelector("video"); v.removeAttribute("autoplay"); v.load(); });
    await page.waitForTimeout(400);
    return page;
  };
  const room = await open(640, "nav, .actions { display: none !important; } .room { --w: 780px; min-height: 0; height: 640px; } .tv { top: 48px; } .words { top: 282px; } .words p { font-size: 21px; } .sofa { height: 33%; bottom: -14px; }");
  await room.screenshot({ path: path.join(docs, "img/banner.jpg"), type: "jpeg", quality: 88 });
  const guide = await open(900, ".evening { margin: 0 !important; padding: 48px 24px 24px !important; } .evening h2, .evening .sub { display: none; } .guide { margin: 0; }");
  await guide.locator(".evening").screenshot({ path: path.join(docs, "img/guide.png") });
  await browser.close();
})();
