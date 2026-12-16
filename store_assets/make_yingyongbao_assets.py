"""生成腾讯应用开放平台（应用宝）上架素材。

规格（安卓手机）：
- 应用图标：512x512 PNG，直角，<= 200KB（直接复用 out/icon-512.png）
- 应用截图：4-5 张，建议 1080x1920，JPG/PNG，单张 <= 1 MB

截图来源与华为素材同源：2026-12-11 最终构建（versionCode 3 同一套界面）的真机截图
（.workbuddy/qa-1211，Redmi 23049RAD8C / HyperOS, 1080x2400）。
每张裁掉状态栏后完整保留界面，居中放进 1080x1920 画布，不裁剪、不拉伸。
输出 JPG（quality=92），单张远小于 1MB。
"""
from __future__ import annotations

import os
import shutil
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(ROOT)
QA = os.path.join(PROJECT, ".workbuddy", "qa-1211")
OUT = os.path.join(ROOT, "yingyongbao")

CANVAS_W, CANVAS_H = 1080, 1920
STATUS_BAR = 100
PHONE_W = 840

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
    d.ellipse([CANVAS_W * 0.5 - 600, 720, CANVAS_W * 0.5 + 600, 1920], fill=(76, 111, 255, 46))
    glow = glow.filter(ImageFilter.GaussianBlur(220))
    return Image.alpha_composite(base, glow)


def frame_shot(src_name: str):
    src = Image.open(os.path.join(QA, src_name)).convert("RGB")
    if src.size != (1080, 2400):
        raise ValueError(f"{src_name}: unexpected size {src.size}")
    shot = src.crop((0, STATUS_BAR, 1080, 2400))  # 去掉状态栏，保留完整界面
    w = PHONE_W
    h = round(shot.height * w / shot.width)
    shot = shot.resize((w, h), Image.LANCZOS).convert("RGBA")

    radius = 44
    bezel = 10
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
        [x + 8, y + 20, x + frame.width - 8, y + frame.height + 20], radius=52, fill=(40, 54, 110, 90)
    )
    shadow = shadow.filter(ImageFilter.GaussianBlur(30))
    canvas = Image.alpha_composite(canvas, shadow)
    canvas.alpha_composite(frame, (x, y))
    return canvas.convert("RGB")


def main():
    os.makedirs(OUT, exist_ok=True)

    # 图标：512x512 PNG，<= 200KB，直角（复用已生成的商店图标）
    shutil.copyfile(os.path.join(ROOT, "out", "icon-512.png"), os.path.join(OUT, "icon-512.png"))

    for lang, items in SOURCES.items():
        folder = os.path.join(OUT, "screenshots", lang)
        os.makedirs(folder, exist_ok=True)
        for src_name, out_name in items:
            compose(src_name).save(
                os.path.join(folder, f"{out_name}.jpg"), quality=92, subsampling=0
            )
    print("done")


if __name__ == "__main__":
    main()
