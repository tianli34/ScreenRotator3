# -*- coding: utf-8 -*-
"""
把审核材料源 HTML 转成 Word 导入友好的中间页（_word.html）：
- CSS grid / flex 换成表格（Word 导入不支持 grid/flex）
- 图片写死像素宽高（Word 忽略 max-height / max-width）
- 去掉页面灰底与 body 居中内边距（页边距改由 Word PageSetup 控制）
- 长类名 / 长代码插入零宽空格，避免 Word 表格里不折行导致撑破列宽
产物 _word.html 供 PowerShell 里 Word COM 打开并另存为 .docx。
"""
import os
import re

BASE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(BASE, "华为绿色应用认证权限使用说明.html")
OUT = os.path.join(BASE, "_word.html")

html = open(SRC, "r", encoding="utf-8").read()

# ---------- 1. 去灰底 + body 不再模拟纸张内边距 ----------
html = html.replace("  html { background: #eee; }\n", "")
html = re.sub(
    r"  body \{\s*margin: 0 auto;\s*padding: 18mm 16mm;\s*max-width: 210mm;",
    "  body {\n    margin: 0;\n    padding: 0;",
    html,
)

# ---------- 2. 分页符改为 Word 认得的写法 ----------
html = html.replace(
    '<div class="page-break"></div>',
    '<br clear="all" style="page-break-before: always;">',
)

# ---------- 3. 权限表固定列宽（Word 不认 nth-child / auto 布局会挤窄说明列） ----------
html = html.replace(
    '<table class="perm">',
    '<table class="perm" style="table-layout: fixed; width: 100%;">',
)
html = html.replace(
    '<th style="width: 8mm;">序号</th>', '<th style="width: 11mm;">序号</th>'
)
html = html.replace(
    '<th style="width: 8mm;">', '<th style="width: 11mm;">'  # 源文件可能是紧凑写法
)
html = html.replace('<th>权限名称</th>', '<th style="width: 36mm;">权限名称</th>')
html = html.replace('<th>使用场景说明</th>', '<th style="width: 69mm;">使用场景说明</th>')
html = html.replace(
    '<th style="width: 42mm;">调用路径</th>',
    '<th style="width: 40mm;">调用路径</th>',
)
html = html.replace(
    '<th style="width: 24mm;">场景截图</th>',
    '<th style="width: 22mm;">场景截图</th>',
)
html = html.replace(
    '<td><span class="pname">', '<td style="width: 36mm;"><span class="pname">'
)
for content in ("1", "2"):
    html = html.replace(
        f'<td style="text-align:center;">{content}</td>',
        f'<td style="text-align:center; width: 11mm;">{content}</td>',
    )
html = html.replace(
    '<td style="text-align:center;">图 1～图 3</td>',
    '<td style="text-align:center; width: 22mm;">图 1～图 3</td>',
)
html = html.replace(
    '<td style="text-align:center;">图 4、图 5</td>',
    '<td style="text-align:center; width: 22mm;">图 4、图 5</td>',
)

# ---------- 4. 长代码插零宽空格，保证 Word 窄列可折行 ----------
def add_zwsp(m):
    inner = m.group(1)
    inner = re.sub(r"([._])", "\\1\u200b", inner)
    return '<span class="mono">' + inner + "</span>"


html = re.sub(r'<span class="mono">(.*?)</span>', add_zwsp, html, flags=re.S)

# ---------- 5. 截图区：grid 两列 -> 表格（图3 横图独占一行） ----------
m = re.search(r'<div class="gallery">(.*?)</div>\s*\n\s*<div class="sign">', html, re.S)
assert m, "gallery block not found"
gallery_inner = m.group(1)
figures = re.findall(r"<figure[^>]*>.*?</figure>", gallery_inner, re.S)
assert len(figures) == 5, f"expect 5 figures, got {len(figures)}"


def fig_block(fig_html, w_px, h_px, align="center"):
    src = re.search(r'<img[^>]*src="([^"]+)"', fig_html).group(1)
    cap = re.search(r"<figcaption>(.*?)</figcaption>", fig_html, re.S).group(1)
    fm = re.search(r'<span class="file">(.*?)</span>', cap, re.S)
    fname = fm.group(1).strip() if fm else ""
    cap_body = re.sub(r'<span class="file">.*?</span>', "", cap, flags=re.S).strip()
    cap_body = re.sub(r"\s*\n\s*", "", cap_body)
    s = (
        f'<div style="text-align:{align};margin:0 0 2.2mm;">'
        f'<img src="{src}" width="{w_px}" height="{h_px}" '
        f'style="border:0.6pt solid #bbb;" alt=""></div>\n'
        f'<div style="font-size:8.8pt;line-height:1.55;text-align:left;color:#222;">'
        f"{cap_body}"
    )
    if fname:
        s += (
            '<div style="font-family:Consolas,\'Courier New\',monospace;'
            f'font-size:8pt;color:#333;">{fname}</div>'
        )
    s += "</div>"
    return s


# 竖图 54mm 宽 = 204px，高 204 * 2400/1080 ≈ 453px；横图 118mm 宽 = 446px，高 ≈ 201px
PORTRAIT = (204, 453)
LANDSCAPE = (446, 201)

cells = [fig_block(f, *PORTRAIT) for f in figures]
landscape = fig_block(figures[2], *LANDSCAPE)

def row2(left, right):
    return (
        "<tr>\n"
        f'  <td style="width:50%;border:none;padding:0 5mm 6mm 0;vertical-align:top;">{left}</td>\n'
        f'  <td style="width:50%;border:none;padding:0 0 6mm 5mm;vertical-align:top;">{right}</td>\n'
        "</tr>\n"
    )

gallery_table = (
    '<table cellspacing="0" cellpadding="0" '
    'style="width:100%;border-collapse:collapse;border:none;margin:3mm 0 0;">\n'
    + row2(cells[0], cells[1])
    + "<tr>\n"
    + f'  <td colspan="2" style="border:none;padding:0 0 6mm 0;vertical-align:top;">{landscape}</td>\n'
    + "</tr>\n"
    + row2(cells[3], cells[4])
    + "</table>"
)

html = re.sub(
    r'<div class="gallery">.*?</div>\s*\n\s*<div class="sign">',
    lambda _: gallery_table + '\n\n<div class="sign">',
    html,
    count=1,
    flags=re.S,
)

# ---------- 6. 签名区：flex -> 右对齐段落 ----------
html = re.sub(
    r'<div class="sign">.*?</div>',
    '<p style="margin:9mm 0 0;text-align:right;font-size:10.5pt;">'
    "开发者（签字）：田立　　　　　　日期：2026 年 12 月 17 日</p>",
    html,
    count=1,
    flags=re.S,
)

# ---------- 7. Word 命名空间 ----------
html = html.replace(
    '<html lang="zh-CN">',
    '<html lang="zh-CN" xmlns:o="urn:schemas-microsoft-com:office:office" '
    'xmlns:w="urn:schemas-microsoft-com:office:word" '
    'xmlns="http://www.w3.org/TR/REC-html40">',
)

open(OUT, "w", encoding="utf-8", newline="\n").write(html)
print("written", OUT, len(html), "chars; figures:", len(figures))
