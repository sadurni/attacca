"""Attacca'em'up's Homebrew Channel icon (128 x 48): a night street, a ghoul, a sight, the name."""
import sys
from PIL import Image, ImageDraw, ImageFont

def main(out):
    im = Image.new("RGBA", (128, 48))
    d = ImageDraw.Draw(im)
    for y in range(48):
        k = y / 47
        d.line([(0, y), (127, y)], fill=(int(20 + 30 * k), int(14 + 16 * k), int(40 + 20 * k), 255))
    d.ellipse([100, 4, 116, 20], fill=(235, 232, 210, 255))
    # Houses.
    for x, h in ((0, 18), (14, 26), (30, 14), (84, 22), (98, 30), (114, 16)):
        d.rectangle([x, 48 - h, x + 13, 47], fill=(28, 26, 38, 255))
    # A ghoul.
    d.rectangle([60, 18, 68, 26], fill=(120, 140, 100, 255))
    d.rectangle([58, 27, 70, 39], fill=(70, 50, 60, 255))
    d.rectangle([49, 28, 58, 31], fill=(120, 140, 100, 255))
    d.rectangle([70, 28, 79, 31], fill=(120, 140, 100, 255))
    d.rectangle([59, 40, 62, 47], fill=(50, 40, 45, 255))
    d.rectangle([66, 40, 69, 47], fill=(50, 40, 45, 255))
    d.point([(62, 21), (66, 21)], fill=(255, 220, 60, 255))
    # The sight on its head.
    d.ellipse([56, 14, 72, 30], outline=(235, 60, 60, 255), width=1)
    d.line([(64, 10), (64, 15)], fill=(235, 60, 60, 255))
    d.line([(64, 29), (64, 34)], fill=(235, 60, 60, 255))
    try:
        font = ImageFont.truetype("arialbd.ttf", 11)
    except OSError:
        font = ImageFont.load_default()
    d.text((3, 2), "Attacca'em'up", font=font, fill=(0, 0, 0, 255))
    d.text((2, 1), "Attacca'em'up", font=font, fill=(240, 70, 50, 255))
    im.save(out)

if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "icon.png")
