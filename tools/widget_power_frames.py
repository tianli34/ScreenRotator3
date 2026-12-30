#!/usr/bin/env python3
"""生成 1×1 小部件的「电源符号」矢量资源（关闭态字形 + 呼吸帧 + 开 / 关过渡帧）。

为什么用脚本生成而不是手写 XML：整个符号只有一套几何 —— 圆环 + 圆头竖杆，
所有状态只是「笔画粗细 / 缩放 / 透明度 / 光晕强度」四个参数的不同取值。
手写会得到三十多个互相抄错的 XML；脚本里每个关键帧就是一行参数，
调审美只改参数，重跑一次就重新生成全部资源。

几何（viewport 56×56，1 单位 = 1dp，正好覆盖 1×1 小部件 56dp 的圆角方块）：
  - 圆环外缘半径固定 13.4dp，开启态笔画 3.6dp、关闭态（待机）笔画 2.2dp
    —— 外轮廓不变、笔画变粗，视觉上就是「同一个符号被点亮 / 熄灭」；
  - 顶部留 54° 缺口，竖杆从圆环上方一点穿过缺口探进中空区，圆头笔画；
  - 光晕是十几层同心实心圆叠出来的径向渐变（「假模糊」）：实心圆每层只有一个边、
    越外越淡，看起来是柔和的辉光而不是靶心圆环；圆心取字形包围盒中心。

用法：`python3 tools/widget_power_frames.py`（只写文件，不参与构建）。
"""
import math
import os

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "res")
DRAWABLE = os.path.join(ROOT, "drawable")

BOX = 56                # viewport 边长（dp）
CX = 28.0               # 左右居中
CY = 28.4               # 圆环圆心：字形包围盒中心落在 28 上
OUTER = 13.4            # 圆环外缘半径（开关两态一致）
GAP_DEG = 54.0          # 顶部缺口角度
ON_STROKE = 3.6         # 开启态笔画
OFF_STROKE = 2.2        # 关闭态笔画
GLOW_CY = 28.0          # 光晕 / 缩放圆心（字形包围盒中心）
BREATH_FRAMES = 20      # 一轮呼吸的帧数
BREATH_FRAME_MS = 120   # 每帧时长 → 一轮 2.4s（约 25 次/分，接近平静呼吸）
ART = "#FFFFFFFF"       # 图元绘制颜色：真实颜色由 ProgressBar / Image 的 tint 给出


def num(v):
    s = f"{v:.3f}".rstrip("0").rstrip(".")
    return "0" if s in ("", "-0") else s


def ring_radius(stroke):
    """外缘固定的前提下，笔画越粗中径越小。"""
    return OUTER - stroke / 2.0


def scaled_cy(scale):
    """缩放以字形包围盒中心为轴，而不是圆环圆心。"""
    return GLOW_CY + (CY - GLOW_CY) * scale


def arc_path(scale=1.0, stroke=ON_STROKE):
    r = ring_radius(stroke) * scale
    cy = scaled_cy(scale)
    half = math.radians(GAP_DEG / 2.0)
    a0 = math.radians(-90) + half
    a1 = math.radians(270) - half
    x0, y0 = CX + r * math.cos(a0), cy + r * math.sin(a0)
    x1, y1 = CX + r * math.cos(a1), cy + r * math.sin(a1)
    return f"M{num(x0)},{num(y0)}A{num(r)},{num(r)} 0 1 1 {num(x1)},{num(y1)}"


def stem_path(scale=1.0, stroke=ON_STROKE):
    """竖杆：可见顶端固定在圆环外缘上方 0.85dp（圆头笔画自带半个笔画的延伸）。"""
    cy = scaled_cy(scale)
    half = stroke * scale / 2.0
    top = cy - OUTER * scale - 0.85 * scale + half
    bottom = cy + 1.0 * scale
    return f"M{num(CX)},{num(top)}L{num(CX)},{num(bottom)}"


def circle_path(r, cx=CX, cy=GLOW_CY):
    """整圆（光晕层）：两段半圆弧拼成。"""
    return (f"M{num(cx)},{num(cy - r)}"
            f"A{num(r)},{num(r)} 0 1 1 {num(cx)},{num(cy + r)}"
            f"A{num(r)},{num(r)} 0 1 1 {num(cx)},{num(cy - r)}")


GLOW_RINGS = 24         # 光晕层数：层数越多，径向过渡越细腻
GLOW_INNER = 11.5       # 最内层半径（压在字形中空区上）
GLOW_OUTER = 19.2       # 最外层半径（离 56dp 方块的边还有余量，不会被裁出直角）
GLOW_PEAK = 0.34        # 中心峰值不透明度
GLOW_SIGMA = 0.60       # 衰减形状：1.0 ≈ 线性，越小越聚拢在字形附近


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


def frame_paths(*, scale=1.0, stroke=ON_STROKE, alpha=1.0, glow=0.0):
    """一帧的全部图元：由外到内绘制。每项是 (pathData, 填充不透明度, 描边宽度, 线帽)。"""
    out = []
    if glow > 0:
        for r, a in glow_layers(glow):
            if a > 0.001:
                out.append((circle_path(r), a, None, None))
    out.append((arc_path(scale, stroke), None, stroke * scale, "butt"))
    out.append((stem_path(scale, stroke), None, stroke * scale, "round"))
    return out


def vector_xml(comment, paths):
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        "<!--",
    ]
    lines += [f"  {line}" if line else "" for line in comment.splitlines()]
    lines += [
        "-->",
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
        f'    android:width="{BOX}dp"',
        f'    android:height="{BOX}dp"',
        f'    android:viewportWidth="{BOX}"',
        f'    android:viewportHeight="{BOX}">',
    ]
    for d, fill_alpha, stroke_width, cap in paths:
        lines += [
            "    <path",
            f'        android:pathData="{d}"',
        ]
        if stroke_width is None:
            lines.append(f'        android:fillColor="{ART}"')
            if fill_alpha < 1.0:
                lines.append(f'        android:fillAlpha="{num(fill_alpha)}"')
            lines.append(" />")
        else:
            lines += [
                f'        android:strokeWidth="{num(stroke_width)}"',
                f'        android:strokeColor="{ART}"',
            ]
            if fill_alpha is not None and fill_alpha < 1.0:
                lines.append(f'        android:strokeAlpha="{num(fill_alpha)}"')
            lines += [
                f'        android:strokeLineCap="{cap}"',
                '        android:strokeLineJoin="round" />',
            ]
    lines.append("</vector>")
    return "\n".join(lines) + "\n"


def animation_list(comment, frames, oneshot):
    """frames: [(drawable 名, 时长 ms)]"""
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        "<!--",
    ]
    lines += [f"  {line}" if line else "" for line in comment.splitlines()]
    lines += [
        "-->",
        '<animation-list xmlns:android="http://schemas.android.com/apk/res/android"',
        f'    android:oneshot="{"true" if oneshot else "false"}">',
    ]
    for name, duration in frames:
        lines += [
            "    <item",
            f'        android:drawable="@drawable/{name}"',
            f'        android:duration="{duration}" />',
        ]
    lines.append("</animation-list>")
    return "\n".join(lines) + "\n"


def breath_params(i):
    """一轮呼吸：光晕由「几乎看不见」涨到「明显柔光」，字形同步极轻微放大。"""
    b = (1 - math.cos(2 * math.pi * i / BREATH_FRAMES)) / 2
    return dict(scale=1.0 + 0.022 * b, stroke=ON_STROKE, alpha=1.0, glow=b)


# 点亮：细笔画的小符号从中心鼓出来，光晕先过冲再收回；收尾帧与呼吸第 1 帧完全一致。
IGNITE = [
    (60, dict(scale=0.58, stroke=OFF_STROKE, alpha=0.45, glow=0.0)),
    (60, dict(scale=0.74, stroke=2.6, alpha=0.75, glow=0.18)),
    (70, dict(scale=0.90, stroke=3.0, alpha=1.0, glow=0.60)),
    (80, dict(scale=1.035, stroke=3.75, alpha=1.0, glow=1.25)),
    (90, dict(scale=1.015, stroke=3.62, alpha=1.0, glow=0.78)),
    (100, dict(scale=1.005, stroke=ON_STROKE, alpha=1.0, glow=0.42)),
]

# 熄灭：先收一下、笔画变细、光晕消失，再回弹到静态待机字形；收尾帧即关闭态外观。
RELEASE = [
    (70, dict(scale=1.0, stroke=3.5, alpha=1.0, glow=0.35)),
    (70, dict(scale=0.94, stroke=3.0, alpha=0.92, glow=0.16)),
    (80, dict(scale=0.86, stroke=2.5, alpha=0.85, glow=0.0)),
    (90, dict(scale=0.83, stroke=2.3, alpha=0.90, glow=0.0)),
    (110, dict(scale=0.94, stroke=OFF_STROKE, alpha=1.0, glow=0.0)),
]


def write(name, text):
    with open(os.path.join(DRAWABLE, name + ".xml"), "w", encoding="utf-8") as f:
        f.write(text)


def write_sequence(prefix, kind_cn, steps, tail, tail_ms):
    """写出一组过渡帧 + 对应的一次性 animation-list，返回 (名单, 总时长)。"""
    frames = []
    for i, (duration, params) in enumerate(steps):
        name = f"{prefix}_{i + 1:02d}"
        write(name, vector_xml(
            f"{kind_cn}过渡第 {i + 1} 帧（{duration}ms，缩放 {params['scale']:.3f}、"
            f"笔画 {params['stroke']:.2f}dp、光晕 {params['glow']:.2f}）。\n"
            "由 tools/widget_power_frames.py 生成，勿手改；颜色由 ProgressBar 的 indeterminateTint 给出。",
            frame_paths(**params)))
        frames.append((name, duration))
    tail_name = f"{prefix}_{len(steps) + 1:02d}"
    write(tail_name, vector_xml(
        f"{kind_cn}过渡的收尾帧：与稳态外观逐像素一致，动画结束切到稳态时不会跳。\n"
        "由 tools/widget_power_frames.py 生成，勿手改；颜色由 ProgressBar 的 indeterminateTint 给出。",
        frame_paths(**tail)))
    frames.append((tail_name, tail_ms))
    total = sum(d for d, _ in steps) + tail_ms
    write(prefix, animation_list(
        f"{kind_cn}过渡：只播一次（oneshot），最后停在收尾帧。共 {total}ms。\n"
        "切换瞬间的第一次渲染用它，800ms 的兜底刷新再换成稳态外观（见 RotationWidget.TinyToggle）。",
        frames, oneshot=True))
    return frames, total


def main():
    # 1. 关闭态静态字形：与熄灭动画的收尾帧、点亮动画的第一帧共用同一套几何
    write("ic_power_standby", vector_xml(
        "关闭态（待机）电源符号：细笔画版本，与开启态共用同一套圆环 + 竖杆几何。\n"
        "颜色由使用处的 tint 给出（1×1 小部件用 @color/widget_power_off_ink）。",
        frame_paths(scale=1.0, stroke=OFF_STROKE, alpha=1.0, glow=0.0)))

    # 2. 呼吸帧 + 循环动画
    frames = []
    for i in range(BREATH_FRAMES):
        params = breath_params(i)
        name = f"widget_tiny_power_breath_{i + 1:02d}"
        write(name, vector_xml(
            f"呼吸动画第 {i + 1}/{BREATH_FRAMES} 帧（光晕 {params['glow']:.2f}、缩放 {params['scale']:.3f}）。\n"
            "由 tools/widget_power_frames.py 生成，勿手改；颜色由 ProgressBar 的 indeterminateTint 给出。",
            frame_paths(**params)))
        frames.append((name, BREATH_FRAME_MS))
    write("widget_tiny_power_breath", animation_list(
        f"开启态呼吸动画：{BREATH_FRAMES} 帧 × {BREATH_FRAME_MS}ms = 一轮 "
        f"{BREATH_FRAMES * BREATH_FRAME_MS / 1000:.1f}s，循环播放。\n"
        "RemoteViews 里唯一会自己跑动画的视图是 ProgressBar（见 @layout/widget_tiny_power_breath）：\n"
        "它在第一次绘制时对 indeterminateDrawable 调 start()，此后由 AnimationDrawable 自己按帧 invalidate。",
        frames, oneshot=False))

    # 3. 点亮 / 熄灭过渡
    write_sequence("widget_tiny_power_ignite", "点亮", IGNITE, breath_params(0), BREATH_FRAME_MS)
    write_sequence("widget_tiny_power_release", "熄灭", RELEASE,
                   dict(scale=1.0, stroke=OFF_STROKE, alpha=1.0, glow=0.0), 90)
    print("generated frames in", DRAWABLE)


if __name__ == "__main__":
    main()
