from PIL import Image
import os

src = r"C:\Users\shige\.grok\agent-host-daemon\projects\D-01-ATAK-Workspace-thirdparty-Plagin-SkyCast-Sim-SkyCast-Sim\assets\image-1de1b5f2-1179-4cfe-8b19-8058940335fe.png"
out = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res", "drawable", "ic_launcher.png"))

img = Image.open(src).convert("RGBA")
pixels = img.load()
w, h = img.size
min_x, min_y, max_x, max_y = w, h, 0, 0
for y in range(h):
    for x in range(w):
        r, g, b, a = pixels[x, y]
        if a > 16 and (r > 18 or g > 18 or b > 18):
            if x < min_x:
                min_x = x
            if y < min_y:
                min_y = y
            if x > max_x:
                max_x = x
            if y > max_y:
                max_y = y

pad = int(max(max_x - min_x, max_y - min_y) * 0.12)
min_x = max(0, min_x - pad)
min_y = max(0, min_y - pad)
max_x = min(w - 1, max_x + pad)
max_y = min(h - 1, max_y + pad)
crop = img.crop((min_x, min_y, max_x + 1, max_y + 1))

side = max(crop.size)
canvas = Image.new("RGBA", (side, side), (0, 0, 0, 255))
ox = (side - crop.size[0]) // 2
oy = (side - crop.size[1]) // 2
canvas.paste(crop, (ox, oy))
icon = canvas.resize((192, 192), Image.Resampling.LANCZOS)
os.makedirs(os.path.dirname(out), exist_ok=True)
icon.save(out, "PNG")
print("src", img.size, "crop", crop.size, "wrote", out, icon.size)
