"""组装华为「绿色应用认证」权限使用场景截图包。

产出（store_assets/huawei_green/）：
- screenshots/android.permission.SYSTEM_ALERT_WINDOW-1.jpg  … 权限申请入口（缺权限时的引导面板）
- screenshots/android.permission.SYSTEM_ALERT_WINDOW-2.jpg  … 悬浮球浮于应用界面之上（悬浮窗权限实际使用）
- screenshots/android.permission.SYSTEM_ALERT_WINDOW-3.jpg  … 锁定横屏后切到 Chrome 仍保持横屏（离开应用后生效）
- screenshots/android.permission.POST_NOTIFICATIONS-1.jpg   … 打开「通知栏控制条」时系统通知权限弹窗
- screenshots/android.permission.POST_NOTIFICATIONS-2.jpg   … 通知栏里的控制条（通知权限实际使用）
- com.screenrotator3.app.zip                                 … 平铺无目录，仅含上述 jpg

规则（华为绿色应用认证指南 2.2）：
1. 压缩包名为 APK 包名，格式 zip；
2. 压缩包内无目录，解压后平铺所有文件；
3. 图片 jpg/png；
4. 文件名为 Android 权限字符串，如 android.permission.SYSTEM_ALERT_WINDOW.jpg；
5. 同一权限多张截图在尾部加「-序号」：...-1.jpg、...-2.jpg。

截图来源：.workbuddy/qa-1211（2026-12-11，Redmi 23049RAD8C / HyperOS，
versionCode 3 构建；界面与当前 v4 包一致，v4 仅多首次启动隐私弹窗）。
"""
from __future__ import annotations

import os
import zipfile
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(os.path.dirname(HERE))
QA = os.path.join(PROJECT, ".workbuddy", "qa-1211")
OUT = os.path.join(HERE, "screenshots")
ZIP_PREFIX = "com.screenrotator3.app"

# (输出文件名, 源截图, 说明)
SHOTS = [
    (
        "android.permission.SYSTEM_ALERT_WINDOW-1.jpg",
        "T29_noperm_cold.png",
        "缺悬浮窗权限时的设置面板：第一行「缺少悬浮窗权限 · 去授权」，主界面状态胶囊「竖屏 · 未生效，点此授权」",
    ),
    (
        "android.permission.SYSTEM_ALERT_WINDOW-2.jpg",
        "F17_dial.png",
        "悬浮球（悬浮窗）展开五向罗盘，浮于应用界面之上；该悬浮窗与方向仲裁窗口使用同一 SYSTEM_ALERT_WINDOW 权限",
    ),
    (
        "android.permission.SYSTEM_ALERT_WINDOW-3.jpg",
        "F11e_chrome.png",
        "锁定横屏后离开本应用，切到 Chrome 仍保持横屏（1×1 透明悬浮窗口持有方向请求）",
    ),
    (
        "android.permission.POST_NOTIFICATIONS-1.jpg",
        "F52_permdlg.png",
        "打开「通知栏控制条」开关时，Android 13+ 弹出系统通知权限授权框",
    ),
    (
        "android.permission.POST_NOTIFICATIONS-2.jpg",
        "T13_shade.png",
        "允许通知后，下拉通知栏顶部显示常驻的「通知栏控制条」及五个方向按钮",
    ),
]


def main() -> None:
    os.makedirs(OUT, exist_ok=True)
    for f in os.listdir(OUT):
        if f.lower().endswith((".jpg", ".jpeg", ".png")):
            os.remove(os.path.join(OUT, f))

    zip_path = os.path.join(HERE, f"{ZIP_PREFIX}.zip")
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        for name, src, _desc in SHOTS:
            src_path = os.path.join(QA, src)
            im = Image.open(src_path).convert("RGB")
            dst_path = os.path.join(OUT, name)
            im.save(dst_path, "JPEG", quality=88, optimize=True, progressive=True)
            # 平铺写入，不带目录前缀
            zf.write(dst_path, arcname=name)
            print(f"{name}: {im.size}, {os.path.getsize(dst_path) / 1024:.0f} KB <- {src}")

    # 自检：包名 == 文件名前缀；仅 jpg；无目录
    with zipfile.ZipFile(zip_path) as zf:
        names = zf.namelist()
        assert names == [n for n, _, _ in SHOTS], names
        assert all("/" not in n and "\\" not in n for n in names)
        assert all(n.lower().endswith(".jpg") for n in names)
    print(f"ZIP: {zip_path} ({os.path.getsize(zip_path) / 1024:.0f} KB, {len(names)} files)")


if __name__ == "__main__":
    main()
