from PIL import Image, ImageDraw
import os

size = 192
img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
d = ImageDraw.Draw(img)
d.rounded_rectangle((8, 8, size - 8, size - 8), radius=36, fill=(18, 52, 86, 255))
d.ellipse((108, 28, 164, 84), fill=(255, 196, 64, 255))
d.ellipse((36, 78, 92, 134), fill=(230, 238, 246, 255))
d.ellipse((68, 62, 140, 134), fill=(236, 242, 248, 255))
d.ellipse((112, 82, 164, 134), fill=(220, 230, 240, 255))
d.rounded_rectangle((48, 104, 152, 142), radius=18, fill=(226, 234, 242, 255))
for x, y in ((62, 150), (90, 158), (118, 150), (146, 158)):
    d.polygon([(x, y), (x - 6, y + 16), (x + 6, y + 16)], fill=(90, 180, 230, 255))
    d.ellipse((x - 6, y + 10, x + 6, y + 22), fill=(90, 180, 230, 255))

out = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res", "drawable", "ic_launcher.png")
out = os.path.abspath(out)
os.makedirs(os.path.dirname(out), exist_ok=True)
img.save(out, "PNG")
print("wrote", out, img.size)
