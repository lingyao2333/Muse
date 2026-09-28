#!/usr/bin/env python3
"""
regenerate_launcher_icons.py — Muse launcher icons 全量生成

源文件:E:\\mm-project\\ai-project\\logo\\灵犀\\灵犀1080.png
(2026-09-28 起为完整圆形 LOGO:自带深紫夜空圆形背景、四角透明、圆形铺满画布,
不再需要旧管线的"透明 figure 抠图 + 渐变底合成")

方案仍走 composite PNG + bitmap XML wrapper(绕开 Android 14 Pixel launcher
adaptive-icon themed 兼容渲染问题,见 CHANGELOG Sprint 46+):

- 方形图标:背景用源图放大到对角线尺寸后中心裁切(角部颜色与圆边无缝衔接),
  圆形 LOGO 铺满画布
- 圆形图标:源图直接缩放到目标尺寸(四角保持透明)
- bitmap XML wrapper 不变(ic_launcher.xml / ic_launcher_round.xml)

输出:
- mipmap-{m,h,x,xx,xxx}hdpi/ic_launcher{,_round,_composite,_composite_round}.png (5 尺寸 × 4)
- mipmap-anydpi-v26/ic_launcher{,_round}.xml — bitmap wrapper(内容不变,重写)
- 清理 mipmap-anydpi-v26/ic_launcher_{background,foreground}.png(旧 adaptive-icon 死资源)
- core/designsystem/src/main/res/drawable/ic_muse_logo_foreground.png + muse_logo_*.png(in-app)
"""

from pathlib import Path
from PIL import Image

SOURCE_PNG = Path(r"E:\mm-project\ai-project\logo\灵犀\灵犀1080.png")
RES_MIPMAP_DIR = Path(r"E:\mm-project\ai-project\Muse\android\app\src\main\res")
RES_DRAWABLE_DIR = Path(
    r"E:\mm-project\ai-project\Muse\android\core\designsystem\src\main\res\drawable"
)

# 各 density 下 launcher 图标尺寸
LAUNCHER_SIZES = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}

SQRT2 = 1.4143  # 圆形直径需覆盖正方形对角线


def circle_full(source: Image.Image, size: int) -> Image.Image:
    """圆形 LOGO 缩放到目标尺寸(四角保持透明)"""
    return source.resize((size, size), Image.LANCZOS)


def cover_bg(source: Image.Image, size: int) -> Image.Image:
    """方形背景:源图放大到对角线尺寸后中心裁切,保证角部颜色与圆边同源无缝"""
    big = int(round(size * SQRT2)) + 1
    cover = source.resize((big, big), Image.LANCZOS)
    left = (big - size) // 2
    return cover.crop((left, left, left + size, left + size))


def make_square(source: Image.Image, size: int) -> Image.Image:
    """方形 launcher 图标:cover 背景 + 圆形 LOGO 铺满(仅四角露出背景)"""
    sq = cover_bg(source, size).convert("RGBA")
    sq.alpha_composite(circle_full(source, size))
    return sq.convert("RGB")


def make_round(source: Image.Image, size: int) -> Image.Image:
    """圆形 launcher 图标:即源图本身"""
    return circle_full(source, size)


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

    # 1. Launcher PNG(5 densities × square + round)
    for dir_name, size in LAUNCHER_SIZES.items():
        d = RES_MIPMAP_DIR / dir_name
        d.mkdir(parents=True, exist_ok=True)
        sq = make_square(source, size)
        sq.save(d / "ic_launcher_composite.png", optimize=True)
        sq.save(d / "ic_launcher.png", optimize=True)
        rd = make_round(source, size)
        rd.save(d / "ic_launcher_composite_round.png", optimize=True)
        rd.save(d / "ic_launcher_round.png", optimize=True)
        print(f"✓ {d}/ic_launcher{{,_round,_composite,_composite_round}}.png ({size}x{size})")

    # 2. Bitmap XML wrapper(绕开 adaptive-icon 渲染问题)
    write_bitmap_xml(RES_MIPMAP_DIR, "ic_launcher.xml", "ic_launcher_composite")
    write_bitmap_xml(RES_MIPMAP_DIR, "ic_launcher_round.xml", "ic_launcher_composite_round")

    # 3. 清理旧 adaptive-icon 死资源(bitmap wrapper 方案下不再被引用)
    for stale in ("ic_launcher_background.png", "ic_launcher_foreground.png"):
        p = RES_MIPMAP_DIR / "mipmap-anydpi-v26" / stale
        if p.exists():
            p.unlink()
            print(f"✗ removed {p}")

    # 4. In-app logo(designsystem drawable,登录页等)
    #    新 LOGO 自带圆形背景,直接整图缩放
    inapp_sizes = {
        "ic_muse_logo_foreground.png": 432,
        "muse_logo_mdpi.png": 144,
        "muse_logo_hdpi.png": 192,
        "muse_logo_xhdpi.png": 288,
        "muse_logo_xxhdpi.png": 432,
        "muse_logo_xxxhdpi.png": 576,
    }
    for name, sz in inapp_sizes.items():
        p = RES_DRAWABLE_DIR / name
        circle_full(source, sz).save(p, optimize=True)
        print(f"✓ {p} ({sz}x{sz})")

    print("\n✅ Muse launcher icons regenerated (full circular logo + bitmap XML wrapper)")


if __name__ == "__main__":
    main()
