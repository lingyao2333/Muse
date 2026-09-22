#!/usr/bin/env python3
"""
regenerate_launcher_icons.py — Muse launcher icons 完整修复

源文件:E:\\mm-project/ai-project/logo/灵犀/1080-透明.png(RGBA 透明背景,figure 占 80%)

问题诊断:Android 14 + Pixel launcher + adaptive-icon XML 会让 foreground 不渲染(themed icon 兼容问题)
解决方案:** composite PNG(背景 + 前景合一)+ bitmap XML wrapper(绕开 adaptive-icon mask 处理)**

输出:
- mipmap-{m,h,x,xx,xxx}hdpi/ic_launcher_composite.png + ic_launcher_composite_round.png (5 尺寸 × 2)
- mipmap-anydpi-v26/ic_launcher.xml — bitmap wrapper
- mipmap-anydpi-v26/ic_launcher_round.xml — bitmap wrapper
- core/designsystem/src/main/res/drawable/ic_muse_logo_foreground.png (用于 LoginScreen)
"""

from pathlib import Path
from PIL import Image, ImageDraw

SOURCE_PNG = Path(r"E:\mm-project\ai-project\logo\灵犀\1080-透明.png")
RES_MIPMAP_DIR = Path(r"E:\mm-project\ai-project\Muse\android\app\src\main\res")
RES_DRAWABLE_DIR = Path(
    r"E:\mm-project\ai-project\Muse\android\core\designsystem\src\main\res\drawable"
)

# Muse 紫青渐变
PURPLE_TOP = (94, 53, 177)   # #5E35B1
PURPLE_BOT = (234, 221, 255)  # #EADDFF

# 各 density 下 ic_launcher.composite 的尺寸
COMPOSITE_SIZES = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}


def gradient_bg(size: int) -> Image.Image:
    canvas = Image.new("RGB", (size, size), PURPLE_TOP)
    draw = ImageDraw.Draw(canvas)
    for y in range(size):
        t = y / max(1, size - 1)
        r = int(PURPLE_TOP[0] * (1 - t) + PURPLE_BOT[0] * t)
        g = int(PURPLE_TOP[1] * (1 - t) + PURPLE_BOT[1] * t)
        b = int(PURPLE_TOP[2] * (1 - t) + PURPLE_BOT[2] * t)
        draw.line([(0, y), (size, y)], fill=(r, g, b))
    return canvas


def figure_only(source: Image.Image, canvas_size: int, fill_ratio: float = 0.7) -> Image.Image:
    """前景图(figure + 透明背景)"""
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


def make_composite(source: Image.Image, size: int, fill_ratio: float = 0.7) -> Image.Image:
    """合成:紫青渐变背景 + 居中 figure(透明覆盖)"""
    bg = gradient_bg(size)
    fg = figure_only(source, size, fill_ratio)
    bg.paste(fg, (0, 0), fg)
    return bg


def make_composite_round(source: Image.Image, size: int, fill_ratio: float = 0.7) -> Image.Image:
    """合成圆角版本(圆形 mask)"""
    composite = make_composite(source, size, fill_ratio).convert("RGBA")
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, size - 1, size - 1), fill=255)
    result = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    result.paste(composite, (0, 0), mask)
    return result


def write_bitmap_xml(out_dir: Path, name: str, src: str):
    xml_path = out_dir / "mipmap-anydpi-v26" / name
    xml_path.write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<bitmap xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:src="@mipmap/{src}" />\n',
        encoding="utf-8",
    )
    print(f"✓ {xml_path}")


def main():
    print(f"Source: {SOURCE_PNG}")
    source = Image.open(SOURCE_PNG).convert("RGBA")
    print(f"Source size: {source.size} mode: {source.mode}")

    # 1. Composite PNG (5 densities × 2 = square + round)
    for dir_name, size in COMPOSITE_SIZES.items():
        d = RES_MIPMAP_DIR / dir_name
        d.mkdir(parents=True, exist_ok=True)
        sq = make_composite(source, size, fill_ratio=0.7)
        sq_path = d / "ic_launcher_composite.png"
        sq.save(sq_path, optimize=True)
        print(f"✓ {sq_path} ({size}x{size})")
        rd = make_composite_round(source, size, fill_ratio=0.7)
        rd_path = d / "ic_launcher_composite_round.png"
        rd.save(rd_path, optimize=True)
        print(f"✓ {rd_path} ({size}x{size}, round)")

    # 2. Bitmap XML wrapper (绕开 adaptive-icon 渲染问题)
    write_bitmap_xml(RES_MIPMAP_DIR, "ic_launcher.xml", "ic_launcher_composite")
    write_bitmap_xml(RES_MIPMAP_DIR, "ic_launcher_round.xml", "ic_launcher_composite_round")

    # 3. 旧 ic_launcher.png 兼容层(若需要)
    for dir_name, size in COMPOSITE_SIZES.items():
        d = RES_MIPMAP_DIR / dir_name
        d.mkdir(parents=True, exist_ok=True)
        sq = make_composite(source, size, fill_ratio=0.7)
        sq.save(d / "ic_launcher.png", optimize=True)
        sq.save(d / "ic_launcher_round.png", optimize=True)
        print(f"✓ {d}/ic_launcher{{,_round}}.png")

    # 4. In-app logo (用于 LoginScreen)
    ic_fg = figure_only(source, 432, fill_ratio=0.7)
    ic_fg_path = RES_DRAWABLE_DIR / "ic_muse_logo_foreground.png"
    ic_fg.save(ic_fg_path, optimize=True)
    print(f"✓ {ic_fg_path} (432x432)")

    # density-friendly 尺寸
    inapp_sizes = {
        "muse_logo_mdpi.png": 144,
        "muse_logo_hdpi.png": 192,
        "muse_logo_xhdpi.png": 288,
        "muse_logo_xxhdpi.png": 432,
        "muse_logo_xxxhdpi.png": 576,
    }
    for name, sz in inapp_sizes.items():
        p = RES_DRAWABLE_DIR / name
        figure_only(source, sz, fill_ratio=0.7).save(p, optimize=True)
        print(f"✓ {p} ({sz}x{sz})")

    print("\n✅ Muse launcher icons regenerated (composite + bitmap XML wrapper)")


if __name__ == "__main__":
    main()