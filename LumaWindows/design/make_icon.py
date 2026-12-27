from pathlib import Path

from PIL import Image, ImageDraw

root = Path(__file__).resolve().parents[1]
asset = root / "lumawindows" / "assets"
asset.mkdir(exist_ok=True)
image = Image.new("RGBA", (256, 256))
draw = ImageDraw.Draw(image)
draw.rounded_rectangle((16, 16, 240, 240), 53, fill="#66ccff")
draw.rounded_rectangle((50, 28, 206, 37), 4, fill="#8fdbff")
draw.line((87, 170, 162, 79), fill="#184d67", width=25)
draw.ellipse((74, 159, 99, 184), fill="#184d67")
draw.ellipse((149, 66, 174, 91), fill="#184d67")
draw.line((117, 134, 162, 79), fill="#edfaff", width=13)
draw.ellipse((156, 73, 168, 85), fill="#edfaff")
image.save(asset / "luma.ico", sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
