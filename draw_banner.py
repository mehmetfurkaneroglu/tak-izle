"""Draws app/src/main/res/drawable-nodpi/banner.png, the tile on the TV's home screen. Needs Pillow."""
from PIL import Image, ImageDraw, ImageFont

S, W, H = 4, 640, 360
GROUND, INK = (0xD9, 0xF2, 0x6B), (0x1C, 0x24, 0x08)
MARK, GAP, TEXT = 150, 26, "Tak İzle"

image = Image.new("RGB", (W * S, H * S), GROUND)
draw = ImageDraw.Draw(image)
font = ImageFont.truetype("app/src/main/res/font/outfit.ttf", 88 * S)
font.set_variation_by_axes([500])
left, _, right, _ = draw.textbbox((0, 0), TEXT, font=font)
k = MARK / 100 * S
# The mark's ink runs from 10 to 88 of its 100 units.
x0 = (W * S - (78 * k + GAP * S + right - left)) / 2 - 10 * k
y0 = (H * S - 100 * k) / 2


def at(x, y):
    return x0 + x * k, y0 + y * k


corners = [at(42, 24), at(82, 50), at(42, 76)]
draw.polygon(corners, fill=INK)
for a, b in zip(corners, corners[1:] + corners[:1]):
    draw.line([a, b], fill=INK, width=round(12 * k))
for x, y in corners:
    draw.ellipse([x - 6 * k, y - 6 * k, x + 6 * k, y + 6 * k], fill=INK)
for y in (33, 58):
    x, top = at(10, y)
    draw.rounded_rectangle([x, top, x + 20 * k, top + 9 * k], radius=4.5 * k, fill=INK)
_, top, _, bottom = draw.textbbox((0, 0), "Tak", font=font)
draw.text((x0 + 88 * k + GAP * S - left, H * S / 2 - (top + bottom) / 2), TEXT, font=font, fill=INK)
image.resize((W, H), Image.LANCZOS).save("app/src/main/res/drawable-nodpi/banner.png", optimize=True)
