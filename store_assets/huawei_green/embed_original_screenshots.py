# -*- coding: utf-8 -*-
"""
Word 从 HTML 导入时会按显示尺寸重采样图片（1080px -> 468px）。
本脚本按 document.xml 中的引用顺序，把 docx 包内 word/media 的 5 张图
无损替换回 screenshots/ 下的原始高分辨率 JPG（不改 XML、不改显示尺寸）。
用法: python embed_original_screenshots.py
"""
import os
import re
import shutil
import zipfile

BASE = os.path.dirname(os.path.abspath(__file__))
DOCX = os.path.join(BASE, "华为绿色应用认证权限使用说明.docx")
SHOTS = os.path.join(BASE, "screenshots")

# 文档中图片出现顺序（与 HTML 图 1～图 5 一致）
ORDER = [
    "android.permission.SYSTEM_ALERT_WINDOW-1.jpg",
    "android.permission.SYSTEM_ALERT_WINDOW-2.jpg",
    "android.permission.SYSTEM_ALERT_WINDOW-3.jpg",
    "android.permission.POST_NOTIFICATIONS-1.jpg",
    "android.permission.POST_NOTIFICATIONS-2.jpg",
]

zin = zipfile.ZipFile(DOCX)
doc_xml = zin.read("word/document.xml").decode("utf-8")
rels_xml = zin.read("word/_rels/document.xml.rels").decode("utf-8")

# rId -> target
rel_map = dict(re.findall(r'Id="([^"]+)"[^>]*Target="(media/[^"]+)"', rels_xml))
embed_ids = re.findall(r'r:embed="([^"]+)"', doc_xml)
# 去重保序（同一张图若被引用多次只取首次）
seen, ordered = set(), []
for rid in embed_ids:
    if rid not in seen:
        seen.add(rid)
        ordered.append(rid)
assert len(ordered) == len(ORDER), f"docx images {len(ordered)} != expected {len(ORDER)}: {ordered}"

# 校验目标均为 mediia/imageN.jpeg 形态
targets = []
for rid, fname in zip(ordered, ORDER):
    tgt = rel_map.get(rid)
    assert tgt, f"rId {rid} not found in rels"
    targets.append(("word/" + tgt, os.path.join(SHOTS, fname)))
    print(f"{rid} -> word/{tgt}  <=  {fname}")

# 重写 zip：替换 media，其余条目原样保留
tmp = DOCX + ".tmp"
with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as zout:
    for item in zin.infolist():
        data = zin.read(item.filename)
        for member, src_path in targets:
            if item.filename == member:
                data = open(src_path, "rb").read()
                break
        zout.writestr(item, data)
zin.close()
os.replace(tmp, DOCX)
print("replaced", os.path.getsize(DOCX), "bytes")
