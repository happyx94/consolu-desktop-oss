#!/usr/bin/env python3
"""Builds consolu.ico and the window icon PNGs from consolu-512.png.

Large sizes (40 px and up) are the 512 px art scaled down. Small sizes (16-32 px) are redrawn on the pixel grid:
tighter padding, whole-pixel strokes and a bigger prompt glyph, so the taskbar / title bar / Explorer icons stay
sharp instead of turning into a blurry dot.

  python3 packaging/make_icons.py      (needs Pillow)
"""
from pathlib import Path
from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
RES = HERE.parent / "src/main/resources/icon"
BG = (16, 20, 26, 255)
BAND = (20, 25, 32, 255)
AMBER = (244, 181, 68, 255)
SS = 16  # supersampling factor for the hand-tuned sizes

# size -> (corner radius, chevron left x, chevron top y, chevron tip x, stroke, bar x0, bar x1) in target pixels
SMALL = {
    16: (3.0, 3.5, 4.0, 7.5, 2.0, 8.0, 13.0),
    20: (3.5, 4.5, 5.0, 9.5, 2.2, 10.5, 16.0),
    24: (4.5, 5.5, 6.0, 11.5, 2.6, 12.5, 19.0),
    32: (6.0, 7.5, 8.5, 15.0, 3.2, 16.5, 25.0),
}


def small(size: int) -> Image.Image:
    r, cx, cy, tip, w, bx0, bx1 = SMALL[size]
    s = SS
    im = Image.new("RGBA", (size * s, size * s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((0, 0, size * s - 1, size * s - 1), radius=r * s, fill=BG)
    # the lighter band along the bottom, as in the big art
    band = Image.new("RGBA", im.size, (0, 0, 0, 0))
    ImageDraw.Draw(band).rounded_rectangle((0, 0, size * s - 1, size * s - 1), radius=r * s, fill=BAND)
    mask = Image.new("L", im.size, 0)
    ImageDraw.Draw(mask).rectangle((0, int(size * s * 0.78), size * s, size * s), fill=255)
    im.paste(band, (0, 0), mask)
    d = ImageDraw.Draw(im)
    mid = size / 2.0
    bottom = size - cy
    pts = [(cx * s, cy * s), (tip * s, mid * s), (cx * s, bottom * s)]
    d.line(pts, fill=AMBER, width=round(w * s), joint="curve")
    rr = w * s / 2
    for x, y in (pts[0], pts[2]):
        d.ellipse((x - rr, y - rr, x + rr, y + rr), fill=AMBER)
    # underscore: whole-pixel top and bottom edges
    by1 = round(bottom + w / 2)
    by0 = by1 - round(w)
    d.rounded_rectangle((bx0 * s, by0 * s, bx1 * s, by1 * s - 1), radius=min(rr, s * 0.9), fill=AMBER)
    return im.resize((size, size), Image.LANCZOS)


def main() -> None:
    art = Image.open(HERE / "consolu-512.png").convert("RGBA")
    sizes = [16, 20, 24, 32, 40, 48, 64, 128, 256]
    imgs = {n: (small(n) if n in SMALL else art.resize((n, n), Image.LANCZOS)) for n in sizes}
    imgs[256].save(HERE / "consolu.ico", sizes=[(n, n) for n in sizes], append_images=[imgs[n] for n in sizes if n != 256])
    RES.mkdir(parents=True, exist_ok=True)
    for n in sizes:
        imgs[n].save(RES / f"consolu-{n}.png", optimize=True)


if __name__ == "__main__":
    main()
