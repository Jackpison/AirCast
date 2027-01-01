// Draws the house at the top of the website and puts it into docs/index.html, between the "house" comments.
// x runs to the lower right, y to the lower left and z up, all in steps of about half a metre.
const fs = require("fs");
const path = require("path");
const U = 50;
const X = (x, y) => (x - y) * 0.866 * U;
const Y = (x, y, z) => (x + y) * 0.5 * U - z * U;
const n = (v) => +v.toFixed(1);
const at = (x, y, z) => `${n(X(x, y))} ${n(Y(x, y, z))}`;
const face = (points, fill, more = "") => `<path d="M${points.map((p) => at(...p)).join("L")}Z" fill="${fill}"${more && " " + more}/>`;
const floor = (x, y, z, w, d, fill, more) => face([[x, y, z], [x + w, y, z], [x + w, y + d, z], [x, y + d, z]], fill, more);
const back = (x, y, z, w, h, fill, more) => face([[x, y, z], [x + w, y, z], [x + w, y, z + h], [x, y, z + h]], fill, more); // faces the lower left
const side = (x, y, z, d, h, fill, more) => face([[x, y, z], [x, y + d, z], [x, y + d, z + h], [x, y, z + h]], fill, more); // faces the lower right
const box = (x, y, z, w, d, h, [top, left, right]) => floor(x, y, z + h, w, d, top) + back(x, y + d, z, w, h, left) + side(x + w, y, z, d, h, right);
const line = (a, b, color, width = 1) => `<path d="M${at(...a)}L${at(...b)}" stroke="${color}" stroke-width="${width}"/>`;

const WOOD = ["#6b5744", "#4d3e31", "#3a2f25"], DARK = ["#4a4641", "#35322e", "#282522"], CLOTH = ["#8d867b", "#6f695f", "#565149"];
const WHITE = ["#f4f0e7", "#d5cfc2", "#b1aa9b"], GOLD = ["#ffcf57", "#f5b70a", "#c28a06"], GREEN = ["#6f8f66", "#54714d", "#3f573a"];

/** A picture on a wall that faces the lower left. */
const picture = (name, x, y, z, w, h) =>
  `<image href="img/house-${name}.webp" width="1" height="1" preserveAspectRatio="none" transform="matrix(${n(w * 0.866 * U)} ${n(w * 0.5 * U)} 0 ${n(h * U)} ${n(X(x, y))} ${n(Y(x, y, z + h))})"/>`;
const tv = (name, x, y, z, w) => {
  const h = w * 0.5625, b = 0.07;
  return `<ellipse class="halo" cx="${n(X(x + w / 2, y))}" cy="${n(Y(x + w / 2, y, z + h / 2))}" rx="${n(w * U * 0.75)}" ry="${n(w * U * 0.6)}" fill="url(#glow)"/>` +
    back(x - b, y + 0.06, z - b, w + 2 * b, h + 2 * b, "#060606", 'stroke="#77706a" stroke-width="1"') + picture(name, x, y + 0.08, z, w, h);
};
const light = (x, y, z, w, d) => face([[x, y, z], [x + w, y, z], [x + w + 0.7, y + d, z], [x - 0.7, y + d, z]], "url(#pool)", 'class="pool"');
const phone = (name, x, y, z) => back(x - 0.05, y, z - 0.05, 0.56, 1.02, "#060606", 'stroke="#a59e93" stroke-width="1"') +
  `<svg x="0" y="0" overflow="visible">${picture(name, x, y + 0.01, z, 0.46, 0.92)}</svg>`;
/** Waves of dots from a device to its TV. */
const sends = (from, to, lift) => {
  const [a, b] = [from, to].map((p) => [X(p[0], p[1]), Y(...p)]);
  return `<path class="sends" d="M${n(a[0])} ${n(a[1])}Q${n((a[0] + b[0]) / 2)} ${n(Math.min(a[1], b[1]) - lift)} ${n(b[0])} ${n(b[1])}" fill="none" stroke="#fbbf24" stroke-width="5" stroke-linecap="round" stroke-dasharray="0 15"/>`;
};
const spot = (x, y, z, body) => `<g transform="translate(${at(x, y, z)})">${body}</g>`;

/** Somebody who sits with their back to us. */
const fromBehind = (x, y, z, hair, shirt, more = "") => spot(x, y, z,
  `<path d="M-25 34V-14Q-25 -38 0 -38T25 -14V34Z" fill="${shirt}"/><path d="M-6 -46H6V-34H-6Z" fill="#c9946c"/>${more}<path d="M-19 -56Q-20 -78 0 -79T19 -56Q18 -40 0 -40T-19 -56Z" fill="${hair}"/>`);

const room = (x, y, z, w, d, h, boards, wallBack, wallSide) => {
  let s = floor(x, y, z, w, d, boards);
  for (let i = 1; i < d / 0.5; i++) s += line([x, y + i * 0.5, z], [x + w, y + i * 0.5, z], "#00000030");
  s += back(x, y, z, w, h, wallBack) + side(x, y, z, d, h, wallSide);
  s += back(x, y + 0.03, z, w, 0.16, "#00000038") + side(x + 0.03, y, z, d, 0.16, "#00000038");
  // The cut edges of the walls
  return s + floor(x - 0.22, y - 0.22, z + h, w + 0.22, 0.22, "#8b847a") + floor(x - 0.22, y - 0.22, z + h, 0.22, d + 0.22, "#8b847a");
};
const plant = (x, y, z, s = 1) => box(x, y, z, 0.6 * s, 0.6 * s, 0.6 * s, WHITE) + spot(x + 0.3 * s, y + 0.3 * s, z + 0.6 * s,
  [[-38, -24], [-22, -58], [10, -74], [28, -52], [40, -18], [-8, -40], [16, -36]].map(([a, b], i) => `<path d="M0 0Q${n((a * 0.2 - 9) * s)} ${n(b * 0.8 * s)} ${n(a * s)} ${n(b * s)}Q${n((a * 0.95 + 7) * s)} ${n(b * 0.3 * s)} 0 0Z" fill="${GREEN[i % 3]}"/>`).join(""));
const window_ = (x, y, z, d, h) => side(x + 0.02, y - 0.1, z - 0.1, d + 0.2, h + 0.2, "#8b847a") + side(x + 0.03, y, z, d, h, "#101319") +
  spot(x, y + d * 0.35, z + h * 0.66, '<ellipse rx="9" ry="11" fill="#f4f0e7"/>') + line([x + 0.04, y + d / 2, z], [x + 0.04, y + d / 2, z + h], "#8b847a", 3) + line([x + 0.04, y, z + h / 2], [x + 0.04, y + d, z + h / 2], "#8b847a", 3);

const ground = box(-0.6, -5.6, -0.5, 13, 13, 0.5, ["#1f1d1a", "#151412", "#100f0e"]) + floor(10.4, -3.1, 0.01, 1.9, 1.1, "#35322e");

const living = room(0, 0, 0, 10, 7, 4, "#5d4c3c", "#3b3732", "#2d2a26") +
  window_(0, 4.5, 1.5, 1.9, 1.7) +
  // Shelf
  box(0.02, 0.5, 0, 0.6, 2, 3, WOOD) + [0.25, 1.15, 2.05].map((z) => side(0.63, 0.62, z, 1.76, 0.76, "#1f1913") +
    [0.16, 0.2, 0.13, 0.2, 0.16, 0.14].map((w, i) => side(0.64, 0.7 + i * 0.21 + (z > 2 ? 0.3 : 0), z, w, 0.44 + ((i * 7 + z * 10) % 3) * 0.09, ["#d5cfc2", "#8d867b", "#f5b70a", "#54714d", "#b1aa9b", "#6f695f"][(i + Math.round(z * 3)) % 6])).join("")).join("") +
  box(3, 0.05, 0, 4.9, 0.75, 0.55, WOOD) + tv("lake", 3.25, 0, 0.95, 4.4) +
  light(3.2, 0.85, 0.01, 4.5, 3) +
  floor(2.5, 2, 0.02, 5.7, 4, "#a39b8d", 'opacity=".34"') + floor(2.7, 2.2, 0.02, 5.3, 3.6, "none", 'stroke="#f4f0e7" stroke-opacity=".35" stroke-width="2"') +
  plant(8.9, 0.35, 0, 1.15) +
  // Grandma in the armchair, and the cat
  box(0.25, 3.1, 0, 0.45, 1.7, 1.75, GOLD) + box(0.7, 3.1, 0, 1.25, 1.7, 0.65, GOLD) + box(0.7, 3.1, 0, 1.25, 0.3, 1.05, GOLD) +
  spot(1.1, 3.95, 0.8, '<path d="M-22 14V-22Q-22 -44 0 -44T22 -22V14Z" fill="#8d867b"/><path d="M4 4Q34 4 40 22L44 52H28L24 30L-10 26Z" fill="#4a4641"/><path d="M26 52H48Q50 60 44 60H26Z" fill="#f4f0e7"/><path d="M-5 -52H7V-40H-5Z" fill="#d9a983"/><circle cy="-64" r="18" fill="#e7bd9a"/><path d="M-19 -58Q-26 -86 0 -87Q20 -86 17 -69Q4 -68 -4 -76Q-6 -60 -12 -54Q-17 -50 -19 -58Z" fill="#e9e4d6"/><circle cx="-13" cy="-86" r="9" fill="#e9e4d6"/><g fill="none" stroke="#2d2a26" stroke-width="1.8"><circle cx="3" cy="-64" r="4.4"/><circle cx="13" cy="-62" r="4.4"/></g><path d="M2 -53Q7 -49 12 -53" fill="none" stroke="#7d4a36" stroke-width="2" stroke-linecap="round"/>') +
  box(0.7, 4.5, 0, 1.25, 0.3, 1.05, GOLD) +
  box(4.4, 2.5, 0.28, 2, 1, 0.14, WOOD) + [[4.45, 3.3], [6.2, 3.3], [6.2, 2.55]].map(([x, y]) => box(x, y, 0, 0.14, 0.14, 0.28, WOOD)).join("") + box(4.4, 2.5, 0.28, 2, 1, 0.14, WOOD) + spot(5, 3, 0.44, '<ellipse rx="17" ry="9" fill="#f4f0e7"/><path d="M-17 -1Q-12 -17 0 -18T17 -1Z" fill="#ffcf57"/>') +
  spot(3.5, 2.75, 0.02, '<path d="M-20 2Q-24 -16 -6 -18Q12 -20 16 -2Q16 6 -2 6T-20 2Z" fill="#1b1917"/><path d="M8 -12L9 -27L16 -21L23 -27L25 -12Q25 -3 16 -3T8 -12Z" fill="#1b1917"/><path d="M-18 2Q-36 0 -34 -14" fill="none" stroke="#1b1917" stroke-width="5" stroke-linecap="round"/>') +
  // The sofa, seen from behind
  box(3.9, 4.5, 0, 5, 1.3, 0.6, CLOTH) + box(3.9, 4.5, 0, 0.45, 1.3, 1, CLOTH) +
  fromBehind(5.2, 5.2, 0.95, "#2b1d15", "#f4f0e7") + phone("lake", 5.75, 5.25, 1.5) + spot(5.95, 5.3, 1.4, '<circle r="8" fill="#b97f58"/><path d="M-28 22Q-14 20 -2 4" fill="none" stroke="#f4f0e7" stroke-width="13" stroke-linecap="round"/><circle r="8" fill="#b97f58"/>') +
  fromBehind(7.7, 5.2, 0.75, "#8a5a2b", "#54714d", '<path d="M-20 -58Q-24 -30 -12 -24H12Q24 -30 20 -58Z" fill="#8a5a2b"/>') +
  box(3.9, 5.8, 0, 5, 0.4, 1.15, CLOTH) + box(8.5, 4.5, 0, 0.45, 1.7, 1, CLOTH) +
  sends([6, 5.25, 2.5], [5.9, 0, 2.2], 30);

// The outer wall under the upper floor
const outside = side(10, -5, 0, 5, 4, "#25221f") + [1, 2, 3].map((z) => line([10, -5, z], [10, 0, z], "#00000030")).join("") +
  side(10.02, -3.2, 0, 1.3, 2.7, "#8b847a") + side(10.03, -3.08, 0, 1.06, 2.58, "#f5b70a") + side(10.04, -2.3, 1.2, 0.1, 0.2, "#1a1405") +
  side(10.02, -1.5, 1.2, 1.1, 1.3, "#8b847a") + side(10.03, -1.4, 1.3, 0.9, 1.1, "#ffe2a0") + line([10.04, -0.95, 1.3], [10.04, -0.95, 2.4], "#8b847a", 3) +
  spot(11.2, -4.3, 0, '<ellipse cy="-20" rx="36" ry="30" fill="#3f573a"/><ellipse cx="-10" cy="-30" rx="22" ry="17" fill="#54714d"/>') +
  spot(11.2, -0.9, 0, '<ellipse cy="-15" rx="27" ry="22" fill="#3f573a"/><ellipse cx="-7" cy="-22" rx="16" ry="12" fill="#54714d"/>');

const Z = 4.4;
const upstairs = box(-0.22, -5.22, Z - 0.4, 10.22, 5.22, 0.4, ["#8b847a", "#77706a", "#5d5751"]) +
  room(0, -5, Z, 10, 5, 3.2, "#54463a", "#37332f", "#2a2724") +
  window_(0, -3.9, Z + 1.3, 1.5, 1.3) +
  // Bed
  light(1.5, -4.9, Z + 0.01, 2.6, 2) + tv("aurora", 1.5, -5, Z + 1.05, 2.75) +
  box(0.05, -2.7, Z, 0.25, 2.3, 1.5, WOOD) + box(0.3, -2.6, Z, 3.6, 2.1, 0.35, WOOD) + box(0.32, -2.55, Z + 0.35, 3.5, 2, 0.32, WHITE) +
  box(0.35, -2.2, Z + 0.67, 0.6, 1.3, 0.28, WHITE) +
  spot(0.95, -1.5, Z + 0.85, '<path d="M-20 16V-16Q-20 -36 0 -36T20 -16V16Z" fill="#d5cfc2"/><path d="M-5 -44H6V-32H-5Z" fill="#7d4f35"/><circle cy="-55" r="17" fill="#8f5d3f"/><path d="M-18 -50Q-24 -75 1 -75Q21 -74 17 -58Q8 -64 -3 -64Q-7 -50 -14 -46Z" fill="#1b1917"/><path d="M4 -46Q9 -43 13 -47" fill="none" stroke="#4d2b1c" stroke-width="2" stroke-linecap="round"/><path d="M8 -12Q24 -2 38 -14" fill="none" stroke="#d5cfc2" stroke-width="12" stroke-linecap="round"/><circle cx="39" cy="-15" r="7" fill="#8f5d3f"/>') +
  phone("aurora", 1.75, -1.5, Z + 1.2) +
  box(1.55, -2.6, Z + 0.62, 2.35, 2.12, 0.2, ["#77706a", "#5d5751", "#4a4641"]) +
  sends([2, -1.5, Z + 2.2], [2.9, -5, Z + 1.9], 22) +
  // Low wall between the rooms
  box(4.75, -5, Z, 0.2, 5, 0.9, ["#8b847a", "#4a4641", "#37332f"]) +
  // Desk, laptop and a chair
  light(6.2, -4.9, Z + 0.01, 2.6, 2.4) + tv("race", 6.15, -5, Z + 1.5, 2.9) +
  plant(9.1, -4.8, Z, 0.9) +
  box(6, -3.9, Z + 1, 3.2, 1.25, 0.12, WOOD) + [[6.05, -2.8], [9, -2.8], [9, -3.85]].map(([x, y]) => box(x, y, Z, 0.14, 0.14, 1, WOOD)).join("") + box(6, -3.9, Z + 1, 3.2, 1.25, 0.12, WOOD) +
  box(6.5, -3.5, Z + 1.12, 1.25, 0.75, 0.05, DARK) + back(6.5, -3.5, Z + 1.15, 1.25, 0.8, "#060606", 'stroke="#a59e93"') + picture("race", 6.55, -3.48, Z + 1.2, 1.15, 0.7) +
  box(8.3, -3.4, Z + 1.12, 0.25, 0.25, 0.28, GOLD) +
  box(7.15, -1.9, Z + 0.5, 1, 0.9, 0.16, DARK) + box(7.55, -1.5, Z, 0.16, 0.16, 0.5, DARK) +
  fromBehind(7.65, -1.5, Z + 0.95, "#1b1917", "#b1aa9b", '<path d="M-22 -58Q-22 -84 0 -84T22 -58" fill="none" stroke="#f5b70a" stroke-width="5"/>') +
  box(7.15, -1.1, Z + 0.66, 1, 0.14, 0.95, DARK) +
  sends([7.1, -3.45, Z + 2], [7.6, -5, Z + 2.6], 30);

const svg = `<svg class="house" viewBox="-355 -540 1140 1060" role="img" aria-label="A house cut open. In the living room, a phone is on the big TV. In the bedroom, another phone is on the TV. At a desk, a laptop is on the TV above it.">
<defs><radialGradient id="glow"><stop stop-color="#ffe2a0" stop-opacity=".34"/><stop offset="1" stop-color="#ffe2a0" stop-opacity="0"/></radialGradient><linearGradient id="pool" x1="1" y1="0" x2="0" y2="1"><stop stop-color="#ffe2a0" stop-opacity=".5"/><stop offset="1" stop-color="#ffe2a0" stop-opacity="0"/></linearGradient></defs>
<g id="ground">${ground}</g><g id="living">${living}</g><g id="outside">${outside}</g><g id="upstairs">${upstairs}</g></svg>`;

const page = path.join(__dirname, "../docs/index.html");
const html = fs.readFileSync(page, "utf8");
if (process.argv[2]) fs.writeFileSync(process.argv[2], `<body style="margin:0;background:#0a0a0a"><base href="file://${path.join(__dirname, "../docs")}/">${svg}`);
if (html.includes("<!-- house -->")) fs.writeFileSync(page, html.replace(/<!-- house -->[\s\S]*<!-- \/house -->/, () => `<!-- house -->${svg}<!-- /house -->`));
console.log(svg.length);
