#!/usr/bin/env python3
"""Makes the desktop app's icons (PNG, ICO, ICNS) from docs/mark.svg. Needs Node with Playwright, and Pillow."""
import io, pathlib, struct, subprocess, tempfile
from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "desktop/icons"
mark = (ROOT / "docs/mark.svg").read_text().replace("><path", '><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#FFF0C2"/>'
    '<stop offset=".5" stop-color="#E2B64C"/><stop offset="1" stop-color="#A87A1C"/></linearGradient></defs><path', 1).replace('fill="#E2B64C"', 'fill="url(#g)"')


def render(size, margin):
    page = (f'<style>svg{{width:100%;display:block}}</style><body style="margin:0;background:transparent"><div style="box-sizing:border-box;margin:{size * margin}px;width:{size * (1 - 2 * margin)}px;'
            f'height:{size * (1 - 2 * margin)}px;border-radius:{size * .2}px;background:radial-gradient(120% 140% at 85% 0%,#4a3a17,#1f1b12 45%,#171717);padding:{size * .145}px {size * .135}px">{mark}</div></body>')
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
