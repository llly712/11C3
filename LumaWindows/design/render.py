"""Render the two static desktop proposals. Run with Pillow on Windows."""

from colorsys import hsv_to_rgb
from functools import lru_cache
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = Path(__file__).parent
SIZE = 1366, 768


@lru_cache
def font(size, bold=False):
    return ImageFont.truetype("C:/Windows/Fonts/" + ("msyhbd.ttc" if bold else "msyh.ttc"), size)


def artwork(canvas, center):
    wand = Image.new("RGBA", (104, 414))
    draw = ImageDraw.Draw(wand)
    diffuser = Image.new("RGB", (76, 260))
    diffuser_draw = ImageDraw.Draw(diffuser)
    for x in range(76):
        level = 1 - abs(x - 28) / 55
        diffuser_draw.line((x, 0, x, 260),
                           fill=(round(100 + 120 * level), round(188 + 61 * level), 255))
    silhouette = Image.new("L", diffuser.size)
    ImageDraw.Draw(silhouette).rounded_rectangle((0, 0, 75, 259), 35, fill=255)
    wand.paste(diffuser, (15, 10), silhouette)
    shine = Image.new("RGBA", wand.size)
    ImageDraw.Draw(shine).rounded_rectangle((24, 21, 47, 235), 11, fill=(248, 253, 255, 86))
    wand.alpha_composite(shine)
    draw.rounded_rectangle((14, 250, 92, 403), 28, fill="#c5d3dc")
    draw.rounded_rectangle((14, 248, 86, 397), 25, fill="#f4f8fa")
    draw.rectangle((14, 260, 89, 265), fill="#dae7ef")
    draw.rounded_rectangle((46, 285, 62, 311), 8, fill="#a5b3bf")
    draw.ellipse((49, 292, 59, 302), fill="#d6e4ed")
    tilted = wand.rotate(-31, expand=True, resample=Image.Resampling.BICUBIC)
    x, y = center
    origin = (x - tilted.width // 2, y - tilted.height // 2)
    soft = Image.new("RGBA", canvas.size)
    soft.paste((102, 204, 255, 148), (origin[0] - 8, origin[1] + 12,
               origin[0] + tilted.width - 8, origin[1] + tilted.height + 12), tilted.getchannel("A"))
    canvas.alpha_composite(soft.filter(ImageFilter.GaussianBlur(29)))
    canvas.alpha_composite(tilted, origin)


def scheme(stage):
    bg, side, paper, ink, muted, line, chip, strong = (
        ("#10151e", "#10151e", "#151e2a", "#edf4fc", "#a1afc1", "#2b3747", "#202b3a", "#66ccff")
        if stage else
        ("#f7f9fc", "#edf3f8", "#ffffff", "#1d2a39", "#56677b", "#dce6ef", "#edf3f8", "#0079ab")
    )
    canvas = Image.new("RGBA", SIZE, bg)
    draw = ImageDraw.Draw(canvas)

    def box(coords, fill, radius=12, outline=None):
        draw.rounded_rectangle(coords, radius, fill=fill, outline=outline, width=1)

    def label(x, y, message, size=15, color=ink, bold=False, anchor="lt"):
        draw.text((x, y), message, fill=color, font=font(size, bold), anchor=anchor)

    def icon(x, y, kind, color):
        if kind == "control":
            for j, shift in enumerate((4, 10, 6)):
                draw.line((x + j * 6, y, x + j * 6, y + 14), fill=color, width=2)
                draw.line((x - 2 + j * 6, y + shift, x + 2 + j * 6, y + shift), fill=color, width=3)
        elif kind == "score":
            draw.line((x + 5, y + 11, x + 5, y + 1, x + 13, y - 1, x + 13, y + 9), fill=color, width=2)
            draw.ellipse((x, y + 9, x + 6, y + 14), fill=color)
            draw.ellipse((x + 8, y + 7, x + 14, y + 12), fill=color)
        else:
            draw.ellipse((x, y, x + 14, y + 14), outline=color, width=2)
            draw.ellipse((x + 5, y + 5, x + 9, y + 9), fill=color)

    # Desktop title bar and navigation
    draw.rectangle((0, 0, 1366, 45), fill=side)
    draw.line((0, 45, 1366, 45), fill=line)
    box((23, 13, 42, 32), "#66ccff", 6)
    draw.line((28, 27, 36, 18), fill="#174767", width=2)
    label(53, 14, "LumaWindows", 14, bold=True)
    label(1233, 14, "—      □      ×", 16, muted)
    nav = 74 if stage else 173
    draw.rectangle((0, 46, nav, 768), fill=side)
    draw.line((nav, 46, nav, 768), fill=line)
    for i, (title, symbol) in enumerate(zip(("控制", "灯谱", "设置"), ("control", "score", "settings"))):
        y = 91 + i * 60
        if i == 0:
            box((13, y - 12, nav - 13, y + 36), "#223b4e" if stage else "#d5ecfa")
        icon(30, y + 5, symbol, strong if i == 0 else muted)
        if not stage:
            label(58, y + 3, title, 16, strong if i == 0 else muted, i == 0)

    x = nav + 31
    right = 1328
    panel = 822 if stage else 857
    title = "11C3 V2 荧光棒"
    label(x, 75, title, 23, bold=True)
    chevron = x + round(draw.textlength(title, font=font(23, True))) + 13
    draw.line((chevron, 85, chevron + 4, 89, chevron + 8, 85), fill=muted, width=2)
    label(x, 110, "模拟设备 · 蓝牙界面预览", 13, muted)
    box((right - 129, 78, right, 115), chip)
    label(right - 64, 96, "切换设备", 14, ink, False, "mm")

    # Full-height preview stage.
    bounds = (x, 148, panel - 24, 715)
    box(bounds, paper, 22, line)
    scene = Image.new("RGBA", (bounds[2] - bounds[0] - 2, bounds[3] - bounds[1] - 2))
    sd = ImageDraw.Draw(scene)
    w, h = scene.size
    for y in range(h):
        t = y / h
        top, bottom = ((18, 27, 41), (24, 41, 59)) if stage else ((238, 247, 254), (221, 236, 248))
        sd.line((0, y, w, y), fill=tuple(round(a + (b - a) * t) for a, b in zip(top, bottom)))
    if stage:
        for j in range(26, h, 33):
            for i in range(28, w, 33):
                sd.point((i, j), "#4c6279")
    else:
        sd.ellipse((w // 2 - 141, 435, w // 2 + 141, 489), fill="#d4e6f5")
        sd.ellipse((w // 2 - 87, 448, w // 2 + 87, 482), fill="#cde2f1")
    mask = Image.new("L", scene.size)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, w - 1, h - 1), 21, fill=255)
    canvas.paste(scene, (x + 1, 149), mask)
    artwork(canvas, ((x + bounds[2]) // 2, 403))
    label(x + 23, 172, "灯光预览", 15, muted)
    label(x + 24, 678, "拖动查看设备", 13, muted)
    icon(bounds[2] - 38, 677, "score", strong)

    box((panel, 148, right, 715), paper, 22, line)
    a, b = panel + 24, right - 24
    label(a, 172, "灯光", 21, bold=True)
    label(a, 205, "已开启 · 常亮", 13, muted)
    draw.ellipse((b - 63, 164, b, 227), fill="#66ccff")
    cx, cy = b - 31, 195
    draw.arc((cx - 11, cy - 10, cx + 11, cy + 12), 308, 232, fill="#102b3b", width=3)
    draw.line((cx, cy - 12, cx, cy + 1), fill="#102b3b", width=3)
    label(a, 249, "灯效", 14, muted)
    gap = 7
    width = (b - a - gap * 4) // 5
    for i, value in enumerate(("常亮", "呼吸", "彩虹", "打歌", "爆闪")):
        left = a + i * (width + gap)
        box((left, 274, left + width, 311), "#223b4e" if stage and not i else "#d5ecfa" if not i else chip)
        label(left + width // 2, 292, value, 14, strong if not i else ink, not i, "mm")
    label(a, 334, "颜色", 15, bold=True)
    label(b, 336, "更多颜色  ···", 13, muted, False, "rt")
    pw, ph = b - a, 111 if stage else 100
    picker = Image.new("RGB", (pw, ph))
    picker.putdata([tuple(round(v * 255) for v in hsv_to_rgb(i / pw, 1 - j / ph, 1))
                    for j in range(ph) for i in range(pw)])
    pm = Image.new("L", picker.size)
    ImageDraw.Draw(pm).rounded_rectangle((0, 0, pw - 1, ph - 1), 11, fill=255)
    canvas.paste(picker, (a, 362), pm)
    k = (a + round(pw * .555), 362 + round(ph * .4))
    draw.ellipse((k[0] - 10, k[1] - 10, k[0] + 10, k[1] + 10), fill="#66ccff", outline="#ffffff", width=3)
    label(a, 495, "亮度", 15, bold=True)
    label(b, 495, "72%", 14, muted, False, "rt")
    box((a, 527, b, 537), chip, 5)
    slider = a + round((b - a) * .72)
    box((a, 527, slider, 537), "#66ccff", 5)
    draw.ellipse((slider - 8, 524, slider + 8, 540), fill=paper, outline=strong, width=2)
    label(a, 573, "常用颜色", 15, bold=True)
    label(b, 574, "收藏当前色  ＋", 13, muted, False, "rt")
    for i, color in enumerate(("#66ccff", "#f0a6cd", "#ae9aee", "#f3d790", "#7ddcb9", "#fc8e7e", "#fafafa")):
        swatch = a + i * 46
        if i == 0:
            draw.ellipse((swatch - 2, 602, swatch + 34, 638), outline=strong, width=2)
        draw.ellipse((swatch + 2, 606, swatch + 30, 634), fill=color, outline=line)
    draw.line((a, 656, b, 656), fill=line)
    label(a, 674, "天依蓝", 14, strong, True)
    label(a + 62, 674, "#66CCFF", 13, muted)
    draw.line([(b - 9, 687), (b - 17, 680), (b - 17, 675), (b - 13, 673),
               (b - 9, 676), (b - 5, 673), (b - 1, 675), (b - 1, 680), (b - 9, 687)],
              fill=strong, width=2)
    canvas.convert("RGB").save(HERE / ("B-深色舞台.png" if stage else "A-浅色设备台.png"))


if __name__ == "__main__":
    scheme(False)
    scheme(True)
