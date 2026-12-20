#!/usr/bin/env python3
"""Builds the 1920x1080 listing images in docs/assets/listing from raw in-game screenshots (docs/assets/listing/source).
Needs only Pillow. Run: python3 tools/listing-assets/make_assets.py"""
import math, os
from PIL import Image, ImageDraw, ImageFont, ImageFilter

ROOT = os.path.join(os.path.dirname(__file__), "..", "..", "docs", "assets", "listing")
SRC = os.path.join(ROOT, "source")
W, H = 1920, 1080
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
GREEN = (46, 204, 113)

def font(size, bold=False):
    return ImageFont.truetype(BOLD if bold else FONT, size)

def background():
    img = Image.new("RGB", (W, H), (18, 22, 28))
    px = img.load()
    for y in range(H):
        for x in range(0, W):
            t = (x / W * 0.5 + y / H * 0.5)
            px[x, y] = (int(16 + 14 * t), int(22 + 22 * t), int(30 + 26 * t))
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, 14, H], fill=GREEN)
    return img

def header(img, title, subtitle):
    d = ImageDraw.Draw(img)
    d.text((70, 46), "EzEconomy", font=font(30, True), fill=GREEN)
    d.text((70, 92), title, font=font(60, True), fill=(245, 247, 250))
    d.text((72, 168), subtitle, font=font(30), fill=(170, 180, 192))

def paste_shot(img, shot, box):
    bx0, by0, bx1, by1 = box
    scale = min((bx1 - bx0) / shot.width, (by1 - by0) / shot.height)
    shot = shot.resize((int(shot.width * scale), int(shot.height * scale)), Image.NEAREST if scale >= 1.5 else Image.LANCZOS)
    x = bx0 + ((bx1 - bx0) - shot.width) // 2
    y = by0 + ((by1 - by0) - shot.height) // 2
    shadow = Image.new("RGBA", (shot.width + 80, shot.height + 80), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle([40, 40, shot.width + 40, shot.height + 40], 22, fill=(0, 0, 0, 170))
    shadow = shadow.filter(ImageFilter.GaussianBlur(18))
    img.paste(shadow, (x - 40, y - 28), shadow)
    mask = Image.new("L", shot.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, shot.width, shot.height], 18, fill=255)
    img.paste(shot, (x, y), mask)

def shot_card(name, crop, title, subtitle, out, bullets=None):
    shot = Image.open(os.path.join(SRC, name)).convert("RGB").crop(crop)
    img = background()
    header(img, title, subtitle)
    if bullets:
        d = ImageDraw.Draw(img)
        y = 330
        for line in bullets:
            d.ellipse([80, y + 10, 98, y + 28], fill=GREEN)
            d.text((120, y), line, font=font(34, True), fill=(235, 240, 245))
            y += 92
        paste_shot(img, shot, (800, 240, W - 70, H - 60))
    else:
        paste_shot(img, shot, (70, 260, W - 70, H - 60))
    img.save(os.path.join(ROOT, out), optimize=True)

def benchmark(out):
    # Average time per operation in milliseconds, from the project's CI benchmark (lower is better).
    rows = [
        ("EzEconomy (SQLite)", 0.008, 0.003, GREEN),
        ("EzEconomy (MySQL)", 0.009, 0.004, GREEN),
        ("XConomy (SQLite)", 0.109, 0.080, (230, 126, 34)),
        ("XConomy (MySQL)", 0.164, 0.192, (230, 126, 34)),
        ("EssentialsX (file)", 0.483, 0.005, (231, 76, 60)),
    ]
    img = background()
    header(img, "Built for speed", "Average Vault deposit time per operation, lower is better (log scale)")
    d = ImageDraw.Draw(img)
    left, right, top = 480, W - 420, 290
    lo, hi = math.log10(0.005), math.log10(1.0)
    def xpos(v): return left + (math.log10(v) - lo) / (hi - lo) * (right - left)
    for tick in (0.005, 0.01, 0.05, 0.1, 0.5, 1.0):
        x = xpos(tick)
        d.line([x, top - 10, x, top + 5 * 110], fill=(60, 70, 84), width=2)
        d.text((x, top + 5 * 110 + 14), f"{tick:g} ms", font=font(24), fill=(150, 160, 172), anchor="ma")
    for i, (label, dep, bal, color) in enumerate(rows):
        y = top + i * 110
        d.text((left - 24, y + 34), label, font=font(32, True), fill=(235, 240, 245), anchor="rm")
        x1 = xpos(dep)
        d.rounded_rectangle([left, y + 10, x1, y + 62], 10, fill=color)
        txt = f"{dep:.3f} ms" + {2: "   ~13x slower", 3: "   ~19x slower", 4: "   ~55x slower"}.get(i, "")
        d.text((x1 + 18, y + 36), txt, font=font(28, True), fill=(245, 247, 250), anchor="lm")
    d.text((70, H - 70), "Source: project CI benchmark, EzEconomy 3.1.2, EssentialsX 2.21.1, XConomy 2.26.3, Paper.", font=font(22), fill=(130, 140, 152))
    img.save(os.path.join(ROOT, out), optimize=True)

if __name__ == "__main__":
    shot_card("history-gui.png", (1280, 150, 2320, 1262), "Paged transaction history",
              "Every payment, bank move and admin change, with the balance after it", "history-gui.png",
              ["Pay, bank, admin, shop and conversion", "Filter button and page arrows", "Balance after every entry", "Stored in your configured database"])
    shot_card("history-chat.png", (0, 972, 1500, 1226), "/balance history",
              "Filter by pay, bank, admin, shop or conversion. Stored in your own database", "history-chat.png")
    shot_card("audit-chat.png", (0, 1040, 1500, 1226), "Audit log and rollback",
              "Staff can review any account, then undo a time window with /ezeconomy rollback", "audit-chat.png")
    benchmark("benchmark.png")
