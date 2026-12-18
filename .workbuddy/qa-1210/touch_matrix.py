from PIL import Image

CROP = (856, 1010, 1023, 1160)  # switch + extended hit area
STEPS = [
    ("00_before", "E:/projects/ScreenRotator3/.workbuddy/qa-1210/m0.png"),
    ("A_center", "E:/projects/ScreenRotator3/.workbuddy/qa-1210/mA.png"),
    ("B_title", "E:/projects/ScreenRotator3/.workbuddy/qa-1210/mB.png"),
    ("C_above20", "E:/projects/ScreenRotator3/.workbuddy/qa-1210/mC.png"),
    ("D_left10", "E:/projects/ScreenRotator3/.workbuddy/qa-1210/mD.png"),
    ("E_below25", "E:/projects/ScreenRotator3/.workbuddy/qa-1210/mE.png"),
]

tiles = []
for _, path in STEPS:
    im = Image.open(path).crop(CROP)
    tiles.append(im)

w, h = tiles[0].size
gap = 12
out = Image.new("RGB", (w * len(tiles) + gap * (len(tiles) - 1), h), (245, 245, 245))
for i, t in enumerate(tiles):
    out.paste(t, (i * (w + gap), 0))
out = out.resize((out.width * 2, out.height * 2), Image.LANCZOS)
out.save("E:/projects/ScreenRotator3/.workbuddy/qa-1210/T2_matrix_strip.png")
print("saved", out.size, "order:", [s[0] for s in STEPS])
