# 霓虹键帽 1×1 关闭态顶部小线条改暗色（11a805bc，v61）

## 需求与改动

- 需求：霓虹键帽 1×1 小部件关闭时顶部的小线条改成暗色。
- 位置：`RotationWidget.kt` `NeonTinyToggle` 顶部双联导轨灯（左 12dp 青条 + 3dp 间隔 + 右 5dp 品红条）。
- 改动：开启时保持 `C_CYAN`（`#00F0FF`）+ `C_MAGENTA`（`#FF2E93`）；关闭时两段都改用与底部待机灯一致的 `C_LED_OFF`（`#355873`）。尺寸、位置、间距与底盘描边均不变。
- `README.md` 同步补充 1×1 顶灯随开关收暗说明。应用内预览只展示开启态，无需改动。

## 构建与安装

- 设备：23049RAD8C（当前连接地址 `192.168.1.4:39825`，440dpi），包名 `com.screenrotator3.app`。
- 预检：设备原安装 v60（`1.1.3.1-68559bcd`）；新包 versionCode 61 > 60，同包名、同一 Upload Key 签名。
- 构建命令（内部 bash）：
  `JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-21.0.8.9-hotspot" ./gradlew.bat :app:assemblePlayRelease -PpersonalBuild -PwidgetsEnabled=true -PversionCode=61`
  - 注：本机 Android Studio 自带 `jbr` 目录缺 `lib/jvm.cfg`，改用已安装的 Eclipse Adoptium JDK 21。
  - 产物：`app-play-release.apk`，versionCode=61，versionName=`1.1.3.1-11a805bc`。
- 安装：`adb install -r` 一次 Success，`version.properties` 构建后已还原。

## 真机验证结果

桌面 NEON 外观下直接找到 1×1 小部件（宿主 bounds `[843,419][998,632]`）：

1. **关闭态**：两段顶部小线条实测中心像素均为暗蓝灰（约 `(50,83,108)` / `(58,91,117)`），与底部暗待机短条同色；无青色或品红高亮（见 `01-off-3x.png`）。
2. 点按中心（920,525）切到开启态：顶部左条恢复亮青（约 `(14,237,252)`），右条恢复品红（约 `(245,51,146)`），底盘、电源图标与底部灯同步点亮（见 `02-on-3x.png`）。
3. 再次点按恢复关闭态，contentDescription 回到「旋转锁定已关闭，点按开启」；logcat 无 `FATAL EXCEPTION`。桌面小部件位置未改动。

## 附件

- `01-off-3x.png` / `01-off-full.png`：关闭态 3 倍裁切与原图
- `02-on-3x.png` / `02-on-full.png`：开启态 3 倍裁切与原图
