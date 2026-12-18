import sys, glob, os
from PIL import Image

for path in sys.argv[1:]:
    im = Image.open(path)
    w, h = im.size
    scale = 540 / w
    im = im.convert("RGB").resize((540, int(h * scale)), Image.LANCZOS)
    out = os.path.splitext(path)[0] + "_s.jpg"
    im.save(out, quality=82)
    print(out, im.size, os.path.getsize(out))
