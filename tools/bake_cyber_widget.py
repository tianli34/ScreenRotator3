#!/usr/bin/env python3
"""烘焙赛博朋克风格小部件的位图素材（nine-patch + 柔光）。

Glance / RemoteViews 只摆得下现成的 Drawable，画不了描边渐变、模糊光晕、切角、走线这些效果，
所以把「底板 / 选中下划线 / 图标柔光」在离屏位图上画好，交给 ImageView 去拉伸：

  - widget_cyber_panel.9.png      HUD 底板：半透明深色玻璃 + 青→紫→洋红霓虹描边 + 45° 切角
                                  + 内层发丝线 + 顶部贯穿走线 + 右下角数据刻度。
                                  九宫格：四角各固定 20dp（切角与装饰都在里面），中间 16dp 可拉伸，
                                  中段只有渐变底色与直线描边，横竖拉伸都不会露出变形痕迹；
                                  最小可渲染尺寸 40dp（1×1 宿主实测量级 48–76dp）。
  - widget_cyber_underline.9.png  选中态下划线：青色霓虹线 + 上下柔光，九宫格只横向拉伸。
  - widget_cyber_glow.png         选中图标背后的径向柔光（方形，不拉伸，按 38dp 铺开）。

素材都按 xxhdpi（1dp = 3px）绘制：nine-patch 的切角、描边、圆角在设备上按密度换算成 dp，
2.75x / 3x / 4x 屏上都是同样的 dp 尺寸。改色只动下面的调色板。

用法：`python tools/bake_cyber_widget.py`（只写资源文件，不参与构建；依赖 Pillow + numpy）。
"""
import os

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
OUT = os.path.join(ROOT, "app", "src", "main", "res", "drawable-xxhdpi")

PX_PER_DP = 3.0     # xxhdpi：1dp = 3px
SS = 4              # 超采样：先在 12px/dp 上画，最后块平均降采样回 3px/dp


def px(dp):
    """超采样画布上的像素坐标（1dp = 3px × SS）。"""
    return dp * PX_PER_DP * SS


def fx(dp):
    """成品图上的像素坐标（1dp = 3px）。"""
    return int(round(dp * PX_PER_DP))


# ---------------------------------------------------------------------------
# 调色板：单一来源，改色只动这里
# ---------------------------------------------------------------------------
CYAN = (98, 246, 255)
VIOLET = (154, 107, 255)
MAGENTA = (255, 98, 214)
INK_TOP = (12, 19, 33, 236)      # 底板顶部：深靛蓝黑，留一点壁纸透出
INK_BOTTOM = (6, 10, 20, 240)     # 底板底部：更黑更实，但不至于变成死黑
RIM_ALPHA = 0.92
TICK_ALPHA = 0.62

# 底板几何（dp）
PANEL_DP = 56.0          # 九宫格基准边长：四角 20dp 固定 + 中间 16dp 可拉伸
CORNER_DP = 20.0
CHAMFER_DP = 12.0        # 45° 切角长度
CHAMFER_SOFT_DP = 1.6    # 切角顶点磨圆的量（模糊 + 阈值）
RIM_DP = 1.1
HAIRLINE_INSET_DP = 3.2
TRACE_Y_DP = 7.0
TRACE_W_DP = 0.7
TICK_W_DP = 1.0
TICK_H_DP = 4.4
TICK_GAP_DP = 2.4


# ---------------------------------------------------------------------------
# 基础工具
# ---------------------------------------------------------------------------
def norm(rgb):
    """0..255 的调色板颜色 → 0..1 的浮点色。"""
    return np.asarray(rgb, np.float32) / 255.0


def over(dst, src_rgb, src_a):
    """src 叠到 dst 之上（源色 0..255，dst 是 0..1 的 (h, w, 4)）。"""
    src = norm(src_rgb)
    a = np.clip(src_a, 0.0, 1.0)[..., None]
    dst_rgb = dst[..., :3]
    dst_a = dst[..., 3:4]
    out_a = a + dst_a * (1 - a)
    safe = np.maximum(out_a, 1e-6)
    rgb = (src * a + dst_rgb * dst_a * (1 - a)) / safe
    dst[..., :3] = rgb
    dst[..., 3:4] = out_a
    return dst


def blank(w, h):
    return np.zeros((h, w, 4), dtype=np.float32)


def mask_round_rect(size_wh, inset, radius):
    w, h = size_wh
    m = Image.new("L", (w, h), 0)
    ImageDraw.Draw(m).rounded_rectangle(
        [inset, inset, w - 1 - inset, h - 1 - inset], radius=radius, fill=255
    )
    return np.asarray(m, dtype=np.float32) / 255.0


def chamfer_points(w, h, c):
    return [(c, 0), (w - c, 0), (w, c), (w, h - c),
            (w - c, h), (c, h), (0, h - c), (0, c)]


def mask_chamfer_rect(w, h, chamfer, soft):
    """45° 切角矩形遮罩：先用二值多边形画，再「模糊 + 阈值」把八个顶点磨圆一点，
    斜边交接处不会像刀切一样锐利。"""
    m = Image.new("L", (w, h), 0)
    ImageDraw.Draw(m).polygon(chamfer_points(w, h, chamfer), fill=255)
    if soft > 0:
        m = m.filter(ImageFilter.GaussianBlur(soft)).point(lambda v: 255 if v > 127 else 0)
    return np.asarray(m, dtype=np.float32) / 255.0


def diag_gradient(w, h):
    """左上 → 右下的对角渐变参数 t（0..1）。"""
    ys, xs = np.mgrid[0:h, 0:w]
    return (xs / max(1, w - 1) + ys / max(1, h - 1)) / 2.0


def gradient_rgb(t):
    """t: 0 → 青, 0.52 → 紫, 1 → 洋红。"""
    stops = [(0.0, CYAN), (0.52, VIOLET), (1.0, MAGENTA)]
    out = np.zeros(t.shape + (3,), dtype=np.float32)
    for i in range(len(stops) - 1):
        t0, c0 = stops[i]
        t1, c1 = stops[i + 1]
        seg = (t >= t0) & (t <= t1)
        local = np.clip((t - t0) / (t1 - t0), 0.0, 1.0)[..., None]
        out = np.where(
            seg[..., None],
            np.array(c0, np.float32) * (1 - local) + np.array(c1, np.float32) * local,
            out,
        )
    return out


def downsample(arr, size_wh):
    """预乘后块平均降采样，避免半透明边缘发暗。"""
    h, w = arr.shape[:2]
    tw, th = size_wh
    alpha = arr[..., 3]
    premul = np.concatenate([arr[..., :3] * alpha[..., None], alpha[..., None]], axis=2)
    chans = [
        premul[..., c].reshape(th, h // th, tw, w // tw).mean(axis=(1, 3)) for c in range(4)
    ]
    a = np.clip(chans[3], 0, 1)
    rgb = np.where(
        a[..., None] > 1e-6, np.stack(chans[:3], -1) / np.maximum(a[..., None], 1e-6), 0
    )
    out = np.clip(np.concatenate([rgb, a[..., None]], axis=2), 0, 1)
    return (out * 255.0 + 0.5).astype(np.uint8)


# ---------------------------------------------------------------------------
# 1. HUD 底板
# ---------------------------------------------------------------------------
def build_panel():
    w = h = int(px(PANEL_DP))
    canvas = blank(w, h)

    # 底板本体：竖向渐变（深靛蓝 → 近黑）
    ys = np.linspace(0.0, 1.0, h, dtype=np.float32)[:, None]
    top, bottom = norm(INK_TOP[:3]), norm(INK_BOTTOM[:3])
    rgb = np.repeat(top * (1 - ys[..., None]) + bottom * ys[..., None], w, axis=1)
    fill_alpha = np.repeat(
        (INK_TOP[3] / 255.0) * (1 - ys) + (INK_BOTTOM[3] / 255.0) * ys, w, axis=1
    )
    outer = mask_chamfer_rect(w, h, px(CHAMFER_DP), px(CHAMFER_SOFT_DP))
    canvas = over(canvas, rgb * 255.0, fill_alpha * outer)

    # 内部氛围光：左上青、右下洋红（很淡，避免底板成为一块死黑）
    yy, xx = np.mgrid[0:h, 0:w]
    for (cx, cy, rad, color, a) in (
        (0.16 * w, 0.05 * h, 0.85 * w, CYAN, 0.10),
        (0.95 * w, 1.02 * h, 0.80 * w, MAGENTA, 0.085),
    ):
        d = np.sqrt((xx - cx) ** 2 + (yy - cy) ** 2) / rad
        canvas = over(canvas, color, np.clip(1 - d, 0, 1) ** 1.8 * a * outer)

    # 顶部内侧高光：一条极淡白线，撑起玻璃质感
    hl = np.zeros((h, w), np.float32)
    hl[int(px(1.5)):int(px(1.5)) + max(1, int(px(0.4))), int(px(14)):int(w - px(14))] = 0.075
    canvas = over(canvas, (255, 255, 255), hl * outer)

    # 霓虹描边：沿切角矩形的轮廓走一圈，左下青 → 右上洋红
    rim_img = Image.new("L", (w, h), 0)
    pts = chamfer_points(w, h, px(CHAMFER_DP))
    ImageDraw.Draw(rim_img).line(
        pts + [pts[0]], fill=255, width=int(round(px(RIM_DP))), joint="curve"
    )
    rim = np.clip(np.asarray(rim_img, np.float32) / 255.0, 0, 1) * outer
    rim_rgb = gradient_rgb(diag_gradient(w, h))
    canvas = over(canvas, rim_rgb, rim * RIM_ALPHA)
    bloom = np.asarray(rim_img.filter(ImageFilter.GaussianBlur(px(1.9))), np.float32) / 255.0
    canvas = over(canvas, rim_rgb, np.clip(bloom * 1.2, 0, 1) * outer * 0.34)

    # 内层发丝线：往内缩 3.2dp 再描一圈极细的青色线，做出「双层边框」的 HUD 感
    hair_img = Image.new("L", (w, h), 0)
    cx0, cy0 = w / 2.0, h / 2.0
    k = 1 - px(HAIRLINE_INSET_DP) / (w / 2.0)
    hp = [(cx0 + (x - cx0) * k, cy0 + (y - cy0) * k) for x, y in pts]
    ImageDraw.Draw(hair_img).line(
        hp + [hp[0]], fill=255, width=max(1, int(round(px(0.5)))), joint="curve"
    )
    canvas = over(canvas, CYAN, (np.asarray(hair_img, np.float32) / 255.0) * 0.16)

    # 顶部贯穿走线：横跨可拉伸区，宽度拉伸后自然变成一条长灯带
    trace = Image.new("L", (w, h), 0)
    ty = px(TRACE_Y_DP)
    ImageDraw.Draw(trace).line(
        [(px(20), ty), (w - px(20), ty)],
        fill=255,
        width=max(1, int(round(px(TRACE_W_DP)))),
    )
    trace_mask = np.asarray(trace, np.float32) / 255.0
    trace_glow = np.asarray(trace.filter(ImageFilter.GaussianBlur(px(1.4))), np.float32) / 255.0
    canvas = over(canvas, CYAN, trace_glow * 0.35)
    canvas = over(canvas, (150, 250, 255), trace_mask * 0.45)

    # 走线两端的小端子：画在固定角里，横向拉伸时不会跟着变形
    caps = Image.new("L", (w, h), 0)
    cd = ImageDraw.Draw(caps)
    cap_w, cap_h = px(1.6), px(2.4)
    for x in (px(20) - px(3.9), w - px(20) + px(2.3)):
        cd.rounded_rectangle([x, ty - cap_h / 2, x + cap_w, ty + cap_h / 2],
                             radius=px(0.5), fill=255)
    caps_mask = np.asarray(caps, np.float32) / 255.0
    canvas = over(canvas, (168, 252, 255), caps_mask * 0.50)

    # 数据刻度：右下角三条竖线（HUD 装饰）
    ticks = Image.new("L", (w, h), 0)
    td = ImageDraw.Draw(ticks)
    tw, th, gap = px(TICK_W_DP), px(TICK_H_DP), px(TICK_GAP_DP)
    base_x, base_y = w - px(8.0), h - px(11.0)
    for k2 in range(3):
        x = base_x - k2 * (tw + gap)
        td.rounded_rectangle([x - tw, base_y, x, base_y + th], radius=tw / 2.0, fill=255)
    tick_mask = np.asarray(ticks, np.float32) / 255.0
    tick_glow = np.asarray(ticks.filter(ImageFilter.GaussianBlur(px(1.6))), np.float32) / 255.0
    canvas = over(canvas, MAGENTA, tick_glow * 0.50)
    canvas = over(canvas, (255, 186, 238), tick_mask * TICK_ALPHA)

    return downsample(canvas, (fx(PANEL_DP), fx(PANEL_DP)))


# ---------------------------------------------------------------------------
# 2. 选中态下划线
# ---------------------------------------------------------------------------
UL_W_DP = 64.0
UL_H_DP = 6.0


def build_underline():
    w, h = int(px(UL_W_DP)), int(px(UL_H_DP))
    canvas = blank(w, h)
    line_w = px(1.6)
    cy = h / 2.0
    x0, x1 = px(5.0), w - px(5.0)

    # 底座：很淡的横线，未点亮区域也有一点 HUD 结构
    track = Image.new("L", (w, h), 0)
    ImageDraw.Draw(track).rounded_rectangle(
        [x0, cy - px(0.3), x1, cy + px(0.3)], radius=px(0.3), fill=255
    )
    canvas = over(canvas, CYAN, np.asarray(track, np.float32) / 255.0 * 0.10)

    bar = Image.new("L", (w, h), 0)
    ImageDraw.Draw(bar).rounded_rectangle(
        [x0, cy - line_w / 2, x1, cy + line_w / 2], radius=line_w / 2, fill=255
    )
    bar_mask = np.asarray(bar, np.float32) / 255.0

    # 两端更亮一点（灯管端头）
    yy, xx = np.mgrid[0:h, 0:w]
    span = max(1.0, x1 - x0)
    edge = np.clip(1.0 - np.minimum(xx - x0, x1 - xx) / (0.30 * span), 0, 1) ** 1.6
    bright = 0.70 + 0.30 * edge

    glow = np.asarray(bar.filter(ImageFilter.GaussianBlur(px(1.5))), np.float32) / 255.0
    canvas = over(canvas, CYAN, glow * 0.72)
    canvas = over(canvas, (150, 252, 255), bar_mask * bright)
    return downsample(canvas, (fx(UL_W_DP), fx(UL_H_DP)))


# ---------------------------------------------------------------------------
# 3. 选中图标背后的柔光（方形，不拉伸）
# ---------------------------------------------------------------------------
GLOW_DP = 40.0


def build_glow():
    n = int(px(GLOW_DP))
    yy, xx = np.mgrid[0:n, 0:n]
    c = (n - 1) / 2.0
    r = np.sqrt((xx - c) ** 2 + (yy - c) ** 2) / (n / 2.0)
    core = np.clip(1.0 - r / 0.60, 0, 1) ** 2.4
    halo = np.clip(1.0 - r, 0, 1) ** 3.4
    alpha = np.clip(core * 0.40 + halo * 0.24, 0, 1)
    canvas = blank(n, n)
    canvas = over(canvas, CYAN, alpha)
    return downsample(canvas, (fx(GLOW_DP), fx(GLOW_DP)))


# ---------------------------------------------------------------------------
# 写出：普通 PNG / nine-patch PNG
# ---------------------------------------------------------------------------
def save_png(name, arr):
    path = os.path.join(OUT, name)
    img = Image.fromarray(arr, "RGBA")
    img.save(path, format="PNG", optimize=True)
    print(f"{name}: {img.width}x{img.height}, {os.path.getsize(path) / 1024:.1f} KB")


def save_ninepatch(name, arr, h_stretch, v_stretch):
    """加 1px 标记边框：上边黑 = 横向可拉伸列，左边黑 = 竖向可拉伸行。

    标记区只允许纯黑（不透明）与纯透明两种像素，出现半透明像素 aapt2 会报错。
    """
    img = Image.fromarray(arr, "RGBA")
    w, h = img.size
    out = Image.new("RGBA", (w + 2, h + 2), (0, 0, 0, 0))
    out.paste(img, (1, 1))
    marker = Image.new("RGBA", (w + 2, h + 2), (0, 0, 0, 0))
    md = ImageDraw.Draw(marker)
    black = (0, 0, 0, 255)
    x0, x1 = h_stretch
    y0, y1 = v_stretch
    md.line([(1 + x0, 0), (1 + x1 - 1, 0)], fill=black)
    md.line([(0, 1 + y0), (0, 1 + y1 - 1)], fill=black)
    out = Image.alpha_composite(out, marker)
    path = os.path.join(OUT, name)
    out.save(path, format="PNG", optimize=True)
    print(f"{name}: {out.width}x{out.height}, {os.path.getsize(path) / 1024:.1f} KB")


def main():
    os.makedirs(OUT, exist_ok=True)

    panel = build_panel()
    pw, ph = panel.shape[1], panel.shape[0]
    save_ninepatch(
        "widget_cyber_panel.9.png",
        panel,
        h_stretch=(fx(CORNER_DP), pw - fx(CORNER_DP)),
        v_stretch=(fx(CORNER_DP), ph - fx(CORNER_DP)),
    )

    underline = build_underline()
    uw, uh = underline.shape[1], underline.shape[0]
    # 左右各 8dp 固定（保住灯管端头）+ 中间可拉伸；竖向固定 2dp：实际展示高度取 6dp，竖向上不缩放
    save_ninepatch(
        "widget_cyber_underline.9.png",
        underline,
        h_stretch=(fx(8.0), uw - fx(8.0)),
        v_stretch=(fx(2.0), uh - fx(2.0)),
    )

    save_png("widget_cyber_glow.png", build_glow())


if __name__ == "__main__":
    main()
