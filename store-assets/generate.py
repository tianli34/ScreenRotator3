#!/usr/bin/env python3
"""
生成 Google Play 商品详情「置顶大图 / Feature Graphic」。

设计约束全部来自 Play 官方对 Feature Graphic 的建议，脚本里对应位置都有注释：
  - 画布严格 1024×500，导出 JPEG 或 24-bit PNG（无 alpha）；
  - 不放手机/平板外框（官方明确不建议设备外观图，会过快过时、疏远其他机型）；
  - 底色不用纯黑/纯深灰（会和 Play 深色背景糊在一起），改用品牌蓝偏深的藏蓝渐变；
  - 品牌名、标语、主界面只放中心安全区，四边只放可裁掉的背景元素；
  - 画面正中 (512, 250) 留给预览视频的播放按钮，不放任何关键内容。

用法（需要 pillow + fonttools，字体不在仓库里，先用 README 里的命令准备好）：
    python3 store-assets/generate.py            # 输出全部语言与尺寸
    python3 store-assets/generate.py --preview  # 只出一张 1024 预览，便于快速迭代

输出（都落在 store-assets/feature-graphic/）：
    feature-graphic-en-1024x500.jpg / .png
    feature-graphic-zh-1024x500.jpg / .png
    feature-graphic-en-2048x1000.png          # 2 倍母版，改字改色从这里改
    feature-graphic-zh-2048x1000.png
    feature-graphic-safe-zones.png            # 安全区示意（不是上传素材）
"""

from __future__ import annotations

import argparse
import os
import re
from dataclasses import dataclass

from PIL import Image, ImageDraw, ImageFilter, ImageFont

# ---------------------------------------------------------------------------
# 画布与品牌 token（取值与 app/src/main/res/values*/colors.xml 对齐）
# ---------------------------------------------------------------------------

W, H = 1024, 500
SS = 2  # 超采样倍数：按 2048×1000 绘制，再降采样到 1024×500，边缘才干净

HERE = os.path.dirname(os.path.abspath(__file__))
FONT_DIR = os.environ.get("SCREENROTATOR_FONTS", os.path.join(HERE, "..", ".fonts"))
OUT_DIR = os.path.join(HERE, "feature-graphic")

BG_TOP = (9, 14, 34)          # 藏蓝，刻意不用官方不建议的纯黑 / 纯深灰
BG_BOTTOM = (20, 27, 54)
ACCENT = (91, 120, 255)       # values-night accent #5B78FF
ACCENT_DEEP = (76, 111, 255)  # 启动图标底色 #4C6FFF
ACCENT_LIGHT = (124, 147, 255)
TEXT_PRIMARY = (243, 245, 249)  # text_primary #F3F5F9
TEXT_SECONDARY = (154, 161, 174)  # text_secondary #9AA1AE
SURFACE = (27, 29, 35)        # surface #1B1D23
SURFACE_RAISED = (32, 35, 43)  # surface_variant #20232B
STROKE = (44, 49, 59)         # stroke #2C313B

# 自动模式的图案：直接搬 res/drawable/ic_launcher_foreground.xml 里的
# Material screen_rotation 路径（24×24 坐标系），保证与桌面图标同一套图形
AUTO_PATH = (
    "M16.48 2.52c3.27 1.55 5.61 4.72 5.97 8.48h1.5C23.44 4.84 18.29 0 12 0l-0.66 0.03 "
    "3.81 3.81 1.33 -1.32zM10.23 1.75c-0.59 -0.59 -1.54 -0.59 -2.12 0L1.75 8.11c-0.59 0.59 "
    "-0.59 1.54 0 2.12l12.02 12.02c0.59 0.59 1.54 0.59 2.12 0l6.36 -6.36c0.59 -0.59 "
    "0.59 -1.54 0 -2.12L10.23 1.75zM14.83 21.19L2.81 9.17l6.36 -6.36 12.02 12.02 -6.36 6.36z"
    "M7.52 21.48C4.25 19.94 1.91 16.76 1.55 13H0.05C0.56 19.16 5.71 24 12 24l0.66 -0.03 "
    "-3.81 -3.81 -1.33 1.33z"
)


# ---------------------------------------------------------------------------
# 文案：中英各一套。改文案只动这里，两个语言版本的版式会自动重排。
# ---------------------------------------------------------------------------


@dataclass(frozen=True)
class Copy:
    lang: str
    brand: str        # 左上角小字行（应用名）
    headline: list    # 主标语，逐行给，最多两行
    claim: str        # 强调行（品牌蓝）
    chips: list       # 四个系统入口
    auto_title: str
    auto_tagline: str
    modes: list       # 2×2 四张卡的标签
    head_size: float  # 主标语字号
    head_y: float     # 第一行顶端
    head_lh: float    # 行距：中文没有西文那样的下伸部，行距要单独给宽一点


EN = Copy(
    lang="en",
    brand="Screen Rotation",
    headline=["Lock any", "orientation"],
    claim="No root required",
    chips=["Notification", "Floating ball", "Tile", "Shortcut"],
    auto_title="Follow system",
    auto_tagline="Lock released, system decides",
    modes=["Portrait", "Reverse portrait", "Landscape", "Reverse landscape"],
    head_size=55,
    head_y=170,
    head_lh=62,
)

ZH = Copy(
    lang="zh",
    brand="屏幕旋转",
    headline=["锁定任意", "屏幕方向"],
    claim="无需 Root",
    chips=["通知栏", "悬浮球", "磁贴", "快捷方式"],
    auto_title="跟随系统",
    auto_tagline="解除锁定，交给系统",
    modes=["竖屏", "反向竖屏", "横屏", "反向横屏"],
    head_size=56,
    head_y=160,
    head_lh=70,
)


# ---------------------------------------------------------------------------
# 字体
# ---------------------------------------------------------------------------


def F(name: str, size: float) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(os.path.join(FONT_DIR, name), int(round(size)))


def faces(copy: Copy):
    """按语言挑字体：英文用 Inter，中文用 Noto Sans SC（都只用于出图，不入库）。"""
    if copy.lang == "zh":
        return dict(
            brand=F("NotoSansSC-Medium.ttf", 20 * SS),
            head=F("NotoSansSC-Bold.ttf", copy.head_size * SS),
            claim=F("NotoSansSC-Medium.ttf", 27 * SS),
            chip=F("NotoSansSC-Regular.ttf", 14 * SS),
            card=F("NotoSansSC-Medium.ttf", 12.5 * SS),
            auto_title=F("NotoSansSC-Medium.ttf", 13.5 * SS),
            auto_tag=F("NotoSansSC-Regular.ttf", 10.5 * SS),
        )
    return dict(
        brand=F("Inter-SemiBold.ttf", 20 * SS),
        head=F("Inter-Bold.ttf", copy.head_size * SS),
        claim=F("Inter-SemiBold.ttf", 27 * SS),
        chip=F("Inter-Medium.ttf", 14 * SS),
        card=F("Inter-Medium.ttf", 12.5 * SS),
        auto_title=F("Inter-SemiBold.ttf", 13.5 * SS),
        auto_tag=F("Inter-Regular.ttf", 10.5 * SS),
    )


# ---------------------------------------------------------------------------
# 基础几何工具
# ---------------------------------------------------------------------------


def s(v: float) -> int:
    """1× 设计单位 → 超采样像素。"""
    return int(round(v * SS))


def lerp(a, b, t):
    return tuple(int(round(x + (y - x) * t)) for x, y in zip(a, b))


def rounded(draw: ImageDraw.ImageDraw, box, r, fill=None, outline=None, width=1):
    x0, y0, x1, y1 = [s(v) for v in box]
    draw.rounded_rectangle(
        (x0, y0, x1, y1), radius=s(r), fill=fill, outline=outline,
        width=max(1, s(width)) if outline else 0,
    )


def text_w(font: ImageFont.FreeTypeFont, txt: str) -> float:
    box = font.getbbox(txt)
    return (box[2] - box[0]) / SS


def tracked(draw, xy, txt, font, fill, tracking=0.0) -> float:
    """PIL 没有字距，按字符逐个推进；返回这一行画完的宽度（1× 单位）。"""
    x, y = s(xy[0]), s(xy[1])
    for ch in txt:
        draw.text((x, y), ch, font=font, fill=fill)
        x += font.getlength(ch) + s(tracking)
    return (x - s(xy[0])) / SS - tracking


# ---------------------------------------------------------------------------
# SVG 路径 → PIL 多边形（只支持 Material 图标用到的那几个指令）
# ---------------------------------------------------------------------------

_TOKEN = re.compile(r"[MmLlHhVvCcSsQqTtZz]|-?\d*\.?\d+(?:e-?\d+)?")


def _flatten_cubic(p0, p1, p2, p3, steps=18):
    pts = []
    for i in range(1, steps + 1):
        t = i / steps
        mt = 1 - t
        x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
        y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
        pts.append((x, y))
    return pts


def parse_path(d: str):
    """返回若干闭合子路径（每个子路径是点列）。"""
    toks = _TOKEN.findall(d)
    subpaths, cur = [], []
    x = y = 0.0
    start = (0.0, 0.0)
    cmd = None
    i = 0

    def num():
        nonlocal i
        v = float(toks[i])
        i += 1
        return v

    while i < len(toks):
        t = toks[i]
        if re.match(r"[A-Za-z]", t):
            cmd = t
            i += 1
            if cmd in "Zz":
                if cur:
                    cur.append(start)
                    subpaths.append(cur)
                    cur = []
                x, y = start
                continue
        relative = cmd.islower()
        c = cmd.upper()
        if c == "M":
            nx, ny = num(), num()
            if relative:
                nx, ny = x + nx, y + ny
            if cur:
                subpaths.append(cur)
            cur = [(nx, ny)]
            x, y = nx, ny
            start = (nx, ny)
            cmd = "l" if relative else "L"  # M 之后的隐式坐标按 LineTo 处理
        elif c == "L":
            nx, ny = num(), num()
            if relative:
                nx, ny = x + nx, y + ny
            cur.append((nx, ny))
            x, y = nx, ny
        elif c == "H":
            nx = num()
            nx = x + nx if relative else nx
            cur.append((nx, y))
            x = nx
        elif c == "V":
            ny = num()
            ny = y + ny if relative else ny
            cur.append((x, ny))
            y = ny
        elif c == "C":
            pts = [num() for _ in range(6)]
            if relative:
                pts = [pts[0] + x, pts[1] + y, pts[2] + x, pts[3] + y, pts[4] + x, pts[5] + y]
            cur += _flatten_cubic((x, y), pts[0:2], pts[2:4], pts[4:6])
            x, y = pts[4], pts[5]
        else:
            raise ValueError(f"unsupported path command: {cmd}")
    if cur:
        subpaths.append(cur)
    return subpaths


_SUBPATHS = parse_path(AUTO_PATH)


def _point_in(poly, pt) -> bool:
    x, y = pt
    inside = False
    n = len(poly)
    for i in range(n):
        x0, y0 = poly[i]
        x1, y1 = poly[(i + 1) % n]
        if (y0 > y) != (y1 > y):
            if x < x0 + (y - y0) / (y1 - y0) * (x1 - x0):
                inside = not inside
    return inside


def auto_glyph(size: float, color) -> Image.Image:
    """把 24×24 的 screen_rotation 图案画成指定边长、指定颜色的透明 PNG。"""
    px = s(size)
    up = 8  # 先放大再降采样，曲线才顺
    big = px * up
    mask = Image.new("L", (big, big), 0)
    md = ImageDraw.Draw(mask)
    scale = big / 24.0
    pts_all = [[(px_ * scale, py_ * scale) for px_, py_ in sub] for sub in _SUBPATHS]
    # 逐个子路径判断层级：被奇数个子路径包住的区域要挖空（图标里的方形内孔）
    for idx, poly in enumerate(pts_all):
        depth = 0
        probe = poly[0]
        for jdx, other in enumerate(pts_all):
            if idx != jdx and _point_in(other, probe):
                depth += 1
        md.polygon(poly, fill=0 if depth % 2 else 255)
    mask = mask.resize((px, px), Image.LANCZOS)
    img = Image.new("RGBA", (px, px), color + (0,))
    img.putalpha(mask)
    return img


def phone_glyph(size: float, rotation: float, outline, anchor) -> Image.Image:
    """
    方向图标：与 GlyphPainter.kt 同一套几何（100×100 内部坐标系）。
    手机外框 42×82、圆角 10.5、描边 5.6；下方一道 home 短杠；摄像头是方向锚点。
    """
    px = s(size)
    up = 4
    big = px * up
    layer = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    k = big / 100.0
    x0, y0, x1, y1 = 29 * k, 9 * k, 71 * k, 91 * k
    d.rounded_rectangle((x0, y0, x1, y1), radius=10.5 * k, outline=outline + (255,),
                        width=int(round(5.6 * k)))
    d.line(((42.5 * k, 82.5 * k), (57.5 * k, 82.5 * k)), fill=outline + (255,),
           width=int(round(3.8 * k)))
    r = 4.2 * k
    d.ellipse((50 * k - r, 17.5 * k - r, 50 * k + r, 17.5 * k + r), fill=anchor + (255,))
    layer = layer.resize((px, px), Image.LANCZOS)
    if rotation:
        layer = layer.rotate(-rotation, resample=Image.BICUBIC, center=(px / 2, px / 2))
    return layer


# ---------------------------------------------------------------------------
# 背景：藏蓝渐变 + 品牌蓝光晕 + 边缘的旋转弧线（都可以被裁）
# ---------------------------------------------------------------------------


def background(size_px):
    w, h = size_px
    grad = Image.new("RGB", (1, 256))
    gd = ImageDraw.Draw(grad)
    for i in range(256):
        gd.point((0, i), fill=lerp(BG_TOP, BG_BOTTOM, i / 255))
    bg = grad.resize((w, h), Image.BICUBIC).convert("RGBA")

    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    # 主光晕压在 UI 面板后面，让右侧「亮起来」，左侧文字区保持安静
    cx, cy, r = s(740), s(250), s(330)
    gd.ellipse((cx - r, cy - r, cx + r, cy + r), fill=ACCENT + (96,))
    r2 = s(210)
    gd.ellipse((cx - r2, cy - r2, cx + r2, cy + r2), fill=ACCENT_LIGHT + (52,))
    # 左下角再补一点冷光，避免左下大片死黑；位置靠边，裁掉也不影响信息
    lx, ly, lr = s(40), s(520), s(260)
    gd.ellipse((lx - lr, ly - lr, lx + lr, ly + lr), fill=(58, 86, 200, 60))
    glow = glow.filter(ImageFilter.GaussianBlur(s(90)))
    bg = Image.alpha_composite(bg, glow)

    # 边缘的旋转弧线：只放在四边，裁掉也不影响信息
    arcs = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ad = ImageDraw.Draw(arcs)
    for cx_, cy_, rr, wd, alpha in [
        (s(1010), s(-30), s(300), 2.2, 46),
        (s(1010), s(-30), s(390), 1.6, 30),
        (s(60), s(520), s(280), 2.2, 34),
        (s(60), s(520), s(360), 1.6, 22),
    ]:
        ad.arc((cx_ - rr, cy_ - rr, cx_ + rr, cy_ + rr), 20, 330,
               fill=(150, 172, 255, alpha), width=s(wd))
    bg = Image.alpha_composite(bg, arcs)

    # 右上角极淡的网格点，只在边缘，营造「系统级」的气质
    dots = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    dd = ImageDraw.Draw(dots)
    for yy in range(s(30), s(150), s(26)):
        for xx in range(s(830), s(1000), s(26)):
            dd.ellipse((xx, yy, xx + s(1.8), yy + s(1.8)), fill=(160, 180, 255, 22))
    bg = Image.alpha_composite(bg, dots)
    return bg


# ---------------------------------------------------------------------------
# 右侧：应用主界面的「无边框」截片（宽卡 + 2×2 方向卡）
# ---------------------------------------------------------------------------

CARD = 137.0          # 方形卡边长（1× 单位）
GAP = 9.0
PAD = 16.0
WIDE_H = 52.0


def panel_layer(copy: Copy, face) -> Image.Image:
    """把整个面板画成一张透明图，稍后整块旋转摆放。"""
    pw = CARD * 2 + GAP + PAD * 2
    ph = PAD * 2 + WIDE_H + GAP + CARD * 2 + GAP
    layer = Image.new("RGBA", (s(pw), s(ph)), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)

    rounded(d, (0, 0, pw, ph), 26, fill=SURFACE + (255,), outline=STROKE + (255,), width=1.2)
    # 内高光：1px 的浅色描边压在面板内侧，暗底上才不会被背景吃掉
    d.arc((s(1.2), s(1.2), s(pw) - s(1.2), s(ph) - s(1.2)), 190, 350,
          fill=(255, 255, 255, 26), width=s(1.0))

    # 顶部宽卡「跟随系统 / Follow system」
    hy = PAD
    rounded(d, (PAD, hy, pw - PAD, hy + WIDE_H), 17, fill=SURFACE_RAISED + (255,),
            outline=STROKE + (255,), width=1.0)
    tile = 34
    tx0, ty0 = PAD + 11, hy + (WIDE_H - tile) / 2
    rounded(d, (tx0, ty0, tx0 + tile, ty0 + tile), 11,
            fill=lerp(SURFACE, ACCENT, 0.18) + (255,))
    g = auto_glyph(tile * 0.62, TEXT_PRIMARY)
    layer.alpha_composite(g, (s(tx0 + (tile - tile * 0.62) / 2), s(ty0 + (tile - tile * 0.62) / 2)))

    d.text((s(tx0 + tile + 12), s(hy + 12.5)), copy.auto_title, font=face["auto_title"],
           fill=TEXT_PRIMARY + (255,))
    d.text((s(tx0 + tile + 12), s(hy + 30)), copy.auto_tagline, font=face["auto_tag"],
           fill=TEXT_SECONDARY + (255,))

    # 2×2 方向卡：竖屏 / 反向竖屏 / 横屏 / 反向横屏；横屏这张给品牌蓝选中态
    order = [0, 180, -90, 90]           # 与 RotationMode.glyphRotation 一致
    active = 2                           # 横屏高亮
    gy = hy + WIDE_H + GAP
    for i, rot in enumerate(order):
        col, row = i % 2, i // 2
        x0 = PAD + col * (CARD + GAP)
        y0 = gy + row * (CARD + GAP)
        on = i == active
        rounded(d, (x0, y0, x0 + CARD, y0 + CARD), 20,
                fill=(ACCENT + (255,)) if on else SURFACE_RAISED + (255,),
                outline=(ACCENT + (255,)) if on else STROKE + (255,), width=1.0)
        gs = 48
        outline = (255, 255, 255) if on else TEXT_SECONDARY
        anchor = (255, 255, 255) if on else ACCENT
        g = phone_glyph(gs, rot, outline, anchor)
        layer.alpha_composite(g, (s(x0 + CARD / 2 - gs / 2), s(y0 + CARD / 2 - gs / 2 - 11)))
        label = copy.modes[i]
        f = face["card"]
        tw = f.getlength(label) / SS
        if tw > CARD - 16:  # 英文的 Reverse landscape 会略长，自动缩字号而不是截断
            f = F("Inter-Medium.ttf" if copy.lang == "en" else "NotoSansSC-Medium.ttf", 11 * SS)
            tw = f.getlength(label) / SS
        d.text((s(x0 + CARD / 2) - int(f.getlength(label) / 2), s(y0 + CARD / 2 + 20)),
               label, font=f, fill=(255, 255, 255, 255) if on else TEXT_PRIMARY + (255,))
    return layer


def paste_panel(canvas: Image.Image, copy: Copy, face, center, angle=-3.0):
    panel = panel_layer(copy, face)
    # 阴影：把面板轮廓糊一层，垫在下面，避免它像贴纸一样浮在背景上
    shadow = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    sd = ImageDraw.Draw(shadow)
    cx, cy = s(center[0]), s(center[1])
    w2, h2 = panel.width // 2, panel.height // 2
    sd.rounded_rectangle((cx - w2, cy - h2 + s(10), cx + w2, cy + h2 + s(10)),
                         radius=s(26), fill=(0, 0, 0, 150))
    shadow = shadow.filter(ImageFilter.GaussianBlur(s(22)))
    canvas.alpha_composite(shadow)

    rot = panel.rotate(angle, resample=Image.BICUBIC, expand=True)
    canvas.alpha_composite(rot, (cx - rot.width // 2, cy - rot.height // 2))
    return canvas


# ---------------------------------------------------------------------------
# 左侧：品牌行 + 主标语 + 强调行 + 四个入口的小标签
# ---------------------------------------------------------------------------

LEFT = 96.0
ICON = 40.0


def paste_left(canvas: Image.Image, copy: Copy, face):
    # 所有半透明元素都画在独立图层上再合成：ImageDraw 直接往 RGBA 画会把 alpha
    # 覆盖掉（半透明白色会变成实白），这是 Pillow 的老坑
    layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)

    # 品牌行：启动图标的缩版（蓝底白色旋转图案）+ 应用名。尺寸刻意做小——
    # Play 会把这个大图和 512×512 应用图标并排显示，重复放大会显得啰嗦
    icon_y = 100
    plate = Image.new("RGBA", (s(ICON), s(ICON)), (0, 0, 0, 0))
    pd = ImageDraw.Draw(plate)
    pd.rounded_rectangle((0, 0, s(ICON), s(ICON)), radius=s(12), fill=ACCENT_DEEP + (255,))
    g = auto_glyph(ICON * 0.60, (255, 255, 255))
    plate.alpha_composite(g, (s(ICON * 0.2), s(ICON * 0.2)))
    layer.alpha_composite(plate, (s(LEFT), s(icon_y)))
    d.text((s(LEFT + ICON + 14), s(icon_y + ICON / 2)), copy.brand, font=face["brand"],
           fill=(226, 232, 246, 255), anchor="lm")

    # 主标语：两行，行距 62。字号 55 + 负字距：1024 宽的画布缩到 1/3 也还读得出来，
    # 又不会把左侧挤成一面墙
    y = copy.head_y
    for line in copy.headline:
        tracked(d, (LEFT - 1.5, y), line, face["head"], TEXT_PRIMARY + (255,), tracking=-1.1)
        y += copy.head_lh

    # 强调行：与同类应用拉开差距的一句（别人的方案多半要 Root 或电脑 ADB）
    d.text((s(LEFT - 1), s(y + 8)), copy.claim, font=face["claim"], fill=ACCENT_LIGHT + (255,))
    y += 66

    # 四个系统入口：横排小标签，兼作「不用打开应用也能换方向」的说明
    cx = LEFT
    chip_font = face["chip"]
    for label in copy.chips:
        tw = chip_font.getlength(label) / SS
        cw, ch = tw + 28, 32
        rounded(d, (cx, y + 6, cx + cw, y + 6 + ch), ch / 2,
                fill=(255, 255, 255, 20), outline=(130, 150, 210, 60), width=1.0)
        d.text((s(cx + cw / 2), s(y + 6 + ch / 2 + 0.5)), label, font=chip_font,
               fill=(206, 214, 236, 255), anchor="mm")
        cx += cw + 8

    canvas.alpha_composite(layer)


# ---------------------------------------------------------------------------
# 组装
# ---------------------------------------------------------------------------


def build(copy: Copy) -> Image.Image:
    canvas = background((W * SS, H * SS))
    face = faces(copy)
    canvas = paste_panel(canvas, copy, face, center=(742, 246), angle=-3.0)
    paste_left(canvas, copy, face)
    return canvas


def save(img: Image.Image, name: str):
    os.makedirs(OUT_DIR, exist_ok=True)
    big = os.path.join(OUT_DIR, f"{name}-2048x1000.png")
    img.convert("RGB").save(big)  # 母版，只留一份不带 alpha 的

    small = img.resize((W, H), Image.LANCZOS).convert("RGB")
    png = os.path.join(OUT_DIR, f"{name}-1024x500.png")
    jpg = os.path.join(OUT_DIR, f"{name}-1024x500.jpg")
    small.save(png)           # RGB 模式 = 24-bit，无 alpha，Play 直接收
    small.save(jpg, quality=94, subsampling=0, optimize=True)
    print(f"{png}  {os.path.getsize(png) // 1024} KB")
    print(f"{jpg}  {os.path.getsize(jpg) // 1024} KB")
    print(f"{big}  {os.path.getsize(big) // 1024} KB")


def safe_zone_diagram():
    """
    给设计/评审看的安全区示意图（不是上传素材）。

    官方只给了文字和图意、没公布像素值，这里取业界通用的保守口径：
      ① 左右各 67px：Play 卡片位按 1.778:1 显示时会被裁掉的边（剩中间 889px）；
      ② 中心 500×500：极端方形裁切时唯一 100% 存活的范围；
      ③ 正中圆：挂了预览视频时，播放按钮就盖在这里，别放关键内容。
    """
    art = build(EN).resize((W, H), Image.LANCZOS).convert("RGBA")
    ov = Image.new("RGBA", art.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    d.rectangle((0, 0, 67, H), fill=(255, 64, 96, 74))
    d.rectangle((W - 67, 0, W, H), fill=(255, 64, 96, 74))
    for x in (67, W - 67):
        d.line(((x, 0), (x, H)), fill=(255, 120, 140, 170), width=s(0.8))
    d.rectangle((256, 0, 768, H), outline=(255, 206, 84, 200), width=s(1.2))
    r = 46
    d.ellipse((512 - r, 250 - r, 512 + r, 250 + r), fill=(0, 0, 0, 120),
              outline=(255, 206, 84, 220), width=s(1.2))
    d.line((528, 236, 552, 250), fill=(255, 206, 84, 240), width=s(2.4))
    d.line((528, 264, 552, 250), fill=(255, 206, 84, 240), width=s(2.4))

    caption_h = 116
    out = Image.new("RGB", (W, H + caption_h), (16, 20, 34))
    out.paste(Image.alpha_composite(art, ov).convert("RGB"), (0, 0))
    cd = ImageDraw.Draw(out)
    f = F("NotoSansSC-Regular.ttf", 14)
    legend = [
        ("■ 两侧各 67px：卡片位按 1.778:1 显示时会裁掉，只放可以裁的背景", (255, 120, 140)),
        ("□ 中心 500×500：极端方形裁切下唯一 100% 存活的范围", (255, 206, 84)),
        ("▶ 正中圆：挂预览视频时播放按钮盖在这里，不放关键内容", (255, 206, 84)),
    ]
    y = H + 18
    for txt, color in legend:
        cd.text((20, y), txt[:2], font=f, fill=color)
        cd.text((52, y), txt[2:], font=f, fill=(196, 204, 224))
        y += 27
    path = os.path.join(OUT_DIR, "feature-graphic-safe-zones.png")
    out.save(path)
    print(path)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--preview", action="store_true", help="只出一张英文预览")
    args = ap.parse_args()
    if args.preview:
        os.makedirs(OUT_DIR, exist_ok=True)
        img = build(EN).resize((W, H), Image.LANCZOS).convert("RGB")
        img.save(os.path.join(OUT_DIR, "_preview.png"))
        print(os.path.join(OUT_DIR, "_preview.png"))
        return
    save(build(EN), "feature-graphic-en")
    save(build(ZH), "feature-graphic-zh")
    safe_zone_diagram()


if __name__ == "__main__":
    main()
