#!/usr/bin/env python3
# python3 gen_font.py FONT.otf ../src/font.bin
import sys
from PIL import Image, ImageDraw, ImageFont
W, H = 20, 22
f = ImageFont.truetype(sys.argv[1], 16)
out = bytearray()
for ch in [chr(c) for c in range(32, 127)] + ["\u2192"]:
    im = Image.new("L", (W, H))
    ImageDraw.Draw(im).text((0, 16), ch, font=f, fill=255, anchor="ls")
    out.append(min(W, round(f.getlength(ch))))
    out += im.tobytes()
open(sys.argv[2], "wb").write(out)
