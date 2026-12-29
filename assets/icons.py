#!/usr/bin/env python3
"""Makes the desktop app's icons (PNG, ICO, ICNS) and the pictures of the Windows installer from docs/mark.svg. Needs Node with Playwright, and Pillow."""
import base64, io, pathlib, struct, subprocess, tempfile
from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "desktop/icons"
mark = (ROOT / "docs/mark.svg").read_text()


def render(size, margin):
    page = (f'<style>svg{{width:100%;display:block}}</style><body style="margin:0;background:transparent"><div style="box-sizing:border-box;margin:{size * margin}px;width:{size * (1 - 2 * margin)}px;'
            f'height:{size * (1 - 2 * margin)}px;border-radius:{size * .2}px;background:radial-gradient(70% 70% at 50% 50%,#453509,#1a160c 65%,#0c0c0c);padding:{size * .145}px {size * .135}px">{mark}</div></body>')
    with tempfile.TemporaryDirectory() as d:
        script = (f"const {{chromium}}=require('playwright');(async()=>{{const b=await chromium.launch();const p=await b.newPage({{viewport:{{width:{size},height:{size}}}}});"
                  f"await p.setContent({page!r});await p.screenshot({{path:'{d}/i.png',omitBackground:true}});await b.close()}})()")
        subprocess.run(["node", "-e", script], check=True)
        return Image.open(f"{d}/i.png").convert("RGBA").copy()


def png(image, size):
    b = io.BytesIO()
    image.resize((size, size), Image.LANCZOS).save(b, "PNG", optimize=True)
    return b.getvalue()


OUT.mkdir(exist_ok=True)
full, inset = render(1024, 0), render(1024, .098)  # macOS icons keep a margin
(OUT / "aircast.png").write_bytes(png(full, 512))
(ROOT / "desktop/src/main/resources/icon.png").write_bytes(png(full, 128))
full.resize((256, 256), Image.LANCZOS).save(OUT / "aircast.ico", sizes=[(n, n) for n in (16, 24, 32, 48, 64, 128, 256)])
parts = b"".join(kind + struct.pack(">I", len(data) + 8) + data for kind, data in
                 [(k, png(inset, n)) for k, n in ((b"ic11", 32), (b"ic12", 64), (b"ic07", 128), (b"ic08", 256), (b"ic09", 512), (b"ic10", 1024))])
(OUT / "aircast.icns").write_bytes(b"icns" + struct.pack(">I", len(parts) + 8) + parts)

# --- The Windows installer: a panel on its first and last page, and the logo in the corner of the others, in the sizes
# Inno Setup 6.7 wants from 100 % to 250 % display scaling. Dark in light and dark Windows alike.
WIZARD = ROOT / "desktop/windows/wizard"
WIZARD.mkdir(exist_ok=True)

heading = base64.b64encode((ROOT / "app/src/main/assets/fonts/bricolage-bold.ttf").read_bytes()).decode()


def panel(w, h):
    page = (f'<body style="margin:0;width:{w}px;height:{h}px;background:radial-gradient({w * .9}px {w * .9}px at 50% 38%,#3a2c08,#17130a 60%,#0a0a0a);position:relative;text-align:center">'
            f'<style>@font-face{{font-family:Heading;src:url(data:font/ttf;base64,{heading})}}</style>'
            f'<div style="position:absolute;left:{w * .355}px;top:{h * .31}px;width:{w * .29}px">{mark.replace("<svg", '<svg style="width:100%;display:block"', 1)}</div>'
            f'<div style="position:absolute;top:{h * .47}px;width:100%;font:700 {w * .215}px/1 Heading;letter-spacing:-.02em;color:#fff">AirCast</div>'
            f'<div style="position:absolute;left:42%;top:{h * .87}px;width:16%;height:{max(2, w // 120)}px;border-radius:9px;background:#f5b70a"></div></body>')
    with tempfile.TemporaryDirectory() as d:
        script = (f"const {{chromium}}=require('playwright');(async()=>{{const b=await chromium.launch();const p=await b.newPage({{viewport:{{width:{w},height:{h}}}}});"
                  f"await p.setContent({page!r});await p.evaluate(()=>document.fonts.ready);await p.screenshot({{path:'{d}/i.png'}});await b.close()}})()")
        subprocess.run(["node", "-e", script], check=True)
        return Image.open(f"{d}/i.png").convert("RGB").copy()


for w, h in ((202, 386), (269, 515), (336, 643), (403, 772), (430, 824), (498, 953), (534, 1022)):
    panel(w, h).save(WIZARD / f"wizard-{w}.png", optimize=True)
for n in (58, 77, 97, 116, 124, 143, 159):
    (WIZARD / f"small-{n}.png").write_bytes(png(full, n))
