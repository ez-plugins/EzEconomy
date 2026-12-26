#!/usr/bin/env python3
"""Builds the 1920x1080 listing images in docs/assets/listing from raw in-game screenshots (docs/assets/listing/source).
Needs only Pillow. Run: python3 tools/listing-assets/make_assets.py"""
import os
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

if __name__ == "__main__":
    shot_card("history-gui.png", (1280, 150, 2320, 1262), "Paged transaction history",
              "Every payment, bank move and admin change, with the balance after it", "history-gui.png",
              ["Pay, bank, admin, shop and conversion", "Filter button and page arrows", "Balance after every entry", "Stored in your configured database"])
    shot_card("history-chat.png", (0, 972, 1500, 1226), "/balance history",
              "Filter by pay, bank, admin, shop or conversion. Stored in your own database", "history-chat.png")
    shot_card("audit-chat.png", (0, 1040, 1500, 1226), "Audit log and rollback",
              "Staff can review any account, then undo a time window with /ezeconomy rollback", "audit-chat.png")
