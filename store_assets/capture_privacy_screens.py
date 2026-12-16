"""真机采集应用宝所需的 2 张隐私合规截图。

前置条件：真机已通过 USB 连接、USB 调试已授权，`adb devices` 能看到设备。
运行：python store_assets/capture_privacy_screens.py

流程：
  1. 等待设备 -> 读分辨率 -> 安装 v4 release APK
  2. pm clear 清数据，保证冷启动出现首次隐私弹窗
  3. 截图 1：首次隐私授权弹窗（同意 / 不同意）
  4. 点「同意并继续」-> 打开右上菜单 -> 点「隐私政策」行
  5. 截图 2：菜单里的隐私政策常驻入口
  6. 套用与 make_yingyongbao_assets.py 相同的 1080x1920 边框风格输出 JPG

按钮定位用 uiautomator dump + resource-id，跨分辨率通用，不写死坐标。
原始截图保存在 .workbuddy/qa-privacy/，便于校准。
"""
from __future__ import annotations

import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET

from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(ROOT)
ADB = r"C:\android-sdk\platform-tools\adb.exe"
PKG = "com.screenrotator3.app"
APK = r"C:\Users\LiSama!\Downloads\ScreenRotation-1.0-yingyongbao-v4.apk"
QA = os.path.join(PROJECT, ".workbuddy", "qa-privacy")
OUT = os.path.join(ROOT, "yingyongbao", "screenshots", "zh")

CANVAS_W, CANVAS_H = 1080, 1920
PHONE_W = 840


def adb(*args: str, timeout: int = 60) -> str:
    r = subprocess.run([ADB, *args], capture_output=True, text=True, timeout=timeout)
    if r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} failed: {r.stderr.strip()}")
    return r.stdout.strip()


def wait_device() -> None:
    print("等待设备（若手机上有 USB 调试授权弹窗，请先点「允许」）...")
    adb("wait-for-device", timeout=180)
    end = time.time() + 30
    while time.time() < end:
        out = adb("get-state")
        if out == "device":
            break
        time.sleep(1)
    else:
        raise RuntimeError("设备未进入 device 状态，请检查 USB 调试授权")
    print("设备已连接:", adb("shell", "getprop", "ro.product.model"))


def screen_size() -> tuple[int, int]:
    out = adb("shell", "wm", "size")  # e.g. 'Physical size: 1220x2712'
    m = re.search(r"(\d+)x(\d+)", out)
    if not m:
        raise RuntimeError(f"无法解析分辨率: {out}")
    return int(m.group(1)), int(m.group(2))


def screencap(local_name: str) -> str:
    remote = f"/sdcard/{local_name}"
    adb("shell", "screencap", "-p", remote)
    local = os.path.join(QA, local_name)
    adb("pull", remote, local)
    adb("shell", "rm", remote)
    return local


def dump_bounds(resource_id: str) -> tuple[int, int] | None:
    adb("shell", "uiautomator", "dump", "/sdcard/window.xml", timeout=30)
    xml = adb("shell", "cat", "/sdcard/window.xml", timeout=30)
    try:
        root = ET.fromstring(xml)
    except ET.ParseError:
        return None
    for node in root.iter("node"):
        if node.get("resource-id", "").endswith("/" + resource_id):
            m = re.search(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
            if m:
                x1, y1, x2, y2 = map(int, m.groups())
                return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def tap_id(resource_id: str, label: str) -> bool:
    pt = dump_bounds(resource_id)
    if pt is None:
        print(f"  未找到按钮 {resource_id} ({label})")
        return False
    adb("shell", "input", "tap", str(pt[0]), str(pt[1]))
    print(f"  点击 {label} @ {pt}")
    return True


def vertical_gradient(size, top, bottom):
    w, h = size
    grad = Image.new("RGB", (1, h))
    px = grad.load()
    for y in range(h):
        t = y / max(1, h - 1)
        px[0, y] = tuple(round(top[i] + (bottom[i] - top[i]) * t) for i in range(3))
    return grad.resize((w, h), Image.BICUBIC)


def backdrop():
    base = vertical_gradient((CANVAS_W, CANVAS_H), (247, 249, 255), (226, 232, 248)).convert("RGBA")
    glow = Image.new("RGBA", (CANVAS_W, CANVAS_H), (0, 0, 0, 0))
    ImageDraw.Draw(glow).ellipse([CANVAS_W * 0.5 - 600, 720, CANVAS_W * 0.5 + 600, 1920], fill=(76, 111, 255, 46))
    glow = glow.filter(ImageFilter.GaussianBlur(220))
    return Image.alpha_composite(base, glow)


def compose(src_path: str, out_name: str, status_bar: int) -> None:
    src = Image.open(src_path).convert("RGB")
    shot = src.crop((0, status_bar, src.width, src.height))
    h = round(shot.height * PHONE_W / shot.width)
    shot = shot.resize((PHONE_W, h), Image.LANCZOS).convert("RGBA")

    radius, bezel = 44, 10
    mask = Image.new("L", (PHONE_W, h), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, PHONE_W - 1, h - 1], radius=radius, fill=255)
    shot.putalpha(mask)

    fw, fh = PHONE_W + bezel * 2, h + bezel * 2
    frame = Image.new("RGBA", (fw, fh), (0, 0, 0, 0))
    ImageDraw.Draw(frame).rounded_rectangle([0, 0, fw - 1, fh - 1], radius=radius + bezel, fill=(17, 20, 30, 255))
    frame.alpha_composite(shot, (bezel, bezel))
    x, y = (CANVAS_W - fw) // 2, (CANVAS_H - fh) // 2

    canvas = backdrop()
    shadow = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle([x + 8, y + 20, x + fw - 8, y + fh + 20], radius=52, fill=(40, 54, 110, 90))
    shadow = shadow.filter(ImageFilter.GaussianBlur(30))
    canvas = Image.alpha_composite(canvas, shadow)
    canvas.alpha_composite(frame, (x, y))
    canvas.convert("RGB").save(os.path.join(OUT, out_name), quality=92, subsampling=0)
    print("  输出:", out_name)


def main():
    os.makedirs(QA, exist_ok=True)
    os.makedirs(OUT, exist_ok=True)
    wait_device()
    w, h = screen_size()
    print(f"分辨率: {w}x{h}")
    status_bar = round(h * 0.04)
    print(f"状态栏裁剪高度: {status_bar}px（如留白过多/过少可调整此值重跑 compose）")

    print("安装 v4 APK...")
    try:
        adb("install", "-r", APK, timeout=180)
    except RuntimeError as e:
        if "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in str(e) or "signatures do not match" in str(e):
            print("  现有包签名不同（可能是 Play 渠道版），先卸载再装...")
            adb("uninstall", PKG, timeout=60)
            adb("install", APK, timeout=180)
        else:
            raise
    print("清除数据并冷启动...")
    adb("shell", "pm", "clear", PKG)
    adb("shell", "am", "start", "-n", PKG + "/.MainActivity")
    time.sleep(3)

    raw1 = screencap("privacy_dialog_raw.png")
    print("截图 1 完成:", raw1)

    print("点击「同意并继续」...")
    tap_id("btnAgree", "同意并继续")
    time.sleep(2)

    # 同意后若无悬浮窗权限会自动弹出设置面板；否则主动打开右上菜单。
    if dump_bounds("rowPrivacy") is None:
        print("打开右上菜单...")
        tap_id("btnMenu", "菜单")
        time.sleep(1)

    # 隐私政策行在面板底部，需滚动到底部才会出现在可见区域。
    for i in range(6):
        if dump_bounds("rowPrivacy") is not None:
            break
        adb("shell", "input", "swipe", "540", "1950", "540", "1050", "400")
        time.sleep(0.5)
    time.sleep(0.5)

    raw2 = screencap("privacy_entry_raw.png")
    print("截图 2 完成（隐私政策常驻入口）:", raw2)

    print("点击「隐私政策」行的「查看」按钮，展示全文弹窗...")
    bounds = dump_bounds("rowPrivacy")
    if bounds:
        # 「查看」按钮在行尾，点行中心不会触发；取行右端
        xml = adb("shell", "uiautomator", "dump", "/sdcard/w.xml", timeout=30)
        raw = adb("shell", "cat", "/sdcard/w.xml", timeout=30)
        m = re.search(r'resource-id="[^"]*/rowPrivacy"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', raw)
        vx2 = int(m.group(3)) if m else bounds[0] + 400
        vy = bounds[1]
        adb("shell", "input", "tap", str(vx2 - 80), str(vy))
        print(f"  点击「查看」@ ({vx2 - 80}, {vy})")
    time.sleep(1)
    raw3 = screencap("privacy_full_raw.png")
    print("截图 3 完成（隐私政策全文）:", raw3)

    print("套用商店边框风格...")
    compose(raw1, "06_privacy_dialog.jpg", status_bar)
    compose(raw2, "07_privacy_entry.jpg", status_bar)
    compose(raw3, "08_privacy_full.jpg", status_bar)
    print("done")


if __name__ == "__main__":
    main()
