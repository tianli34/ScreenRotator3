#!/usr/bin/env python3
"""Generate English Google Play phone screenshots (1080x1920) for Screen Rotation.

Pipeline: raw emulator captures (2160x3840, English UI) -> branded marketing
screenshots: blue gradient background, headline + subtitle, rounded phone body.

Everything is rendered at 2x and downsampled with LANCZOS, so text stays crisp
and the 2160px-wide source screenshots are only ever scaled down.

Usage:
    python3 store_assets/make_play_screenshots.py
    python3 store_assets/make_play_screenshots.py --raw-dir <dir> --out-dir <dir>

Fonts: Inter (SIL OFL). Pass --fonts DIR containing Inter-Regular.ttf,
Inter-SemiBold.ttf, Inter-Bold.ttf / Inter-ExtraBold.ttf; if missing, the
script falls back to DejaVu Sans so it never hard-fails.
"""

from __future__ import annotations

import argparse
import os
import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont

# ---------------------------------------------------------------- constants --

W, H = 1080, 1920           # Play Store phone screenshot, 9:16
SS = 2                      # supersampling factor

ACCENT_TOP = (0x5A, 0x76, 0xFF)
ACCENT_BOTTOM = (0x21, 0x2C, 0x94)

LABEL = "SCREEN ROTATION"
LABEL_SIZE, LABEL_TRACK = 26, 6
HEADLINE_SIZE, HEADLINE_LINE = 84, 96
SUB_SIZE, SUB_LINE = 38, 50

PHONE_W = 900
PHONE_BEZEL = 11
PHONE_TOP = 516
PHONE_RADIUS_RATIO = 0.115

SHOTS = [
    dict(
        src="01_light_portrait.png",
        headline=["One tap.", "Any direction."],
        sub=["Lock portrait, landscape or reversed", "in a single tap."],
    ),
    dict(
        src="03b_light_settings_top.png",
        headline=["Everything", "in one place"],
        sub=["Notification controls, floating ball,", "quick tile and per-app rules."],
    ),
    dict(
        src="04_light_app_rules.png",
        headline=["Per-app", "rotation"],
        sub=["Each app can keep", "its own direction."],
    ),
    dict(
        src="05_light_auto_triggers.png",
        headline=["Rotation", "on autopilot"],
        sub=["Charging or a wired headset", "can switch the direction."],
    ),
]


# ------------------------------------------------------------------ helpers --

def px(v: float) -> int:
    return int(round(v * SS))


def lerp(a, b, t):
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3))


def vertical_gradient(w: int, h: int, c1, c2) -> Image.Image:
    img = Image.new("RGB", (w, h))
    draw = ImageDraw.Draw(img)
    for y in range(h):
        t = (y / max(1, h - 1)) ** 0.85
        draw.line([(0, y), (w, y)], fill=lerp(c1, c2, t))
    return img


def soft_glow(size, center, radius, color, alpha) -> Image.Image:
    """Radial soft light blob as an RGBA layer."""
    layer = Image.new("L", size, 0)
    d = ImageDraw.Draw(layer)
    cx, cy = center
    d.ellipse([cx - radius, cy - radius, cx + radius, cy + radius], fill=255)
    layer = layer.filter(ImageFilter.GaussianBlur(radius * 0.45))
    out = Image.new("RGBA", size, color + (0,))
    out.putalpha(layer.point(lambda v: int(v * alpha / 255)))
    return out


def outlined_ring(w, h, radius, stroke, angle, alpha=255) -> Image.Image:
    """Tilted rounded-rectangle outline, used as a faint background motif."""
    pad = stroke * 2
    layer = Image.new("RGBA", (w + 2 * pad, h + 2 * pad), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.rounded_rectangle(
        [pad, pad, pad + w, pad + h], radius=radius, outline=(255, 255, 255, alpha), width=stroke
    )
    return layer.rotate(angle, expand=True, resample=Image.BICUBIC)


def load_font(fonts_dir: str, name: str, size: int) -> ImageFont.FreeTypeFont:
    path = os.path.join(fonts_dir, name)
    if not os.path.exists(path):
        path = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf" if "Bold" in name \
            else "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
    return ImageFont.truetype(path, size)


def draw_tracked(draw, xy, text, font, fill, tracking):
    """Draw text with letter spacing; xy is the top-left corner."""
    x, y = xy
    for ch in text:
        draw.text((x, y), ch, font=font, fill=fill)
        x += font.getlength(ch) + tracking
    return x - tracking - xy[0]


def tracked_width(text, font, tracking):
    return sum(font.getlength(c) for c in text) + tracking * (len(text) - 1)


def wrap(text, font, max_w):
    words, lines, cur = text.split(), [], ""
    for word in words:
        probe = f"{cur} {word}".strip()
        if font.getlength(probe) <= max_w or not cur:
            cur = probe
        else:
            lines.append(cur)
            cur = word
    if cur:
        lines.append(cur)
    return lines


def rounded_mask(size, radius) -> Image.Image:
    mask = Image.new("L", size, 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, size[0] - 1, size[1] - 1], radius=radius, fill=255)
    return mask


def phone_body(shot: Image.Image, width: int, bezel: int) -> Image.Image:
    inner_w = width - 2 * bezel
    inner_h = round(inner_w * shot.height / shot.width)
    screen = shot.resize((inner_w, inner_h), Image.LANCZOS)
    body = Image.new("RGBA", (width, inner_h + 2 * bezel), (0, 0, 0, 0))
    d = ImageDraw.Draw(body)
    radius = round(width * PHONE_RADIUS_RATIO)
    d.rounded_rectangle(
        [0, 0, width - 1, body.height - 1], radius=radius, fill=(14, 16, 24, 255)
    )
    body.paste(screen, (bezel, bezel), rounded_mask((inner_w, inner_h), radius - bezel))
    # thin rim light so the frame separates from the background
    d.rounded_rectangle(
        [0, 0, width - 1, body.height - 1], radius=radius, outline=(255, 255, 255, 46), width=2
    )
    return body


def phone_shadow(size, radius, blur, dy, alpha=160):
    """Blurred rounded-rect shadow; returns (layer, padding) so the caller can place it."""
    pad = blur * 3
    layer = Image.new("L", (size[0] + 2 * pad, size[1] + 2 * pad), 0)
    d = ImageDraw.Draw(layer)
    d.rounded_rectangle(
        [pad, pad + dy, pad + size[0] - 1, pad + size[1] - 1 + dy], radius=radius, fill=255
    )
    layer = layer.filter(ImageFilter.GaussianBlur(blur))
    out = Image.new("RGBA", layer.size, (6, 10, 40, 0))
    out.putalpha(layer.point(lambda v: int(v * alpha / 255)))
    return out, pad


# --------------------------------------------------------------- composition --

def render_shot(shot_path: str, spec: dict, fonts_dir: str) -> Image.Image:
    cw, ch = px(W), px(H)
    bg = vertical_gradient(cw, ch, ACCENT_TOP, ACCENT_BOTTOM).convert("RGBA")

    # soft light behind the headline, plus a cooler pool behind the phone
    bg.alpha_composite(soft_glow((cw, ch), (cw // 2, px(150)), px(520), (255, 255, 255), 34))
    bg.alpha_composite(soft_glow((cw, ch), (px(940), px(1500)), px(760), (120, 180, 255), 40))

    # faint tilted phone outlines as background motif
    for angle, pos, size in (
        (-18, (px(700), px(-160)), (px(520), px(980))),
        (22, (px(-220), px(1290)), (px(560), px(1040))),
    ):
        ring = outlined_ring(size[0], size[1], px(110), px(3), angle, alpha=30)
        bg.alpha_composite(ring, pos)

    # ---- typography
    draw = ImageDraw.Draw(bg)
    f_label = load_font(fonts_dir, "Inter-SemiBold.ttf", px(LABEL_SIZE))
    f_head = load_font(fonts_dir, "Inter-ExtraBold.ttf", px(HEADLINE_SIZE))
    f_sub = load_font(fonts_dir, "Inter-Regular.ttf", px(SUB_SIZE))

    label_w = tracked_width(LABEL, f_label, px(LABEL_TRACK))
    draw_tracked(draw, ((cw - label_w) / 2, px(96)), LABEL, f_label, (255, 255, 255, 150), px(LABEL_TRACK))

    y = px(168)
    for line in spec["headline"]:
        w = f_head.getlength(line)
        draw.text(((cw - w) / 2, y), line, font=f_head, fill=(255, 255, 255, 255))
        y += px(HEADLINE_LINE)

    sub_lines = spec["sub"]
    if isinstance(sub_lines, str):
        sub_lines = wrap(sub_lines, f_sub, px(830))
    y += px(12)
    for line in sub_lines:
        w = f_sub.getlength(line)
        draw.text(((cw - w) / 2, y), line, font=f_sub, fill=(235, 240, 255, 205))
        y += px(SUB_LINE)

    # ---- phone
    raw = Image.open(shot_path).convert("RGB")
    body = phone_body(raw, px(PHONE_W), px(PHONE_BEZEL))
    body = body.crop((0, 0, body.width, ch - px(PHONE_TOP)))  # bleed past the bottom edge

    x = (cw - body.width) // 2
    shadow, pad = phone_shadow(
        body.size, round(px(PHONE_W) * PHONE_RADIUS_RATIO), px(30), px(22), alpha=150
    )
    bg.alpha_composite(shadow, (x - pad, px(PHONE_TOP) - pad))
    bg.alpha_composite(body, (x, px(PHONE_TOP)))

    return bg.convert("RGB").resize((W, H), Image.LANCZOS)


def contact_sheet(images, path):
    gap = 24
    sheet = Image.new("RGB", (len(images) * W + (len(images) + 1) * gap, H + 2 * gap), (24, 26, 34))
    for i, im in enumerate(images):
        sheet.paste(im, (gap + i * (W + gap), gap))
    sheet.save(path, quality=92)


def main(argv):
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    ap = argparse.ArgumentParser()
    ap.add_argument(
        "--raw-dir",
        default=os.path.join(root, ".workbuddy/screenshots/2026-12-28-emulator-android17-2160x3840-en"),
    )
    ap.add_argument(
        "--out-dir", default=os.path.join(root, ".workbuddy/screenshots/2026-12-28-play-listing-en")
    )
    ap.add_argument("--fonts", default=os.path.join(root, ".workbuddy/tools/fonts"))
    args = ap.parse_args(argv)

    os.makedirs(args.out_dir, exist_ok=True)
    images = []
    for i, spec in enumerate(SHOTS, 1):
        src = os.path.join(args.raw_dir, spec["src"])
        if not os.path.exists(src):
            sys.exit(f"missing source screenshot: {src}")
        im = render_shot(src, spec, args.fonts)
        out = os.path.join(args.out_dir, f"{i:02d}.png")
        im.save(out)
        images.append(im)
        print(f"{out}  {im.size[0]}x{im.size[1]}  {os.path.getsize(out) / 1024:.0f} KB")

    contact_sheet(images, os.path.join(args.out_dir, "preview.jpg"))
    print("preview.jpg written")


if __name__ == "__main__":
    main(sys.argv[1:])
