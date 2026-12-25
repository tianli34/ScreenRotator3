"""生成 Google Play 商品详情「置顶大图」(Feature graphic, 1024x500) 的两个方案。

方案 A「五个方向」：把应用里的五张方向卡片放大成一排，中间一张高亮。
方案 B「两种姿态」：竖屏 + 横屏两张真机界面，绕着一圈旋转箭头，产品自证。

设计约束（Google Play 预览素材规范，详见 docs/release/PLAY-FEATURE-GRAPHIC.md）：
- 画布严格 1024x500，导出 24-bit PNG（RGB，无 alpha）或 JPEG；
- 关键内容（品牌、名称、主张、主视觉）留在居中 924x400 内，两侧各 50px 只放背景；
- 若挂宣传视频，正中央会被播放按钮压住，所以标题不压在正中轴上；
- 不用「#1 / 免费 / 立即下载」这类排名、价格、行动号召文案，不放商店角标和第三方 Logo；
- 背景不用纯白 / 纯黑 / 深灰，避免和 Play 底色调和。

截图来自真机（Redmi 23049RAD8C / HyperOS，1080x2400 与 2400x1080）。
字体：Noto Sans SC（Bold / Regular / Medium），走 --fonts 目录或环境变量 FG_FONT_DIR。
"""
from __future__ import annotations

import os
import sys
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = os.path.dirname(os.path.abspath(__file__))
RAW = os.path.join(ROOT, "raw")
OUT = os.path.join(ROOT, "out", "feature-v2")

W, H = 1024, 500
SS = 3  # 超采样倍数，最后缩回 1024x500

ACCENT = (76, 111, 255)
ACCENT_HI = (99, 130, 255)
ACCENT_DEEP = (46, 70, 210)
INK = (16, 20, 32)
SUB_INK = (108, 116, 140)
BG_TOP = (10, 14, 36)
BG_BOTTOM = (42, 55, 146)

FONT_DIRS = [
    os.environ.get("FG_FONT_DIR", ""),
    os.path.join(ROOT, ".fonts"),
    "C:/Windows/Fonts",
]


def find_font(names: list[str]) -> str:
    for d in FONT_DIRS:
        if not d:
            continue
        for n in names:
            p = os.path.join(d, n)
            if os.path.exists(p):
                return p
    raise SystemExit(
        "找不到字体，请把 NotoSansSC-{Bold,Regular,Medium}.ttf 放进 store_assets/.fonts/，"
        "或用环境变量 FG_FONT_DIR 指定目录。"
    )


F_BOLD = find_font(["NotoSansSC-Bold.ttf", "msyhbd.ttc"])
F_MED = find_font(["NotoSansSC-Medium.ttf", "msyh.ttc"])
F_REG = find_font(["NotoSansSC-Regular.ttf", "msyh.ttc"])


def font(path: str, size: float) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(path, round(size * SS))


def s(v: float) -> int:
    """设计稿坐标 -> 超采样画布坐标。"""
    return round(v * SS)


def fit(path: str, text: str, size: float, max_w: float) -> ImageFont.FreeTypeFont:
    while size > 12:
        f = font(path, size)
        if f.getlength(text) <= s(max_w):
            return f
        size -= 1
    return font(path, size)


def text_c(draw: ImageDraw.ImageDraw, cx: float, cy: float, txt: str, f, fill):
    draw.text((s(cx), s(cy)), txt, font=f, fill=fill, anchor="mm")


# ---------------------------------------------------------------- 基础图形


def diagonal_gradient(size, c0, c1) -> Image.Image:
    w, h = size
    small = Image.new("RGB", (64, 64))
    px = small.load()
    for y in range(64):
        for x in range(64):
            t = x / 63 * 0.6 + y / 63 * 0.4
            px[x, y] = tuple(round(c0[i] + (c1[i] - c0[i]) * t) for i in range(3))
    return small.resize((w, h), Image.BICUBIC)


def radial_glow(size, center, radius, color, strength=1.0):
    layer = Image.new("L", size, 0)
    ImageDraw.Draw(layer).ellipse(
        [center[0] - radius, center[1] - radius, center[0] + radius, center[1] + radius],
        fill=round(255 * strength),
    )
    layer = layer.filter(ImageFilter.GaussianBlur(radius * 0.6))
    return Image.new("RGB", size, color), layer


def rounded_mask(size, radius) -> Image.Image:
    m = Image.new("L", size, 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, size[0] - 1, size[1] - 1], radius=radius, fill=255)
    return m


def shadow_of(alpha: Image.Image, blur: float, opacity: int, color=(4, 8, 24)) -> Image.Image:
    pad = round(blur * 2.4)
    big = Image.new("L", (alpha.width + pad * 2, alpha.height + pad * 2), 0)
    big.paste(alpha, (pad, pad))
    big = big.filter(ImageFilter.GaussianBlur(blur)).point(lambda v: round(v * opacity / 255))
    layer = Image.new("RGBA", big.size, color + (255,))
    layer.putalpha(big)
    return layer, pad


def draw_glyph(box: float, color=(255, 255, 255), alpha=255) -> Image.Image:
    """Material screen_rotation 图案，居中缩放到 box 大小的方形画布。"""
    g = Image.open(os.path.join(RAW, "auto_glyph.png")).convert("RGBA")
    side = round(g.width * 1.72)  # 图案本身留了不少白边，裁一下让它撑满
    g = g.crop(
        (
            (g.width - side) // 2 + round(g.width * 0.06),
            (g.height - side) // 2 + round(g.height * 0.06),
            (g.width + side) // 2 - round(g.width * 0.06),
            (g.height + side) // 2 - round(g.height * 0.06),
        )
    )
    px = s(box)
    g = g.resize((px, px), Image.LANCZOS)
    solid = Image.new("RGBA", g.size, color + (0,))
    a = g.getchannel("A").point(lambda v: round(v * alpha / 255))
    solid.putalpha(a)
    return solid


def _arrow_head(d: ImageDraw.ImageDraw, center, radius, angle_deg, color, size):
    """在圆弧末端补一个箭头，角度用屏幕坐标（0=右、顺时针）。"""
    import math

    a = math.radians(angle_deg)
    x = center[0] + radius * math.cos(a)
    y = center[1] + radius * math.sin(a)
    # 切线方向（顺时针）
    tx, ty = -math.sin(a), math.cos(a)
    nx, ny = math.cos(a), math.sin(a)
    tip = (x + tx * size, y + ty * size)
    left = (x + nx * size * 0.75, y + ny * size * 0.75)
    right = (x - nx * size * 0.75, y - ny * size * 0.75)
    d.polygon([tip, left, right], fill=color)


def direction_icon(size: float, orient: str, color, dot=None) -> Image.Image:
    """画应用的「摄像头圆点」方向图标：竖 / 横 / 反竖 / 反横 / 自动。"""
    w = s(size)
    img = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    stroke = max(2, round(w * 0.058))
    dot = dot or color
    dr = w * 0.052

    if orient == "auto":
        bw, bh = round(w * 0.30), round(w * 0.48)
        x0, y0 = (w - bw) // 2, (w - bh) // 2
        r = round(w * 0.075)
        d.rounded_rectangle([x0, y0, x0 + bw, y0 + bh], radius=r, outline=color, width=stroke)
        dcx, dcy = w / 2, y0 + bh * 0.24
        d.ellipse([dcx - dr, dcy - dr, dcx + dr, dcy + dr], fill=dot)
        # 自动：外面套一圈开口旋转箭头
        arc_r = w * 0.43
        box = [w / 2 - arc_r, w / 2 - arc_r, w / 2 + arc_r, w / 2 + arc_r]
        d.arc(box, start=-160, end=105, fill=color, width=stroke)
        _arrow_head(d, (w / 2, w / 2), arc_r, -160, color, w * 0.085)
        return img

    if orient in ("portrait", "reverse-portrait"):
        bw, bh = round(w * 0.40), round(w * 0.70)
    else:
        bw, bh = round(w * 0.70), round(w * 0.40)
    x0, y0 = (w - bw) // 2, (w - bh) // 2
    r = round(w * 0.09)
    d.rounded_rectangle([x0, y0, x0 + bw, y0 + bh], radius=r, outline=color, width=stroke)
    if orient == "portrait":
        cx, cy = w / 2, y0 + bh * 0.17
    elif orient == "reverse-portrait":
        cx, cy = w / 2, y0 + bh * 0.83
    elif orient == "landscape":  # 摄像头朝左
        cx, cy = x0 + bw * 0.17, w / 2
    else:
        cx, cy = x0 + bw * 0.83, w / 2
    d.ellipse([cx - dr, cy - dr, cx + dr, cy + dr], fill=dot)
    return img


def paste_center(canvas: Image.Image, layer: Image.Image, cx: float, cy: float):
    canvas.alpha_composite(layer, (round(s(cx) - layer.width / 2), round(s(cy) - layer.height / 2)))


def card_layer(w: float, h: float, radius: float, fill, outline=None, glow=None) -> Image.Image:
    """白色圆角卡片 + 投影，返回带 padding 的图层与偏移。"""
    pw, ph = s(w), s(h)
    rad = s(radius)
    card = Image.new("RGBA", (pw, ph), (0, 0, 0, 0))
    d = ImageDraw.Draw(card)
    d.rounded_rectangle([0, 0, pw - 1, ph - 1], radius=rad, fill=fill)
    if outline:
        d.rounded_rectangle([0, 0, pw - 1, ph - 1], radius=rad, outline=outline, width=max(1, s(1.2)))
    sh, pad = shadow_of(card.getchannel("A"), blur=s(9), opacity=105)
    out = Image.new("RGBA", (pw + pad * 2, ph + pad * 2), (0, 0, 0, 0))
    out.alpha_composite(sh, (0, round(s(8))))
    out.alpha_composite(card, (pad, pad))
    return out, pad


def place_card(canvas, w, h, radius, fill, cx, cy, outline=None):
    layer, pad = card_layer(w, h, radius, fill, outline)
    canvas.alpha_composite(layer, (round(s(cx) - w * SS / 2 - pad), round(s(cy) - h * SS / 2 - pad)))


def bg_base(with_glow=True) -> Image.Image:
    size = (s(W), s(H))
    base = diagonal_gradient(size, BG_TOP, BG_BOTTOM).convert("RGBA")
    if with_glow:
        glow, mask = radial_glow(size, (s(W * 0.52), s(H * 0.42)), s(430), ACCENT_HI, 0.42)
        base = Image.composite(glow, base, mask)
    # 两侧只放背景元素：大号旋转图案 + 细圆弧，呼应 App 图标
    mark = draw_glyph(600, (255, 255, 255), 20)
    base.alpha_composite(mark, (s(-250), s(-60)))
    mark2 = draw_glyph(430, (255, 255, 255), 13)
    base.alpha_composite(mark2, (s(850), s(130)))
    ring = Image.new("RGBA", size, (0, 0, 0, 0))
    rd = ImageDraw.Draw(ring)
    rr = s(300)
    rd.arc(
        [s(W) - rr - s(120), s(H / 2) - rr, s(W) + rr - s(120), s(H / 2) + rr],
        start=100,
        end=300,
        fill=(255, 255, 255, 30),
        width=s(2),
    )
    base.alpha_composite(ring)
    return base


# ---------------------------------------------------------------- 方案 A：五个方向


DIRECTIONS = [
    ("auto", {"zh": "自动", "en": "Auto"}),
    ("portrait", {"zh": "竖屏", "en": "Portrait"}),
    ("reverse-portrait", {"zh": "反向竖屏", "en": ["Reverse", "portrait"]}),
    ("landscape", {"zh": "横屏", "en": "Landscape"}),
    ("reverse-landscape", {"zh": "反向横屏", "en": ["Reverse", "landscape"]}),
]


def feature_a(copy: dict) -> Image.Image:
    base = bg_base()
    d = ImageDraw.Draw(base)

    head_f = fit(F_BOLD, copy["head"], 58, 800)
    text_c(d, W / 2, 98, copy["head"], head_f, (255, 255, 255))
    sub_f = font(F_REG, 23)
    text_c(d, W / 2, 152, copy["sub"], sub_f, (167, 180, 232))

    cw, ch, gap = 150, 176, 18
    total = cw * 5 + gap * 4
    x = (W - total) / 2
    cy = 330
    for i, (orient, labels) in enumerate(DIRECTIONS):
        label = labels[copy["lang"]]
        cx = x + cw / 2 + i * (cw + gap)
        is_hero = i == 1
        if is_hero:
            fill = (ACCENT[0], ACCENT[1], ACCENT[2], 255)
            fg = (255, 255, 255)
            glow, mask = radial_glow((s(W), s(H)), (s(cx), s(cy)), s(120), ACCENT_HI, 0.5)
            base = Image.composite(glow, base, mask)
            d = ImageDraw.Draw(base)
        else:
            fill = (247, 249, 255, 255)
            fg = INK
        place_card(base, cw, ch, 26, fill, cx, cy)
        icon = direction_icon(74, orient, fg, (ACCENT if not is_hero else (255, 255, 255)))
        base.alpha_composite(icon, (round(s(cx) - icon.width / 2), round(s(cy - 28) - icon.height / 2)))
        dd = ImageDraw.Draw(base)
        if isinstance(label, list):
            lab_f = font(F_MED, 20)
            for k, line in enumerate(label):
                text_c(dd, cx, cy + 44 + k * 25, line, lab_f, fg)
        else:
            lab_f = font(F_MED, 24)
            text_c(dd, cx, cy + 54, label, lab_f, fg)
    return base.convert("RGB")


# ---------------------------------------------------------------- 方案 B：两种姿态


def load_shot(name: str) -> Image.Image:
    img = Image.open(os.path.join(RAW, name)).convert("RGB")
    return img


def clean_status_bar(img: Image.Image, height: int = 100) -> Image.Image:
    out = img.copy()
    band = out.crop((0, height, out.width, height + 8))
    fill = band.resize((1, 1), Image.BOX).getpixel((0, 0))
    ImageDraw.Draw(out).rectangle([0, 0, out.width, height - 1], fill=fill)
    return out


def rotate_paste(canvas, img: Image.Image, cx: float, cy: float, w: float, angle: float, radius: float = 14):
    """按设计稿宽度 w 缩放后旋转贴到 (cx, cy)，带圆角、细高光和投影。"""
    tw = s(w)
    th = round(img.height * tw / img.width)
    shot = img.resize((tw, th), Image.LANCZOS).convert("RGBA")
    shot.putalpha(rounded_mask((tw, th), s(radius)))
    edge = Image.new("RGBA", (tw, th), (0, 0, 0, 0))
    ImageDraw.Draw(edge).rounded_rectangle(
        [0, 0, tw - 1, th - 1], radius=s(radius), outline=(255, 255, 255, 70), width=s(1.2)
    )
    shot = Image.alpha_composite(shot, edge)

    sh, _ = shadow_of(shot.getchannel("A"), blur=s(16), opacity=150)
    canvas.alpha_composite(sh, (round(s(cx) - sh.width / 2), round(s(cy) - sh.height / 2 + s(14))))
    rot = shot.rotate(angle, resample=Image.BICUBIC, expand=True)
    canvas.alpha_composite(rot, (round(s(cx) - rot.width / 2), round(s(cy) - rot.height / 2)))


def feature_b(copy: dict) -> Image.Image:
    base = bg_base()
    d = ImageDraw.Draw(base)

    head_f = fit(F_BOLD, copy["head"], 54, 780)
    text_c(d, W / 2, 78, copy["head"], head_f, (255, 255, 255))
    sub_f = font(F_REG, 22)
    text_c(d, W / 2, 130, copy["sub"], sub_f, (167, 180, 232))

    zh = copy["lang"] == "zh"
    portrait = clean_status_bar(load_shot("portrait/zh/01_main.png" if zh else "portrait/en/01_main.png"))
    landscape = clean_status_bar(load_shot("landscape/zh.png" if zh else "landscape/en.png"))

    rotate_paste(base, landscape, 648, 300, 416, 5, 14)
    rotate_paste(base, portrait, 336, 300, 158, -9, 16)
    return base.convert("RGB")


# ---------------------------------------------------------------- 文案


COPY = {
    "A": {
        "zh": {
            "lang": "zh",
            "head": "五个方向，一键锁住",
            "sub": "无 Root · 通知栏 / 悬浮球 / 磁贴，三处随时切换",
        },
        "en": {
            "lang": "en",
            "head": "Five directions, one tap",
            "sub": "No root · Bar, floating ball or Quick Settings tile",
        },
    },
    "B": {
        "zh": {
            "lang": "zh",
            "head": "锁住屏幕方向，不用 Root",
            "sub": "任意界面都听你的，横竖由人不由 App",
        },
        "en": {
            "lang": "en",
            "head": "Lock screen rotation, no root",
            "sub": "Every app follows your choice, not its own",
        },
    },
}


# ---------------------------------------------------------------- 预览 / 自检


def safe_zone_overlay(img: Image.Image) -> Image.Image:
    """给成图叠上安全区参考线，用于自检（不进 Play）。"""
    k = img.width / W
    def p(v):
        return round(v * k)
    out = img.convert("RGBA")
    ov = Image.new("RGBA", out.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    d.rectangle([p(50), p(50), p(974), p(450)], outline=(255, 210, 80, 235), width=max(1, p(1.5)))
    # 方形裁切后仍然保留的中间 500x500
    d.rectangle([p(262), 0, p(762), out.height - 1], outline=(120, 255, 190, 190), width=max(1, p(1.2)))
    # 16:9 卡片裁切后保留的中间 889px
    d.rectangle([p(67.5), 0, p(956.5), out.height - 1], outline=(255, 120, 160, 190), width=max(1, p(1.2)))
    # 宣传视频播放按钮
    d.ellipse([p(512 - 48), p(250 - 48), p(512 + 48), p(250 + 48)], outline=(255, 255, 255, 220), width=max(1, p(1.5)))
    out = Image.alpha_composite(out, ov)
    return out.convert("RGB")


def raw_font(path: str, px: int) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(path, px)


def crop_sheet(img: Image.Image) -> Image.Image:
    """一张对比图：成图、安全区自检、16:9 裁切、方形裁切、手机缩略图。"""
    sheet = Image.new("RGB", (1080, 1180), (238, 240, 246))
    d = ImageDraw.Draw(sheet)
    f = raw_font(F_MED, 15)
    ink = (45, 50, 68)

    def label(x, y, txt):
        d.text((x, y), txt, font=f, fill=ink)

    label(28, 8, "1024x500 成图")
    sheet.paste(img, (28, 30))

    label(28, 552, "安全区自检：黄 924x400 · 粉 16:9 裁切 · 绿 方形裁切 · 白圈 播放按钮")
    sheet.paste(safe_zone_overlay(img).resize((512, 250), Image.LANCZOS), (28, 576))

    label(560, 552, "Play 卡片 16:9 裁切（416x234）")
    sheet.paste(img.crop((68, 0, 957, 500)).resize((416, 234), Image.LANCZOS), (560, 576))

    label(28, 848, "方形裁切 500x500")
    sheet.paste(img.crop((262, 0, 762, 500)).resize((240, 240), Image.LANCZOS), (28, 872))

    label(300, 848, "手机列表缩略图 232x113")
    sheet.paste(img.resize((232, 113), Image.LANCZOS), (300, 872))

    label(28, 1136, "同一张图会被裁成不同比例，所以关键内容只放在中间")
    return sheet


def main():
    os.makedirs(OUT, exist_ok=True)
    args = sys.argv[1:]
    preview = "--preview" in args
    only = [a for a in args if a in ("A", "B")] or ["A", "B"]
    for plan in only:
        for lang in ("zh", "en"):
            img = (feature_a if plan == "A" else feature_b)(COPY[plan][lang])
            img = img.resize((W, H), Image.LANCZOS).convert("RGB")
            path = os.path.join(OUT, f"{plan}-{lang}-1024x500.png")
            img.save(path, optimize=True)
            print(path, img.mode, img.size)
            if preview:
                sheet = os.path.join(OUT, f"{plan}-{lang}-preview.png")
                crop_sheet(img).save(sheet)
                print(sheet)


if __name__ == "__main__":
    main()
