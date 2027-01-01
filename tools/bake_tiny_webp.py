#!/usr/bin/env python3
"""把 1×1 小部件的电源符号素材烘焙成 WebP 动图（animated-image 通道用）。

素材来自 b721de0 的矢量帧方案（tools/widget_power_frames.py）：
  - 关闭态（待机）细笔画电源符号；开启态同一枚符号变粗 + 24 层同心实心圆叠出的径向辉光；
  - 呼吸 20 帧 × 120ms（一轮 2.4s）；点亮 / 熄灭各有一组带弹性缩放的关键帧。

那套矢量帧本身没问题，卡住的是「ProgressBar + animation-list」的驱动方式（真机上
AnimationDrawable 不会被 start，停在第 1 帧）。这里把同样的几何与关键帧在离屏位图上
重算一遍，直接烘成 WebP 动图，交给 Glance 的 <animated-image>（AnimatedImageDrawable，
RenderThread 自驱）播放，运行时仍由 ColorFilter.tint 上动态色。

仓库里生成的资源（app/src/main/res/drawable-nodpi/）：
  - widget_tiny_breath.webp           开启态呼吸辉光循环（20 帧 × 120ms，loop，**只含辉光不含字形**）
  - widget_tiny_on_glyph_fade.webp    开 → 关：旧开启图标收束淡出（720ms one-shot）
  - widget_tiny_off_glyph_fade.webp   关 → 开：旧待机图标收束淡出（720ms one-shot）
  - widget_tiny_glow_static.webp      应用内 / 小部件选择器静态预览的辉光（一帧，同样不含字形）

全部是「白 + alpha」的 RGBA，颜色由使用处的 tint 给出，因此 Material You 动态取色不受影响。

注意：呼吸循环与静态辉光里**不再画字形**——粗笔画的开启态电源符号改由矢量 `ic_power_standby_on` 叠在
辉光之上。位图字形在桌面上要被 ImageView 从 224px 缩到约 118px（43dp × 2.75），双线性采样没有 mipmap，
圆弧边缘会出现阶梯状毛刺，每帧字形的 2.2% 呼吸缩放还会让边缘抖动；矢量则由系统按实际屏幕尺寸重画，
和 2×1 / 4×1 的图标一样干净。

用法：`python tools/bake_tiny_webp.py`（只写资源文件，不参与构建；依赖 Pillow + numpy）。
"""
import math
import os

import numpy as np
from PIL import Image, ImageDraw

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
OUT = os.path.join(ROOT, "app", "src", "main", "res", "drawable-nodpi")

# ---------------------------------------------------------------------------
# 几何与关键帧参数：与 b721de0 的 tools/widget_power_frames.py 保持一致。
# viewport 56×56，1 单位 = 1dp，正好铺满 1×1 小部件的 56dp 圆角方块。
# ---------------------------------------------------------------------------
BOX = 56                # viewport 边长（dp）
CX = 28.0               # 左右居中
CY = 28.4               # 圆环圆心：字形包围盒中心落在 28 上
OUTER = 13.4            # 圆环外缘半径（开关两态一致）
GAP_DEG = 54.0          # 顶部缺口角度
ON_STROKE = 3.6         # 开启态笔画
OFF_STROKE = 2.2        # 关闭态笔画
GLOW_CY = 28.0          # 光晕 / 缩放圆心（字形包围盒中心）
BREATH_FRAMES = 20      # 一轮呼吸的帧数
BREATH_FRAME_MS = 120   # 每帧时长 → 一轮 2.4s
# 下面三项是烘焙器新增的：b721de0 用 56dp 矢量（ProgressBar 直接画在 56dp 上），
# 现在要走位图，按 4× 输出（56dp × 4 = 224px），在 3x / 4x 屏上都不糊。
OUT_PX = 56 * 4
SUPERSAMPLE = 4         # 再超采样 4× 后按块平均降采样，得到干净的抗锯齿

GLOW_RINGS = 24         # 光晕层数：层数越多，径向过渡越细腻
GLOW_INNER = 11.5       # 最内层半径（压在字形中空区上）
GLOW_OUTER = 19.2       # 最外层半径（离 56dp 方块的边还有余量，不会被裁出直角）
GLOW_PEAK = 0.34        # 中心峰值不透明度
GLOW_SIGMA = 0.60       # 衰减形状：1.0 ≈ 线性，越小越聚拢在字形附近


def ring_radius(stroke):
    """外缘固定的前提下，笔画越粗中径越小。"""
    return OUTER - stroke / 2.0


def scaled_cy(scale):
    """缩放以字形包围盒中心为轴，而不是圆环圆心。"""
    return GLOW_CY + (CY - GLOW_CY) * scale


def glow_layers(amount):
    """叠出径向辉光的一摞实心圆：[(半径, 不透明度)]，由外到内。

    每一层的不透明度由「这一层的目标透过率」与「外层已经累计的透过率」反推，
    叠完之后整体就是一条平滑的高斯衰减曲线，而不是十几个同心圆环。
    """
    k = 0.30 + 0.70 * amount                        # 亮度随呼吸
    inner = GLOW_INNER + 0.4 * amount               # 半径也随呼吸微微扩张
    outer = GLOW_OUTER + 1.0 * amount
    span = outer - inner

    def target(r):
        x = (r - inner) / span                      # 0 = 最内（最亮），1 = 最外（几乎看不见）
        return GLOW_PEAK * k * math.exp(-((x / GLOW_SIGMA) ** 2))

    layers, survived = [], 1.0
    for i in range(GLOW_RINGS):
        r = outer - span * i / (GLOW_RINGS - 1)
        want = target(r)
        layers.append((r, max(0.0, 1.0 - (1.0 - want) / survived)))
        survived = 1.0 - want
    return layers


def breath_params(i):
    """一轮呼吸：光晕由「几乎看不见」涨到「明显柔光」，字形同步极轻微放大。"""
    b = (1 - math.cos(2 * math.pi * i / BREATH_FRAMES)) / 2
    return dict(scale=1.0 + 0.022 * b, stroke=ON_STROKE, glow=b)


# ---------------------------------------------------------------------------
# 离屏渲染：同一套几何 → 白色 + alpha 的 RGBA 位图
# ---------------------------------------------------------------------------
class FrameRenderer:
    def __init__(self, out_px=OUT_PX, ss=SUPERSAMPLE):
        self.out_px = out_px
        self.ss = ss
        self.res = out_px * ss                # 超采样画布边长（px）
        self.k = self.res / BOX               # 超采样画布上每 dp 多少 px

    def _new_mask(self):
        return Image.new("L", (self.res, self.res), 0)

    def _poly_mask(self, pts):
        m = self._new_mask()
        ImageDraw.Draw(m).polygon([(x * self.k, y * self.k) for x, y in pts], fill=255)
        return np.asarray(m, dtype=np.float32) / 255.0

    def _circle_mask(self, cx, cy, r):
        m = self._new_mask()
        x, y, rr = cx * self.k, cy * self.k, r * self.k
        ImageDraw.Draw(m).ellipse([x - rr, y - rr, x + rr, y + rr], fill=255)
        return np.asarray(m, dtype=np.float32) / 255.0

    @staticmethod
    def _over(acc, mask, alpha=1.0):
        """同色（纯白）图层按 SRC_OVER 叠加后的等效 alpha：1 - (1-A)(1-a·m)。"""
        return 1.0 - (1.0 - acc) * (1.0 - alpha * mask)

    def _arc_mask(self, scale, stroke):
        """圆环主体：外缘固定、顶部留 54° 缺口的粗弧，butt 端帽（径向平切）。"""
        r = ring_radius(stroke) * scale
        cy = scaled_cy(scale)
        w = stroke * scale
        half = math.radians(GAP_DEG / 2.0)
        a0 = -math.pi / 2 + half
        a1 = 3 * math.pi / 2 - half
        n = 240
        ang = [a0 + (a1 - a0) * i / n for i in range(n + 1)]
        outer = [(CX + (r + w / 2) * math.cos(a), cy + (r + w / 2) * math.sin(a)) for a in ang]
        inner = [(CX + (r - w / 2) * math.cos(a), cy + (r - w / 2) * math.sin(a)) for a in reversed(ang)]
        return self._poly_mask(outer + inner)

    def _stem_mask(self, scale, stroke):
        """竖杆：圆头笔画，可见顶端固定在圆环外缘上方 0.85dp。"""
        cy = scaled_cy(scale)
        w = stroke * scale
        half = w / 2.0
        top = cy - OUTER * scale - 0.85 * scale + half
        bottom = cy + 1.0 * scale
        rect = [(CX - half, top), (CX + half, top), (CX + half, bottom), (CX - half, bottom)]
        mask = self._poly_mask(rect)
        mask = self._over(mask, self._circle_mask(CX, top, half))
        mask = self._over(mask, self._circle_mask(CX, bottom, half))
        return mask

    def render(self, *, scale=1.0, stroke=ON_STROKE, glow=0.0, opacity=1.0, glyph=True):
        """一帧 → (out_px, out_px, 4) uint8 RGBA（白 + alpha）。

        glyph=False 时只烘辉光层：字形交给矢量 `ic_power_standby_on` 叠在上面（见模块开头的说明）。
        """
        acc = np.zeros((self.res, self.res), dtype=np.float32)
        if glow > 0:
            # 与矢量方案一致：由外到内逐层叠 24 个半透明实心圆
            for radius, a in glow_layers(glow):
                if a > 0.001:
                    acc = self._over(acc, self._circle_mask(CX, GLOW_CY, radius), a)
        if glyph:
            acc = self._over(acc, self._arc_mask(scale, stroke))
            acc = self._over(acc, self._stem_mask(scale, stroke))
        acc *= opacity

        # 块平均降采样（白色 + alpha 时等价于对预乘后的 RGBA 做面积平均）
        acc = acc.reshape(self.out_px, self.ss, self.out_px, self.ss).mean(axis=(1, 3))
        a8 = np.clip(np.rint(acc * 255.0), 0, 255).astype(np.uint8)
        rgba = np.empty((self.out_px, self.out_px, 4), dtype=np.uint8)
        rgba[..., :3] = 255
        rgba[..., 3] = a8
        return rgba


# ---------------------------------------------------------------------------
# 过渡淡出：沿用 0333e17 已验证的 720ms 节奏（首帧 80ms、其余 20ms 步进、末尾 340ms 透明帧），
# 字形用 b721de0 的几何：透明度按 cos 缓出，同时以 0.13 的幅度微微内收。
# ---------------------------------------------------------------------------
FADE_FRAME_MS = 20
FADE_FIRST_MS = 80
FADE_LAST_MS = 340
FADE_STEPS = 15          # 可见帧 0..15 共 16 帧（k=0 为首帧 80ms），k>=14 已经透明
FADE_HOLD_STEPS = 13.5   # 淡出在 k=13.5 时走到 0，留出尾部透明帧
FADE_SHRINK = 0.13


def fade_envelope(k):
    """第 k 帧的 (透明度, 缩放)。k 从 0 起。"""
    p = min(1.0, k / FADE_HOLD_STEPS)
    opacity = math.cos(p * math.pi / 2.0)
    scale = 1.0 - FADE_SHRINK * (p ** 2)
    return opacity, scale


def fade_frames(renderer, *, base_scale=1.0, stroke=ON_STROKE, glow=0.0):
    """生成 17 帧淡出：前 16 帧 20ms 步进（第 0 帧 80ms），末帧 340ms 全透明。"""
    frames, durations = [], []
    for k in range(17):
        opacity, shrink = fade_envelope(k)
        if k >= FADE_STEPS + 1:
            opacity = 0.0
        img = renderer.render(
            scale=base_scale * shrink,
            stroke=stroke,
            glow=glow,
            opacity=opacity,
        )
        frames.append(img)
        if k == 0:
            durations.append(FADE_FIRST_MS)
        elif k == 16:
            durations.append(FADE_LAST_MS)
        else:
            durations.append(FADE_FRAME_MS)
    return frames, durations


def save_anim(name, frames, durations, loop):
    path = os.path.join(OUT, name)
    imgs = [Image.fromarray(f, "RGBA") for f in frames]
    imgs[0].save(
        path,
        format="WEBP",
        save_all=True,
        append_images=imgs[1:],
        duration=durations,
        loop=loop,
        lossless=True,
        method=6,
    )
    print(f"{name}: {len(frames)} frames, {sum(durations)}ms, {os.path.getsize(path) / 1024:.0f} KB")


def save_static(name, frame):
    path = os.path.join(OUT, name)
    Image.fromarray(frame, "RGBA").save(path, format="WEBP", lossless=True, method=6)
    print(f"{name}: static, {os.path.getsize(path) / 1024:.0f} KB")


def main():
    os.makedirs(OUT, exist_ok=True)
    r = FrameRenderer()

    # 1. 开启态呼吸循环：20 帧 × 120ms，无限循环（只有辉光，字形走矢量 ic_power_standby_on）
    frames = [r.render(**breath_params(i), glyph=False) for i in range(BREATH_FRAMES)]
    save_anim("widget_tiny_breath.webp", frames, [BREATH_FRAME_MS] * BREATH_FRAMES, loop=0)

    # 2. 关 → 开：旧待机符号（细笔画、无辉光）收束淡出
    #    开 → 关：旧开启符号（粗笔画 + 稳态中位辉光）收束淡出
    on_fade, on_dur = fade_frames(r, base_scale=1.0, stroke=ON_STROKE, glow=0.5)
    save_anim("widget_tiny_on_glyph_fade.webp", on_fade, on_dur, loop=1)
    off_fade, off_dur = fade_frames(r, base_scale=1.0, stroke=OFF_STROKE, glow=0.0)
    save_anim("widget_tiny_off_glyph_fade.webp", off_fade, off_dur, loop=1)

    # 3. 应用内 / 小部件选择器静态预览：开启态取呼吸偏亮相位（辉光 0.7，同样只有辉光）
    save_static("widget_tiny_glow_static.webp", r.render(scale=1.0, glow=0.7, glyph=False))


if __name__ == "__main__":
    main()
