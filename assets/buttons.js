// Draws the buttons of the README: docs/img/button-*.png. GitHub removes styles from a README, so they are pictures.
const { chromium } = require("playwright"), path = require("path"), docs = path.join(__dirname, "../docs");
const icons = {
  tv: '<rect x="2" y="4" width="20" height="13" rx="2"/><path d="M8 21h8"/>',
  phone: '<rect x="6.5" y="2" width="11" height="20" rx="2.5"/><path d="M10.5 18.8h3"/>',
  windows: '<path d="M3 5.5 10.5 4.4V11.5H3zM12.5 4.1 21 3v8.5h-8.5zM3 13h7.5v7.1L3 19zM12.5 13H21v8.5l-8.5-1.2z"/>',
  laptop: '<rect x="4" y="5" width="16" height="11" rx="1.5"/><path d="M1.5 19.5h21"/>',
  terminal: '<rect x="2.5" y="4" width="19" height="16" rx="2"/><path d="m6.5 9 3 3-3 3M12.5 15h5"/>',
  deck: '<rect x="1.5" y="6.5" width="21" height="11" rx="4"/><rect x="7" y="8.5" width="10" height="7" rx=".8"/><path d="M4.3 11v2M3.3 12h2M19.7 11v2"/>',
  chip: '<rect x="5" y="5" width="14" height="14" rx="2"/><rect x="9.5" y="9.5" width="5" height="5"/><path d="M9 2v3M15 2v3M9 19v3M15 19v3M2 9h3M2 15h3M19 9h3M19 15h3"/>',
};
// name, icon, label
const buttons = [
  ["tv", "tv", "Download for TV"], ["android", "phone", "Download for Android"],
  ["windows", "windows", "Windows"], ["mac", "laptop", "Mac"], ["linux", "terminal", "Linux"], ["steam-deck", "deck", "Steam Deck"], ["raspberry-pi", "chip", "Raspberry Pi"],
];
(async () => {
  const browser = await chromium.launch(), page = await browser.newPage({ deviceScaleFactor: 3 });
  await page.goto("file://" + path.join(docs, "index.html"));
  await page.evaluate(([list, icons]) => {
    document.body.innerHTML = `<style>
      html, body { background: transparent; }
      .air { display: table; padding: 4px; } /* the space between buttons */
      .b { display: flex; align-items: center; gap: 9px; height: 42px; padding: 0 17px 0 14px; border-radius: 9px; background: #1f1f1f; border: 1px solid #3b3b3b; color: #fff; font: 600 16px/1 system-ui, sans-serif; white-space: nowrap; }
      .b svg { width: 20px; fill: none; stroke: #fbbf24; stroke-width: 1.8; stroke-linecap: round; stroke-linejoin: round; }
      #tv .b, #android .b { background: #f5b70a; border-color: #f5b70a; color: #1a1405; } #tv svg, #android svg { stroke: #1a1405; }
    </style>` + list.map(([n, i, t]) => `<div class="air" id="${n}"><div class="b"><svg viewBox="0 0 24 24">${icons[i]}</svg>${t}</div></div>`).join("");
  }, [buttons, icons]);
  await page.waitForTimeout(300);
  for (const [name] of buttons) {
    const button = page.locator("#" + name);
    console.log(name, Math.round((await button.boundingBox()).width)); // the width for the README
    await button.screenshot({ path: path.join(docs, `img/button-${name}.png`), omitBackground: true });
  }
  await browser.close();
})();
