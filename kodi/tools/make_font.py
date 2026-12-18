#!/usr/bin/env python3
"""Makes src/font.h: printable ASCII (32 ... 126) as an alpha texture, 16 glyphs a row, each 16 x 32
texels, from a monospaced TrueType font (DejaVu Sans Mono Bold; its licence allows this).

    python make_font.py <DejaVuSansMono-Bold.ttf> [out: ../src/font.h]

Needs Pillow."""
import os
import sys
from PIL import Image, ImageDraw, ImageFont

COLUMNS, ROWS, CW, CH = 16, 6, 16, 32
ttf = sys.argv[1]
out = sys.argv[2] if len(sys.argv) > 2 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "font.h")
S = 4  # drawn larger, then scaled down
font = ImageFont.truetype(ttf, int(CH * 0.78 * S))
atlas = Image.new("L", (COLUMNS * CW, ROWS * CH), 0)
for i, code in enumerate(range(32, 127)):
    cell = Image.new("L", (CW * S, CH * S), 0)
    d = ImageDraw.Draw(cell)
    # Centred in its cell; the font's own advance is a little wider than half its height.
    d.text((CW * S / 2, CH * S * 0.53), chr(code), font=font, fill=255, anchor="mm")
    cell = cell.resize((CW, CH), Image.LANCZOS)
    atlas.paste(cell, ((i % COLUMNS) * CW, (i // COLUMNS) * CH))
data = atlas.tobytes()
with open(out, "w", newline="\n") as f:
    f.write("// Made by tools/make_font.py from DejaVu Sans Mono Bold (Bitstream Vera licence and public domain).\n")
    f.write("#pragma once\n\nstatic const unsigned char FONT_ALPHA[%d] = {\n" % len(data))
    for k in range(0, len(data), 32):
        f.write("    " + ",".join(str(b) for b in data[k:k + 32]) + ",\n")
    f.write("};\n")
print("font.h", len(data), "bytes")
