#!/usr/bin/env python3
"""
generate_launcher_simplified.py — Muse launcher 简化版(C 方案 launcher)

策略:
- 背景:深紫 #5E35B1 单色(去除 light 渐变,让 figure 自然凸显)
- Figure:保留源原图多色渐变(brand identity)
- fill_ratio:0.7(launcher 安全区内)
- 5 densities × square = 10 个 PNG

in-app logo 不变,继续使用源原图 + 当前 generate_inapp_logo.py 输出。
"""

from pathlib import Path
from PIL import Image

SOURCE_PNG = Path(r"E:\mm-project\ai-project\logo\灵犀\1080-透明.png")
RES_MIPMAP_DIR = Path(r"E:\mm-project\ai-project\Muse\android\app\src\main\res")

# 简化 launcher 专用色板
LAUNCHER_BG = (94, 53, 177)  # #5E35B1 深紫(单色,与渐变版的 top 同色)

COMPOSITE_SIZES = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}


def figure_only(source: Image.Image, canvas_size: int, fill_ratio: float = 0.7) -> Image.Image:
    canvas = Image.new("RGBA", (canvas_size, canvas_size), (0, 0, 0, 0))
    alpha = source.split()[3]
    bbox = alpha.getbbox()
    if not bbox:
        raise ValueError("figure bbox empty")
    cropped = source.crop(bbox)
    target = int(round(canvas_size * fill_ratio))
    w, h = cropped.size
    ratio = min(target / w, target / h)
    new_w, new_h = int(round(w * ratio)), int(round(h * ratio))
    resized = cropped.resize((new_w, new_h), Image.LANCZOS)
    x, y = (canvas_size - new_w) // 2, (canvas_size - new_h) // 2
    canvas.paste(resized, (x, y), resized)
    return canvas


def make_launcher_simplified(source: Image.Image, size: int, fill_ratio: float = 0.7) -> Image.Image:
    """深紫单色背景 + figure(原色)"""
    bg = Image.new("RGB", (size, size), LAUNCHER_BG)
    fg = figure_only(source, size, fill_ratio)
    bg.paste(fg, (0, 0), fg)
    return bg


def main():
    print(f"Source: {SOURCE_PNG}")
    source = Image.open(SOURCE_PNG).convert("RGBA")
    print(f"Source size: {source.size} mode: {source.mode}")

    for dir_name, size in COMPOSITE_SIZES.items():
        d = RES_MIPMAP_DIR / dir_name
        d.mkdir(parents=True, exist_ok=True)
        sq = make_launcher_simplified(source, size, fill_ratio=0.7)
        sq_path = d / "ic_launcher_composite.png"
        sq.save(sq_path, optimize=True)
        print(f"✓ {sq_path} ({size}x{size})")
        # round version (圆 mask)
        from PIL import ImageDraw
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).ellipse((0, 0, size - 1, size - 1), fill=255)
        result = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        result.paste(sq.convert("RGBA"), (0, 0), mask)
        rd_path = d / "ic_launcher_composite_round.png"
        result.save(rd_path, optimize=True)
        print(f"✓ {rd_path} ({size}x{size}, round)")

    print(f"\n✅ Launcher simplified version regenerated (BG={LAUNCHER_BG}, fill=0.7)")


if __name__ == "__main__":
    main()