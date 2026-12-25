# Google Play 商品详情素材：置顶大图（Feature Graphic）

> 本目录放 Play 商品详情的图片素材与生成脚本。当前已完成置顶大图（中文 / 英文各一套），
> 应用图标与截图按第 6 节的规格另出。

![中文版](feature-graphic/feature-graphic-zh-1024x500.png)

## 1. 结论

- **需要素材，而且只有一张是硬性必填**：置顶大图 1024×500。没有它 Play 不允许发布商品详情。
- 其余素材（512×512 图标、截图、预览视频）**不是发布阻塞项**，但直接影响商店的转化与
  能否进入「编辑推荐 / 大图位 / 广告位」这类推广形式。
- 本仓库原来没有任何商店素材（`app/src` 里只有界面用的 drawable），所以这次是从零建一套，
  并且用脚本生成，改文案不用回头找设计源文件。

## 2. 官方硬性规格（2026 版）

| 项目 | 要求 |
| --- | --- |
| 尺寸 | 恰好 **1024×500** px（不是常见比例，别拿 1920×1080 缩，会糊或变形） |
| 格式 | **JPEG** 或 **24-bit PNG（无 alpha 通道）**；导出工具默认带 alpha 的 PNG 会被 Play 拒绝 |
| 体积 | 官方未公布上限（15 MB 是流传值），1024×500 正常压在 300 KB 以内即可 |
| 色彩 | sRGB |
| 语言 | 每个上架语言一套（本应用=中文、英文） |
| alt text | 每张图都要填，≤140 字符，供无障碍与搜索用 |

显示位置：预览视频的封面（会盖一个播放按钮）、大图位/分类页、广告位、游戏合集等。
**同一张图会被多次裁切**：卡片位按 1.778:1 显示时左右各裁掉约 67px，极端情况会做方形裁切。

## 3. 为什么这样设计（每条都对应官方建议）

1. **不放手机外框**。Play 明确把「设备外观图」列为要避免的元素（过时快、疏远其他机型）。
   所以右侧直接把主界面的卡片区域当成一块浮起的 UI 面板，不带机身、不带刘海。
2. **不用纯黑 / 纯深灰底**。官方理由是会跟 Play 自己的深色背景糊在一起。这里用品牌蓝偏深的
   藏蓝渐变（`#090E22 → #141B36`），既是应用深色主题的气质，又能从商店背景里分离出来。
3. **关键元素全部落在中心安全区**。品牌行、标语、主界面都在 x 96–928、y 100–450 之间；
   四边只放光晕、旋转弧线和暗点阵，裁掉完全不损失信息。
4. **正中 (512, 250) 留空**。挂了预览视频时播放按钮就盖在这里；标语在左、UI 在右，
   天然避开这个圆心。
5. **没有排名 / 价格 / CTA 文案**。`#1`、`Best`、`Top`、`New`、`Free`、`Download now` 这类
   词会被 Metadata Policy 直接拒审，这里一句都没用。
6. **信息量克制**。一块标语 + 一句差异点 + 四个入口小标签 + 一块 UI，缩到卡片尺寸仍可读。

## 4. 版式栅格（1024×500 设计单位）

```
夹具：左侧文字块 x=96 起；右侧 UI 面板中心 (742, 246)，整体旋转 -3°
y=100   品牌行：40×40 圆角图标（启动图标缩版，蓝底 #4C6FFF）+ 应用名 20px
y=170   主标语第 1 行 55px Bold（中文 56px，行距 62/70）
y=232   主标语第 2 行
y=304   强调行 27px：品牌蓝 #7C93FF（"No root required" / "无需 Root"）
y=366   四个入口小标签（胶囊，h=32，rgba(255,255,255,.08) 底 + 1px 描边）
```

右侧面板 310×376（圆角 26、`surface #1B1D23`、1px `stroke #2C313B`）：

- 顶部宽卡「跟随系统 / Follow system」+ 说明小字；
- 2×2 方形卡「竖屏 / 反向竖屏 / 横屏 / 反向横屏」，**横屏这张给品牌蓝选中态**
  （和应用里选中卡整卡变蓝的行为一致）；
- 方向图标沿用 `GlyphPainter.kt` 的几何：手机 42×82、圆角 10.5、描边 5.6、
  摄像头圆点作为方向锚点——用户靠「摄像头在哪一侧」分辨方向，这一点在大图里也要成立。

## 5. 文案

| 位置 | 英文 | 中文 |
| --- | --- | --- |
| 品牌行 | Screen Rotation | 屏幕旋转 |
| 主标语 | Lock any / orientation | 锁定任意 / 屏幕方向 |
| 强调行 | No root required | 无需 Root |
| 入口标签 | Notification · Floating ball · Tile · Shortcut | 通知栏 · 悬浮球 · 磁贴 · 快捷方式 |
| alt text | `Dark banner: "Screen Rotation — Lock any orientation, no root required", next to the app's five orientation cards.` | `深色横幅：屏幕旋转，锁定任意屏幕方向、无需 Root，右侧为应用内五个方向卡片。` |

改文案只改 `generate.py` 顶部的 `EN` / `ZH` 两个 dataclass，版式会按字号与行距自动重排。

## 6. 其它商品详情素材清单

| 素材 | 规格 | 现状 / 建议 |
| --- | --- | --- |
| 应用图标 | 512×512，32-bit PNG（带 alpha，≤1024 KB） | 从 `ic_launcher_foreground/background` 导出即可，蓝色底白图案 |
| 置顶大图 | 1024×500 | ✅ 本目录已出中英两版 |
| 手机截图 | 2–8 张；比例必须在 2:1 ~ 9:16 之间；建议 1080×1920 | ❗需要真机截图，见下方脚本 |
| 预览视频 | YouTube 链接，横屏 16:9 | 可选；挂了视频后大图正中被播放按钮盖住，本设计已留空 |
| 平板截图 | 可选（为大屏加分） | 布局有 `layout-land`，横屏截图能体现 Bento 变宽卡的行为 |

**截图的关键坑**：手机原图常是 1080×2400（9:20），**超出 Play 允许的 9:16**，直接传会报错。
做法是把截图放进 1080×1920 的品牌背景画布（上下留品牌色），再在顶部/底部加一句 ≤40 字符的说明。

建议的 8 张截图脚本（每张一句文案，中文版同理）：

1. 主界面（锁定横屏）— `Lock any orientation`
2. 通知栏控制条 — `Switch from the notification bar`
3. 悬浮球罗盘 — `Five-way dial, always on top`
4. 快捷设置磁贴选择窗 — `One tap from Control Center`
5. 桌面长按快捷方式 — `Shortcuts on the home screen`
6. 深色 / 浅色跟随系统 — `Follows your system theme`
7. 无 Root、无 ADB、不连电脑 — `No root. No ADB. No computer.`
8. 「可能遇到的问题」页 — `Honest about system limits`

## 7. 产出与重新生成

```
store-assets/
├── generate.py                                  # 生成脚本（Pillow）
├── README.md
└── feature-graphic/
    ├── feature-graphic-zh-1024x500.png / .jpg    # 上传用（中文）
    ├── feature-graphic-en-1024x500.png / .jpg    # 上传用（英文）
    ├── feature-graphic-zh-2048x1000.png          # 2 倍母版，未来改版从这里改
    ├── feature-graphic-en-2048x1000.png
    └── feature-graphic-safe-zones.png            # 安全区示意（给评审看，不上传）
```

字体不入库（Inter 与 Noto Sans SC 各约 11–22 MB 且都有 OFL 授权），首次生成前准备一次：

```bash
# 1) 字体：Inter（英文）、Noto Sans SC（中文）
python3 -m venv .venv-assets && . .venv-assets/bin/activate
pip install pillow fonttools brotli
npm pack @fontsource/inter @expo-google-fonts/noto-sans-sc   # 或者从 fonts.google.com 直接下 TTF
mkdir -p .fonts
# inter-*-normal.woff2 用 fontTools 转成 .fonts/Inter-{Medium,SemiBold,Bold,Regular}.ttf
# NotoSansSC_{400Regular,500Medium,700Bold}.ttf 直接拷成 .fonts/NotoSansSC-{Regular,Medium,Bold}.ttf

# 2) 出图
python3 store-assets/generate.py            # 全部语言 + 安全区示意
python3 store-assets/generate.py --preview  # 只看一张 1024 预览，方便改字改色时快速迭代
```

## 8. 上传前检查清单

- [ ] 尺寸恰好 1024×500，格式为 JPEG 或 RGB PNG（无 alpha）
- [ ] 缩到 1/3（约 341×167）时标语仍能一眼读完
- [ ] 无 `#1` / `Best` / `Top` / `New` / `Free` / `Download` / 商店徽章 / 第三方 logo
- [ ] 无手机外框、无截图边框、无价格与促销信息
- [ ] 正中 512×250 附近没有关键内容（未来可能挂预览视频）
- [ ] 中英文各一张，与对应语言的商品详情一致，并填好 ≤140 字符 alt text
- [ ] 与 512×512 图标并排看一遍，没有「图标放大版」的重复感
