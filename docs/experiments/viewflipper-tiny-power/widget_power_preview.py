#!/usr/bin/env python3
"""把 app/src/main/res 里真正生成的 vector XML 光栅化，再按 @layout/widget_tiny_power_*
的实际层级与 Animation 参数合成一段可播放的预览（GIF）和一张状态拼图（PNG）。

为什么要按「层级 + 插值器」重算，而不是把几张图排一排：预览必须能看出*它是怎么动的* ——
呼吸是两张辉光图交叉淡入淡出（下层），点亮 / 熄灭是 ViewFlipper 翻页时新旧两页同时缩放淡入淡出，
这两件事都得真的合成出来才看得见。预览读的是仓库里的 XML、不是另画一份，所以不会和真机跑偏。

只依赖 Pillow：`pip install --break-system-packages pillow`
用法：`python3 tools/widget_power_preview.py [输出目录]`
"""
import math
import os
import re
import sys
import xml.etree.ElementTree as ET

from PIL import Image, ImageDraw

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
DRAWABLE = os.path.join(ROOT, "app", "src", "main", "res", "drawable")
NS = "{http://schemas.android.com/apk/res/android}"

SS = 6                  # 光栅化放大倍数（56dp → 336px），下采样后边缘才干净
BOX = 56
PX = BOX * SS

NUM = re.compile(r"-?\d+(?:\.\d+)?")

# 与 values/colors.xml、values-night/colors.xml 对齐：辉光（glow）两个主题都是白的。
LIGHT = dict(primary="#6750A4", on="#FFFFFF", surface="#E7E0EC", off="#49454F", glow="#FFFFFF")
NIGHT = dict(primary="#D0BCFF", on="#381E72", surface="#49454F", off="#CAC4D0", glow="#FFFFFF")


# ---------------------------------------------------------------- 光栅化矢量图

def rgba(s, a=1.0):
    s = s.lstrip("#")
    return (int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16), int(round(255 * a)))


def parse(name):
    root = ET.parse(os.path.join(DRAWABLE, name + ".xml")).getroot()
    for path in root.iter("path"):
        yield dict(
            d=path.get(NS + "pathData"),
            fill=path.get(NS + "fillColor"),
            alpha=float(path.get(NS + "fillAlpha", "1")),
            stroke=path.get(NS + "strokeWidth"),
            salpha=float(path.get(NS + "strokeAlpha", "1")),
            cap=path.get(NS + "strokeLineCap", "butt"),
        )


def shape_mask(path):
    """把一条 path 画成 8 位遮罩（255 = 完全覆盖），只处理本生成器写出的三种 path。"""
    d = path["d"]
    m = Image.new("L", (PX, PX), 0)
    dr = ImageDraw.Draw(m)
    if path["fill"]:
        start = NUM.findall(d.split("A")[0])
        r = float(re.findall(r"A(-?[\d.]+),", d)[0])
        cx, cy = float(start[0]), float(start[1]) + r
        dr.ellipse([(cx - r) * SS, (cy - r) * SS, (cx + r) * SS, (cy + r) * SS], fill=255)
        return m, path["alpha"]
    if "L" in d:
        seg = [float(x) for x in NUM.findall(d)]
        x, y0, y1 = seg[0], seg[1], seg[3]
        w = float(path["stroke"])
        dr.line([x * SS, y0 * SS, x * SS, y1 * SS], fill=255, width=int(round(w * SS)))
        if path["cap"] == "round":
            for y in (y0, y1):
                rad = w / 2 * SS
                dr.ellipse([x * SS - rad, y * SS - rad, x * SS + rad, y * SS + rad], fill=255)
        return m, path["salpha"]
    # 圆弧：两个端点 + 半径反推圆心，再按顶部缺口切掉一段楔形
    nums = [float(x) for x in NUM.findall(d)]
    x0, y0, r = nums[0], nums[1], nums[2]
    x1, y1 = nums[-2], nums[-1]
    mx, my = (x0 + x1) / 2, (y0 + y1) / 2
    dx, dy = x1 - x0, y1 - y0
    half_chord = math.hypot(dx, dy)
    h = math.sqrt(max(0.0, r * r - (half_chord / 2) ** 2))
    nx, ny = -dy / half_chord, dx / half_chord
    c1, c2 = (mx + nx * h, my + ny * h), (mx - nx * h, my - ny * h)
    cx, cy = c1 if c1[1] > c2[1] else c2
    w = float(path["stroke"])
    dr.ellipse([(cx - r) * SS, (cy - r) * SS, (cx + r) * SS, (cy + r) * SS],
               outline=255, width=int(round(w * SS)))
    a0 = math.atan2(y0 - cy, x0 - cx)
    a1 = math.atan2(y1 - cy, x1 - cx)
    gap = math.radians(360 - math.degrees((a1 - a0) % (2 * math.pi)))
    half = gap / 2
    far = PX * 2
    dr.polygon([(cx * SS, cy * SS),
                (cx * SS + far * math.sin(-half), cy * SS - far * math.cos(-half)),
                (cx * SS + far * math.sin(half), cy * SS - far * math.cos(half))], fill=0)
    return m, path["salpha"]


_CACHE = {}


def picture(name, ink):
    """一张 vector 的 RGBA 图像（按给定墨色上色），逐条 path 顺序叠上去。"""
    key = (name, ink)
    if key in _CACHE:
        return _CACHE[key]
    img = Image.new("RGBA", (PX, PX), tuple(ink[:3]) + (0,))
    for path in parse(name):
        mask, a = shape_mask(path)
        if a <= 0:
            continue
        if a < 1:
            mask = mask.point(lambda v, a=a: int(v * a))
        # 每个图元都是一整块同色 + 自己的不透明度遮罩，按 source-over 叠上去。
        # 不能用 Image.paste(..., mask)：它会把 RGB 也按遮罩乘一遍，
        # 半透明的辉光会因此变成灰色（浅色主题下看不出，深色主题下就成了脏影子）。
        layer = Image.new("RGBA", (PX, PX), tuple(ink[:3]) + (0,))
        layer.putalpha(mask)
        img.alpha_composite(layer)
    _CACHE[key] = img
    return img


# ---------------------------------------------------------------- 层级合成

def scaled(img, factor):
    if abs(factor - 1.0) < 1e-4:
        return img
    w = max(1, int(round(PX * factor)))
    small = img.resize((w, w), Image.LANCZOS)
    out = Image.new("RGBA", (PX, PX), (0, 0, 0, 0))
    off = (PX - w) // 2          # View 动画的 pivot 是 50%/50%，也就是这个方块的正中
    out.alpha_composite(small, (off, off))
    return out


def faded(img, alpha):
    if alpha >= 0.999:
        return img
    if alpha <= 0.001:
        return None
    out = img.copy()
    out.putalpha(img.getchannel("A").point(lambda v, a=alpha: int(round(v * a))))
    return out


def stack(layers):
    out = Image.new("RGBA", (PX, PX), (0, 0, 0, 0))
    for img in layers:
        if img is not None:
            out.alpha_composite(img)
    return out


def tile(inner, bg, radius=16):
    t = Image.new("RGBA", (PX, PX), (0, 0, 0, 0))
    ImageDraw.Draw(t).rounded_rectangle([0, 0, PX - 1, PX - 1], radius=radius * SS, fill=bg)
    t.alpha_composite(inner, (0, 0))
    return t


# ---------------------------------------------------------------- 插值器（与 XML 里声明的一致）

def accel_decel(x):
    return 2 * x * x if x < 0.5 else 1 - (-2 * x + 2) ** 2 / 2


def decel_cubic(x):
    return 1 - (1 - x) ** 3


def accel_cubic(x):
    return x ** 3


def overshoot(x, tension=2.0):
    return (x - 1) ** 2 * ((tension + 1) * (x - 1) + tension) + 1


def clamp01(x):
    return 0.0 if x < 0 else (1.0 if x > 1 else x)


# ---------------------------------------------------------------- 场景

BREATH_FLIP_MS = 1200     # layout 里的 flipInterval
BREATH_FADE_MS = 1150     # @anim/widget_tiny_power_fade_in/out 的 duration
IGNITE_SCALE_MS, IGNITE_ALPHA_MS, IGNITE_OUT_MS = 400, 320, 180
RELEASE_SCALE_MS, RELEASE_ALPHA_MS, RELEASE_OUT_MS = 360, 300, 220
POP_LEN_MS = 400          # 预览里一段过渡的时长（比动画本身略长，留出收尾）


def off_frame(pal):
    return tile(stack([picture("ic_power_standby", rgba(pal["off"]))]), rgba(pal["surface"]))


def lit_layers(pal):
    """呼吸布局的核心叠法：辉光在下、字形在上（两个 ImageView，按 xml 顺序）。"""
    return [
        picture("widget_tiny_power_glow", rgba(pal["glow"])),
        picture("ic_power_on", rgba(pal["on"])),
    ]


def on_steady_frame(pal):
    """呼吸最亮的那一刻（= 点亮过渡的落点）。"""
    return tile(stack(lit_layers(pal)), rgba(pal["primary"]))


def ignite_frame(pal, t_ms):
    """widget_tiny_power_ignite：第 0 页细笔画放大淡出，第 1 页「满辉光 + 粗笔画」鼓出来。"""
    out_a = 1 - decel_cubic(clamp01(t_ms / IGNITE_OUT_MS))
    out_s = 1 + 0.26 * decel_cubic(clamp01(t_ms / 320))
    in_a = decel_cubic(clamp01(t_ms / IGNITE_ALPHA_MS))
    in_s = 0.60 + 0.40 * overshoot(clamp01(t_ms / IGNITE_SCALE_MS))
    page1 = stack(lit_layers(pal))
    return tile(stack([
        faded(scaled(picture("ic_power_standby", rgba(pal["on"])), out_s), out_a),
        faded(scaled(page1, in_s), in_a),
    ]), rgba(pal["primary"]))


def release_frame(pal, t_ms):
    """widget_tiny_power_release：第 0 页余晖收拢淡出，第 1 页细笔画从 0.88 倍落下。"""
    out_a = 1 - decel_cubic(clamp01(t_ms / RELEASE_OUT_MS))
    out_s = 1 - 0.28 * accel_cubic(clamp01(t_ms / 320))
    in_a = decel_cubic(clamp01(t_ms / RELEASE_ALPHA_MS))
    in_s = 0.90 + 0.10 * overshoot(clamp01(t_ms / RELEASE_SCALE_MS))
    page0 = stack([
        picture("widget_tiny_power_glow_after", rgba(pal["glow"])),
        picture("ic_power_on", rgba(pal["off"])),
    ])
    return tile(stack([
        faded(scaled(page0, out_s), out_a),
        faded(scaled(picture("ic_power_standby", rgba(pal["off"])), in_s), in_a),
    ]), rgba(pal["surface"]))


def breath_frame(pal, t_ms):
    """widget_tiny_power_breath：两层辉光交叉淡入淡出，粗笔画字形始终静止盖在上面。"""
    half = int(t_ms // BREATH_FLIP_MS)
    phase = clamp01((t_ms - half * BREATH_FLIP_MS) / BREATH_FADE_MS)
    k = accel_decel(phase)
    full_first = half % 2 == 0            # 第 0 页先出场，之后每翻一次换向
    a_full = 1 - k if full_first else k
    a_low = k if full_first else 1 - k
    return tile(stack([
        faded(picture("widget_tiny_power_glow", rgba(pal["glow"])), a_full),
        faded(picture("widget_tiny_power_glow_low", rgba(pal["glow"])), a_low),
        picture("ic_power_on", rgba(pal["on"])),
    ]), rgba(pal["primary"]))


def scene(duration_ms=7400):
    """关闭 → 点亮 → 呼吸两轮 → 熄灭 → 关闭，返回 [(t_ms, 阶段)]。"""
    out, t = [], 0
    out.append((t, "off")); t += 700
    for i in range(0, POP_LEN_MS + 1, 25):
        out.append((t, ("ignite", i))); t += 25
    for i in range(0, BREATH_FLIP_MS * 4, 40):          # 两轮（4 次翻页）
        out.append((t, ("breath", i))); t += 40
    for i in range(0, POP_LEN_MS + 1, 25):
        out.append((t, ("release", i))); t += 25
    out.append((t, "off")); t += 900
    return out, t


def render_frame(pal, phase):
    if phase == "off":
        return off_frame(pal)
    kind, t = phase
    return {"ignite": ignite_frame, "breath": breath_frame, "release": release_frame}[kind](pal, t)


def cell(pal, phase, size):
    return render_frame(pal, phase).convert("RGB").resize((size, size), Image.LANCZOS)


def gif(out_path, size=150, pad=10, bg=(22, 22, 26)):
    timeline, total = scene()
    frames, durations = [], []
    for i, (t, phase) in enumerate(timeline):
        nxt = timeline[i + 1][0] if i + 1 < len(timeline) else total
        dur = max(20, nxt - t)
        frame = Image.new("RGB", (2 * (size + pad) + pad, size + 2 * pad), bg)
        frame.paste(cell(LIGHT, phase, size), (pad, pad))
        frame.paste(cell(NIGHT, phase, size), (pad + size + pad, pad))
        frames.append(frame)
        durations.append(dur)
    frames[0].save(out_path, save_all=True, append_images=frames[1:], duration=durations,
                   loop=0, dispose=2, optimize=True)
    return len(frames), sum(durations)


def _font(size):
    from PIL import ImageFont
    for path in ("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
                 "/System/Library/Fonts/Supplemental/Arial.ttf"):
        try:
            return ImageFont.truetype(path, size)
        except OSError:
            continue
    return ImageFont.load_default()


def sheet(out_path, size=168, pad=18, title_h=128):
    """状态拼图：每种状态一列，上排浅色、下排深色。文字用英文 —— 系统里没有中文字体时会糊成方块。"""
    cols = [
        ("OFF", "off"),
        ("IGNITE 1/3", ("ignite", 130)),
        ("IGNITE 3/3", ("ignite", 320)),
        ("ON / glow max", ("breath", 0)),
        ("ON / glow min", ("breath", BREATH_FLIP_MS)),
        ("RELEASE 1/2", ("release", 160)),
        ("RELEASE end", ("release", 400)),
    ]
    w = len(cols) * (size + pad) + pad
    h = title_h + 2 * (size + pad) + pad
    img = Image.new("RGB", (w, h), (26, 26, 30))
    dr = ImageDraw.Draw(img)
    font, small = _font(17), _font(15)
    dr.text((pad, 24), "1x1 widget power glyph", font=_font(26), fill=(
        240, 240, 245))
    dr.text((pad, 66),
            "light row: onPrimary ink on primary / offSurface ink on surfaceVariant  ·  "
            "night row: the glow stays white", font=small, fill=(150, 150, 160))
    for r, (pal, name) in enumerate(((LIGHT, "LIGHT"), (NIGHT, "NIGHT"))):
        y0 = title_h + r * (size + pad)
        dr.text((pad, y0 - 24), name, font=small, fill=(150, 150, 160))
        for c, (label, phase) in enumerate(cols):
            x = pad + c * (size + pad)
            img.paste(cell(pal, phase, size), (x, y0))
            if r == 0:
                dr.text((x, y0 - 24), label, font=font, fill=(205, 205, 215))
    img.save(out_path)
    return img.size


if __name__ == "__main__":
    out_dir = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
        ROOT, ".workbuddy", "screenshots", "2026-12-30-widget-power")
    os.makedirs(out_dir, exist_ok=True)
    frames, total = gif(os.path.join(out_dir, "power-breathe.gif"))
    print("gif:", frames, "帧,", total, "ms")
    print("sheet:", sheet(os.path.join(out_dir, "preview-sheet.png")))
    print("out:", out_dir)
