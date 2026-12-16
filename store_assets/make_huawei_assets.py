"""生成华为应用市场（AppGallery）上架素材。

规格（安卓手机）：
- 应用图标：216x216 PNG，正方形，<= 2 MB
- 应用介绍截图：竖向 450x800，3-5 张，同尺寸不同内容，PNG/JPG <= 2 MB

截图来源为 2026-12-11 最终构建（versionCode 3 同一套界面）的真机截图
（.workbuddy/qa-1211，Redmi 23049RAD8C / HyperOS, 1080x2400）。
每张裁掉状态栏后完整保留界面，居中放进 450x800 画布，不裁剪、不拉伸。
"""
from __future__ import annotations

import os
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(ROOT)
QA = os.path.join(PROJECT, ".workbuddy", "qa-1211")
OUT = os.path.join(ROOT, "huawei")

CANVAS_W, CANVAS_H = 450, 800
STATUS_BAR = 100
PHONE_W = 346

SOURCES = {
    "zh": [
        ("G2_auto_fixed.png", "01_main"),
        ("F17_dial.png", "02_dial"),
        ("F13_sheet.png", "03_settings"),
        ("F26_dark.png", "04_dark"),
        ("F44_tile_menu.png", "05_tile"),
    ],
    "en": [
        ("F32_restored.png", "01_main"),
        ("F27_en.png", "02_dark"),
        ("H4_en13_noball.png", "03_portrait"),
    ],
}


def vertical_gradient(size, top, bottom) -> Image.Image:
    w, h = size
    grad = Image.new("RGB", (1, h))
    px = grad.load()
    for y in range(h):
        t = y / max(1, h - 1)
        px[0, y] = tuple(round(top[i] + (bottom[i] - top[i]) * t) for i in range(3))
    return grad.resize((w, h), Image.BICUBIC)


def backdrop() -> Image.Image:
    base = vertical_gradient((CANVAS_W, CANVAS_H), (247, 249, 255), (226, 232, 248)).convert("RGBA")
    glow = Image.new("RGBA", (CANVAS_W, CANVAS_H), (0, 0, 0, 0))
    d = ImageDraw.Draw(glow)
    d.ellipse([CANVAS_W * 0.5 - 250, 300, CANVAS_W * 0.5 + 250, 800], fill=(76, 111, 255, 46))
    glow = glow.filter(ImageFilter.GaussianBlur(95))
    return Image.alpha_composite(base, glow)


def frame_shot(src_name: str) -> Image.Image:
    src = Image.open(os.path.join(QA, src_name)).convert("RGB")
    if src.size != (1080, 2400):
        raise ValueError(f"{src_name}: unexpected size {src.size}")
    shot = src.crop((0, STATUS_BAR, 1080, 2400))  # 去掉状态栏，保留完整界面
    w = PHONE_W
    h = round(shot.height * w / shot.width)
    shot = shot.resize((w, h), Image.LANCZOS).convert("RGBA")

    radius = 22
    bezel = 5
    mask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, w - 1, h - 1], radius=radius, fill=255)
    shot.putalpha(mask)

    frame_w, frame_h = w + bezel * 2, h + bezel * 2
    frame = Image.new("RGBA", (frame_w, frame_h), (0, 0, 0, 0))
    ImageDraw.Draw(frame).rounded_rectangle(
        [0, 0, frame_w - 1, frame_h - 1], radius=radius + bezel, fill=(17, 20, 30, 255)
    )
    frame.alpha_composite(shot, (bezel, bezel))

    x = (CANVAS_W - frame_w) // 2
    y = (CANVAS_H - frame_h) // 2
    return frame, x, y


def compose(src_name: str) -> Image.Image:
    canvas = backdrop()
    frame, x, y = frame_shot(src_name)

    shadow = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(
        [x + 4, y + 12, x + frame.width - 4, y + frame.height + 12], radius=28, fill=(40, 54, 110, 90)
    )
    shadow = shadow.filter(ImageFilter.GaussianBlur(16))
    canvas = Image.alpha_composite(canvas, shadow)
    canvas.alpha_composite(frame, (x, y))
    return canvas.convert("RGB")


def main():
    os.makedirs(OUT, exist_ok=True)
    # 图标：216x216 PNG，来自同一份 1024 商店图标
    icon = Image.open(os.path.join(ROOT, "out", "icon-1024.png")).convert("RGB")
    icon.resize((216, 216), Image.LANCZOS).save(os.path.join(OUT, "icon-216.png"))

    for lang, items in SOURCES.items():
        folder = os.path.join(OUT, "screenshots", lang)
        os.makedirs(folder, exist_ok=True)
        for src_name, out_name in items:
            compose(src_name).save(os.path.join(folder, f"{out_name}.png"))
    print("done")


if __name__ == "__main__":
    main()
