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
  globe: '<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c5 5.5 5 12.5 0 18M12 3c-5 5.5-5 12.5 0 18"/>',
  steps: '<path d="M12 4v10M8 10.5l4 4 4-4M5 19.5h14"/>',
  help: '<circle cx="12" cy="12" r="9"/><path d="M9.5 9.5a2.5 2.5 0 1 1 3.5 2.3c-.7.3-1 .8-1 1.7M12 16.8v.1"/>',
  heart: '<path d="M12 20C5 15 3 11.5 3 8.5A4.5 4.5 0 0 1 12 7a4.5 4.5 0 0 1 9 1.5c0 3-2 6.5-9 11.5z"/>',
};
// name, icon, title, second line, width, height, style
const buttons = [
  ["tv", "tv", "Get it for TV", "Fire TV, Android TV, Google TV", 408, 92, "gold"],
  ["android", "phone", "Get it for Android", "To share your phone's screen", 408, 92, "gold"],
  ["windows", "windows", "Windows", "10 and 11", 160, 92, "tile"],
  ["mac", "laptop", "Mac", "Apple and Intel", 160, 92, "tile"],
  ["linux", "terminal", "Linux", "AppImage, .deb", 160, 92, "tile"],
  ["steam-deck", "deck", "Steam Deck", "AppImage", 160, 92, "tile"],
  ["raspberry-pi", "chip", "Raspberry Pi", "Pi 4 and 5", 160, 92, "tile"],
  ["website", "globe", "Website", "", 160, 46, "line"],
  ["install", "steps", "How to install", "", 160, 46, "line"],
  ["problem", "help", "Get help", "", 160, 46, "line"],
  ["sponsor", "heart", "Sponsor", "", 160, 46, "line"],
];
(async () => {
  const browser = await chromium.launch(), page = await browser.newPage({ deviceScaleFactor: 2 });
  await page.goto("file://" + path.join(docs, "index.html"));
  await page.evaluate(([list, icons]) => {
    document.body.innerHTML = `<style>
      html, body { background: transparent; }
      .b { display: flex; align-items: center; border-radius: 14px; font-family: var(--display); letter-spacing: -.02em; }
      .air { padding: 2px 0 4px; margin: 8px; } /* so that buttons do not touch on a phone */
      .b svg { flex: none; fill: none; stroke: currentColor; stroke-linecap: round; stroke-linejoin: round; }
      .b strong { display: block; font-weight: 650; line-height: 1.15; }
      .b small { display: block; font: 500 14px/1.3 system-ui, sans-serif; letter-spacing: 0; margin-top: 3px; }
      .gold { background: #f5b70a; color: #1a1405; padding: 0 26px; gap: 20px; } .gold svg { width: 40px; stroke-width: 1.5; } .gold strong { font-size: 27px; } .gold small { color: #4d3a05; font-size: 15px; }
      .tile { background: #171512; color: #fff; border: 1px solid #453b26; flex-direction: column; align-items: flex-start; justify-content: center; padding: 0 16px; position: relative; } .tile svg { position: absolute; right: 13px; top: 13px; width: 22px; stroke-width: 1.7; color: #fbbf24; } .tile strong { font-size: 20px; margin-top: 26px; } .tile small { color: #b8b2ab; font-size: 13px; margin-top: 1px; }
      .line { background: #171512; color: #fff; border: 1px solid #453b26; justify-content: center; gap: 9px; border-radius: 12px; } .line svg { width: 19px; stroke-width: 1.9; color: #fbbf24; } .line strong { font-size: 16px; }
    </style>` + list.map(([n, i, t, s, w, h, k]) => `<div class="air" id="${n}" style="width:${w}px"><div class="b ${k}" style="height:${h}px"><svg viewBox="0 0 24 24">${icons[i]}</svg><span><strong>${t}</strong>${s ? `<small>${s}</small>` : ""}</span></div></div>`).join("");
  }, [buttons, icons]);
  await page.waitForTimeout(300);
  for (const [name] of buttons) await page.locator("#" + name).screenshot({ path: path.join(docs, `img/button-${name}.png`), omitBackground: true });
  await browser.close();
})();
