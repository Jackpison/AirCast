// Draws docs/img/banner.png, the picture in the README and in shared links, from the website's own first screen.
const { chromium } = require("playwright"), path = require("path"), docs = path.join(__dirname, "../docs");
(async () => {
  const browser = await chromium.launch(), page = await browser.newPage({ viewport: { width: 1280, height: 640 }, deviceScaleFactor: 2, reducedMotion: "reduce" });
  await page.goto("file://" + path.join(docs, "index.html"));
  await page.addStyleTag({ content: `
    header, .hero ~ section, footer, .actions, .strip, .try { display: none !important; }
    .hero { padding: 0; height: 640px; display: grid; align-items: center; }
    .hero .wrap { width: 1280px; max-width: none; padding: 0 52px 0 64px; gap: 36px; grid-template-columns: 462px 1fr; }
    .hero .brand { font-size: 34px; margin-bottom: 40px; } .hero .brand img { width: 44px; height: 42px; margin-right: 14px; }
    h1 { font-size: 78px; } .lead { font-size: 21px; max-width: 30ch; margin: 24px 0 0; } .fine { font-size: 17px; margin-top: 26px; }
    .demo { padding-bottom: 60px; zoom: 1.04; }` });
  await page.evaluate(() => {
    document.querySelector(".pitch").prepend(document.querySelector("header .brand"));
    document.querySelector(".lead").textContent = "Free screen mirroring for Fire TV, Android TV, Windows, Mac, Linux and Raspberry Pi.";
    document.querySelector(".fine").textContent = "Open source. No account, no ads.";
    document.getElementById("demo").classList.add("wide");
  });
  await page.waitForTimeout(300);
  await page.screenshot({ path: path.join(docs, "img/banner.png") });
  await browser.close();
})();
