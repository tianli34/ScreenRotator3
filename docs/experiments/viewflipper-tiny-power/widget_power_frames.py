#!/usr/bin/env python3
"""生成 1×1 小部件的「电源符号」矢量资源：关闭态字形、开启态字形、辉光层、点亮/熄灭的起止帧。

为什么用脚本生成而不是手写 XML：整个符号只有一套几何 —— 圆环 + 圆头竖杆，
所有状态只是「笔画粗细 / 光晕强度」两个参数的不同取值。手写会得到六份互相抄错的 XML；
脚本里每张图就是一行参数，调审美只改参数，重跑一次就重新生成全部资源。

几何（viewport 56×56，1 单位 = 1dp，正好覆盖 1×1 小部件 56dp 的圆角方块）：
  - 圆环外缘半径固定 13.4dp，开启态笔画 3.6dp、关闭态（待机）笔画 2.2dp
    —— 外轮廓不变、笔画变粗，视觉上就是「同一个符号被点亮 / 熄灭」；
  - 顶部留 54° 缺口，竖杆从圆环上方一点穿过缺口探进中空区，圆头笔画；
  - 光晕是二十几层同心实心圆叠出来的径向渐变（「假模糊」）：实心圆每层只有一个边、
    越外越淡，看起来是柔和的辉光而不是靶心圆环；圆心取字形包围盒中心。

生成的五张图（之后由 @layout/widget_tiny_power_breath / _ignite / _release 组合起来播放）：
  ic_power_standby              关闭态：细笔画字形
  ic_power_on                   开启态：粗笔画字形
  widget_tiny_power_glow        辉光（满）：呼吸的一端，也是点亮的落点
  widget_tiny_power_glow_low    辉光（微弱）：呼吸的另一端
  widget_tiny_power_glow_after  辉光（余晖）：熄灭起点那点残光

辉光单独成图、不烤进字形里，是因为两者需要不同的墨色：浅色主题里辉光和字形都是白的，
深色主题里字形是深紫、辉光却必须仍然发白 —— 深紫的「光」落在浅紫方块上只会像一块脏影子。
分开之后就地用两个 ImageView 叠起来，动画作用于整个页面，叠法不变。

动画本身不在这里：RemoteViews 里没有任何 View 可以调用 AnimationDrawable.start()，
所以帧动画（animation-list）在桌面上永远停在第 1 帧。这里只出静态图，
真正的动画交给 ViewFlipper 的 in/out Animation —— 那是 View 自己每帧 invalidate 驱动的，
放进 RemoteViews 依然会跑（见 https://github.com/aosp-mirror/platform_frameworks_base
里 ViewFlipper/ViewAnimator 的 @RemoteView 与 updateRunning）。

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
ART = "#FFFFFFFF"       # 图元绘制颜色：真实颜色由使用处的 tint 给出

GLOW_RINGS = 24         # 光晕层数：层数越多，径向过渡越细腻
GLOW_INNER = 11.5       # 最内层半径（压在字形中空区上）
GLOW_OUTER = 19.2       # 最外层半径（离 56dp 方块的边还有余量，不会被裁出直角）
GLOW_PEAK = 0.40        # 中心峰值不透明度
GLOW_SIGMA = 0.60       # 衰减形状：1.0 ≈ 线性，越小越聚拢在字形附近

# 三个辉光强度：呼吸两端 + 熄灭时的余晖。呼吸的强度差要看得出、但不能像开关一样跳。
GLOW_FULL = 1.00
GLOW_LOW = 0.10
GLOW_AFTER = 0.40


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
    r = ring_radius(stroke) * scale
    cy = scaled_cy(scale)
    top = cy - r - 0.85 * scale + stroke * scale / 2.0
    bottom = GLOW_CY + (CY - GLOW_CY + 1.0) * scale
    return f"M{num(CX)},{num(top)}L{num(CX)},{num(bottom)}"


def circle_path(r, cx=CX, cy=GLOW_CY):
    return (f"M{num(cx)},{num(cy - r)}A{num(r)},{num(r)} 0 1 0 {num(cx)},{num(cy + r)}"
            f"A{num(r)},{num(r)} 0 1 0 {num(cx)},{num(cy - r)}Z")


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


def glyph_paths(stroke=ON_STROKE, scale=1.0):
    return [
        (arc_path(scale, stroke), None, stroke * scale, "butt"),
        (stem_path(scale, stroke), None, stroke * scale, "round"),
    ]


def frame_paths(*, stroke=ON_STROKE, scale=1.0, glow=0.0, glyph=True):
    """一张图的全部图元，按绘制顺序（先画的在下层）。

    每项是 (pathData, 填充不透明度, 描边宽度, 线帽)；填充项（辉光圆）的 stroke 为 None。
    辉光永远排在字形前面 —— 光晕在字形下层，字形保持清晰、不被糊掉。
    """
    out = []
    if glow > 0:
        for r, a in glow_layers(glow):
            if a > 0.001:
                out.append((circle_path(r), a, None, None))
    if glyph:
        out += glyph_paths(stroke, scale)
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


GEN = "由 tools/widget_power_frames.py 生成，勿手改；颜色由使用处的 tint 给出。"

SPEC = [
    ("ic_power_standby",
     "关闭态（待机）电源符号：细笔画版本，与开启态共用同一套圆环 + 竖杆几何。\n"
     "1×1 小部件用 @color/widget_power_off_ink 上色；熄灭过渡的落点也是这张图。",
     dict(stroke=OFF_STROKE)),
    ("ic_power_on",
     "开启态电源符号：粗笔画版本。呼吸层的底，辉光作为单独一张图叠在它下面，\n"
     "所以字形本身永远是清晰的 3.6dp 笔画，不会被光晕糊掉。",
     dict(stroke=ON_STROKE)),
    ("widget_tiny_power_glow",
     f"满辉光（强度 {GLOW_FULL:.2f}）：只有光晕、不含字形。叠在字形下层，用 @color/widget_power_glow_ink 上色。\n"
     "呼吸就是它和 @drawable/widget_tiny_power_glow_low 之间来回交叉淡入淡出。",
     dict(glow=GLOW_FULL, glyph=False)),
    ("widget_tiny_power_glow_low",
     f"微弱辉光（强度 {GLOW_LOW:.2f}）：呼吸的另一端，看得出「收」但不至于完全消失。",
     dict(glow=GLOW_LOW, glyph=False)),
    ("widget_tiny_power_glow_after",
     f"余晖（强度 {GLOW_AFTER:.2f}）：熄灭过渡起点的那点残光，随后跟着字形一起收拢、淡出。",
     dict(glow=GLOW_AFTER, glyph=False)),
]


def write(name, text):
    with open(os.path.join(DRAWABLE, name + ".xml"), "w", encoding="utf-8") as f:
        f.write(text)


def main():
    for name, comment, params in SPEC:
        write(name, vector_xml(f"{comment}\n{GEN}", frame_paths(**params)))
    print("generated", len(SPEC), "drawables in", DRAWABLE)


if __name__ == "__main__":
    main()
