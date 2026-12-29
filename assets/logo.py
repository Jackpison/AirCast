#!/usr/bin/env python3
"""AirCast's logo, a folded A: draws it once here and writes it everywhere it is used, for Android, Fire TV, computers, the
Windows installer, the browser page and the website. Needs Node with Playwright, and Pillow."""
import base64, io, pathlib, struct, subprocess, tempfile
from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"
OUT = ROOT / "desktop/icons"

# On a field of 100 by 100. The gold side comes out from behind the white one. (path, (colour, colour), gradient from x, y to x, y)
EDGE = 4.5  # rounds the corners
RIGHT = ("M56,15H59.5L88.5,85H68.5L46,32Z", ("#8A5600", "#F9BE1E"), (50, 42, 80, 62))
LEFT = ("M39.5,15H59L31,85H11.5Z", ("#FFFFFF", "#E9E4D6"), (40, 12, 20, 88))
# In a single colour a gap takes the place of the shadow.
RIGHT_FLAT = "M64.3,26.7L88.5,85H68.5L54.3,51.6Z"
GLOW = "radial-gradient(90% 90% at 50% 25%,#2b2411,#141210 60%,#0a0a0a)"
NAME = '<span style="color:#fff">Air</span><span style="color:#fbbf24">Cast</span>'
heading = base64.b64encode((ROOT / "app/src/main/assets/fonts/bricolage-bold.ttf").read_bytes()).decode()
FONT = f"<style>@font-face{{font-family:Heading;src:url(data:font/ttf;base64,{heading})}}</style>"


def svg(view, before=""):
    body = "".join(f'<linearGradient id="{n}" gradientUnits="userSpaceOnUse" x1="{g[0]}" y1="{g[1]}" x2="{g[2]}" y2="{g[3]}"><stop stop-color="{c[0]}"/><stop offset="1" stop-color="{c[1]}"/></linearGradient>'
                   f'<path d="{d}" fill="url(#{n})" stroke="url(#{n})" stroke-width="{EDGE}" stroke-linejoin="round"/>' for n, (d, c, g) in (("gold", RIGHT), ("white", LEFT)))
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{view}">{before}{body}</svg>'


def vector(*sides, size=24, view=100, scale=1.1, flat=False):
    """An Android drawable with the logo in its middle."""
    shapes = ""
    for d, c, g in sides:
        if flat:
            shapes += f'    <path android:fillColor="#FFFFFF" android:strokeColor="#FFFFFF" android:strokeWidth="{EDGE}" android:strokeLineJoin="round" android:pathData="{d}" />\n'
            continue
        shade = "".join(f'      <aapt:attr name="android:{a}"><gradient android:type="linear" android:startX="{g[0]}" android:startY="{g[1]}" android:endX="{g[2]}" android:endY="{g[3]}" '
                        f'android:startColor="{c[0]}" android:endColor="{c[1]}" /></aapt:attr>\n' for a in ("fillColor", "strokeColor"))
        shapes += f'    <path android:strokeWidth="{EDGE}" android:strokeLineJoin="round" android:pathData="{d}">\n{shade}    </path>\n'
    move = round(view / 2 - 50 * scale, 2)
    aapt = "" if flat else ' xmlns:aapt="http://schemas.android.com/aapt"'
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android"{aapt}\n    android:width="{size}dp" android:height="{size}dp" android:viewportWidth="{view}" android:viewportHeight="{view}">\n'
            f'  <group android:scaleX="{scale}" android:scaleY="{scale}" android:translateX="{move}" android:translateY="{move}">\n{shapes}  </group>\n</vector>\n')


def photo(page, w, h):
    with tempfile.TemporaryDirectory() as d:
        script = (f"const {{chromium}}=require('playwright');(async()=>{{const b=await chromium.launch();const p=await b.newPage({{viewport:{{width:{w},height:{h}}}}});"
                  f"await p.setContent({page!r});await p.evaluate(()=>document.fonts.ready);await p.screenshot({{path:'{d}/i.png',omitBackground:true}});await b.close()}})()")
        subprocess.run(["node", "-e", script], check=True)
        return Image.open(f"{d}/i.png").convert("RGBA").copy()


mark = svg("8 11 84 78")


def render(size, margin):
    side = size * (1 - 2 * margin)
    return photo(f'<style>svg{{width:100%;display:block}}</style><body style="margin:0"><div style="box-sizing:border-box;margin:{size * margin}px;width:{side}px;height:{side}px;'
                 f'border-radius:{side * .22}px;background:{GLOW};padding:{side * .17}px {side * .145}px">{mark}</div></body>', size, size)


def png(image, size):
    b = io.BytesIO()
    image.resize((size, size), Image.LANCZOS).save(b, "PNG", optimize=True)
    return b.getvalue()


# --- The website and the browser page. The tab's icon has its own dark ground, because a tab can be white.
ground = ('<radialGradient id="ground" cx=".5" cy=".25" r=".9"><stop stop-color="#2b2411"/><stop offset=".6" stop-color="#141210"/><stop offset="1" stop-color="#0a0a0a"/></radialGradient>'
          '<rect x="-14" y="-14" width="128" height="128" rx="28" fill="url(#ground)"/>')
for folder in ("docs", "core/src/main/resources/web"):
    (ROOT / folder / "mark.svg").write_text(mark + "\n")
    (ROOT / folder / "icon.svg").write_text(svg("-14 -14 128 128", ground) + "\n")

# --- Android
flat = [(RIGHT_FLAT, None, None), LEFT]
for name, text in {
    "ic_mark": vector(RIGHT, LEFT), "ic_mark_right": vector(RIGHT), "ic_mark_left": vector(LEFT),  # the two sides move on their own in the opening
    "ic_stat": vector(*flat, flat=True),
    "ic_launcher_fg": vector(RIGHT, LEFT, size=108, view=108, scale=.58), "ic_launcher_flat": vector(*flat, size=108, view=108, scale=.58, flat=True),
}.items():
    (RES / f"drawable/{name}.xml").write_text(text)

# The tile on Fire TV: always a square on a light grey that apps cannot change, so it is see-through and dark. As tall as the
# tile, with room above and below. The sides swap to black and a deeper gold, because white and pale gold vanish on grey.
dark = svg("8 11 84 78").replace("#FFFFFF", "#2A2721").replace("#E9E4D6", "#0E0D0B").replace("#8A5600", "#6E4300").replace("#F9BE1E", "#FFC21F")
# Behind them is Fire TV's own silver, not nothing: some Fire OS versions put a dark square behind see-through icons.
photo(f'{FONT}<style>svg{{width:100%;display:block}}div{{position:relative}}</style><body style="margin:0;width:512px;height:512px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:26px">'
      f'<div style="position:absolute;inset:0;background:#c8ccd2"></div>'
      f'<div style="width:222px">{dark}</div><div style="font:700 112px/1 Heading;letter-spacing:-.035em;color:#12110e">AirCast</div></body>', 512, 512).save(ROOT / "app/src/tv/res/drawable-nodpi/tile_fire.png", optimize=True)

# The banner on Android TV.
photo(f'{FONT}<style>svg{{width:100%;display:block}}</style><body style="margin:0;width:640px;height:360px;background:{GLOW};display:flex;align-items:center;justify-content:center;gap:26px">'
      f'<div style="width:150px">{mark}</div><div style="font:700 104px/1 Heading;letter-spacing:-.035em">{NAME}</div></body>', 640, 360).convert("RGB").save(ROOT / "app/src/tv/res/drawable-nodpi/tile.png", optimize=True)

# --- Computers
OUT.mkdir(exist_ok=True)
full, inset = render(1024, 0), render(1024, .098)  # macOS icons keep a margin
(OUT / "aircast.png").write_bytes(png(full, 512))
(RES / "mipmap-xxhdpi/ic_launcher.png").write_bytes(png(full, 144))  # Android 7
(ROOT / "desktop/src/main/resources/icon.png").write_bytes(png(full, 128))
full.resize((256, 256), Image.LANCZOS).save(OUT / "aircast.ico", sizes=[(n, n) for n in (16, 24, 32, 48, 64, 128, 256)])
parts = b"".join(kind + struct.pack(">I", len(data) + 8) + data for kind, data in
                 [(k, png(inset, n)) for k, n in ((b"ic11", 32), (b"ic12", 64), (b"ic07", 128), (b"ic08", 256), (b"ic09", 512), (b"ic10", 1024))])
(OUT / "aircast.icns").write_bytes(b"icns" + struct.pack(">I", len(parts) + 8) + parts)

# --- The Windows installer: a panel on its first and last page, and the logo in the corner of the others, in the sizes
# Inno Setup 6.7 wants from 100 % to 250 % display scaling. Dark in light and dark Windows alike.
WIZARD = ROOT / "desktop/windows/wizard"
WIZARD.mkdir(exist_ok=True)


def panel(w, h):
    return photo(f'{FONT}<style>svg{{width:100%;display:block}}</style><body style="margin:0;width:{w}px;height:{h}px;background:radial-gradient({w * .9}px {w * .9}px at 50% 38%,#3a2c08,#17130a 60%,#0a0a0a);position:relative;text-align:center">'
                 f'<div style="position:absolute;left:{w * .355}px;top:{h * .31}px;width:{w * .29}px">{mark}</div>'
                 f'<div style="position:absolute;top:{h * .47}px;width:100%;font:700 {w * .215}px/1 Heading;letter-spacing:-.02em">{NAME}</div>'
                 f'<div style="position:absolute;left:42%;top:{h * .87}px;width:16%;height:{max(2, w // 120)}px;border-radius:9px;background:#f5b70a"></div></body>', w, h).convert("RGB")


for w, h in ((202, 386), (269, 515), (336, 643), (403, 772), (430, 824), (498, 953), (534, 1022)):
    panel(w, h).save(WIZARD / f"wizard-{w}.png", optimize=True)
for n in (58, 77, 97, 116, 124, 143, 159):
    (WIZARD / f"small-{n}.png").write_bytes(png(full, n))
