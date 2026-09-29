#!/usr/bin/env python3
"""
regenerate_launcher_icons.py — Muse launcher icons 全量生成

源文件:E:\\mm-project\\ai-project\\logo\\灵犀\\灵犀1080.png
(完整圆形 LOGO:自带深紫夜空圆形背景、四角透明)

2026-09-29 修正:Sprint 54 的 bitmap XML wrapper 在 Pixel 启动器上被渲染为
"白色圆盘 + 缩小的方形位图"(启动器把 bitmap adaptive-icon 缩进安全区并垫白底)
→ 用户投诉"说好的圆形呢"。本版回归标准 adaptive-icon 双层:

- mipmap-anydpi-v26/ic_launcher{,_round}.xml = <adaptive-icon>
    background = ic_launcher_background(源图放大√2中心裁切,全出血夜空)
    foreground = ic_launcher_foreground(圆形 LOGO 直径 70% 画布,透明画布)
    (不用 <monochrome> —— Sprint 22 实测 Pixel themed icon 兼容路径异常)
- 可见掩码是 108dp 画布中心 72dp 圆:前景直径取画布 70% ≈ 75.6dp,恰好铺满
  可见圆(logo 边缘夜空与背景同源,无接缝)
- API<26 回退:ic_launcher.png / ic_launcher_round.png / composite 保留不变

输出:
- mipmap-{m,h,x,xx,xxx}hdpi/ic_launcher{,_round,_composite,_composite_round}.png
- mipmap-{m,h,x,xx,xxx}hdpi/ic_launcher_{background,foreground}.png(adaptive 层)
- mipmap-anydpi-v26/ic_launcher{,_round}.xml — adaptive-icon XML
- core/designsystem/src/main/res/drawable/ic_muse_logo_foreground.png + muse_logo_*.png(in-app)
"""

from pathlib import Path
from PIL import Image

SOURCE_PNG = Path(r"E:\mm-project\ai-project\logo\灵犀\灵犀1080.png")
RES_MIPMAP_DIR = Path(r"E:\mm-project\ai-project\Muse\android\app\src\main\res")
RES_DRAWABLE_DIR = Path(
    r"E:\mm-project\ai-project\Muse\android\core\designsystem\src\main\res\drawable"
)

# 各 density 下 launcher 图标尺寸(legacy 全出血方形/圆形)
LAUNCHER_SIZES = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}

# adaptive-icon 层尺寸:108dp 画布 × density(可见掩码 = 中心 72dp 圆)
ADAPTIVE_SIZES = {
    "mipmap-mdpi": 108,
    "mipmap-hdpi": 162,
    "mipmap-xhdpi": 216,
    "mipmap-xxhdpi": 324,
    "mipmap-xxxhdpi": 432,
}

SQRT2 = 1.4143   # 圆形直径需覆盖正方形对角线
FG_RATIO = 0.70  # 前景圆形 LOGO 直径 / adaptive 画布(铺满 72dp 可见圆)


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


def make_adaptive_layers(source: Image.Image, canvas: int) -> tuple:
    """adaptive-icon 双层:背景全出血夜空 + 前景圆形 LOGO(直径 70% 画布)"""
    bg = cover_bg(source, canvas).convert("RGBA")
    fg_d = int(round(canvas * FG_RATIO))
    fg = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    logo = circle_full(source, fg_d)
    off = (canvas - fg_d) // 2
    fg.alpha_composite(logo, (off, off))
    return bg, fg


def write_adaptive_xml(out_dir: Path, name: str):
    xml_path = out_dir / "mipmap-anydpi-v26" / name
    xml_path.write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@mipmap/ic_launcher_background"/>\n'
        '    <foreground android:drawable="@mipmap/ic_launcher_foreground"/>\n'
        '</adaptive-icon>\n',
        encoding="utf-8",
    )
    print(f"✓ {xml_path}")


def main():
    print(f"Source: {SOURCE_PNG}")
    source = Image.open(SOURCE_PNG).convert("RGBA")
    print(f"Source size: {source.size} mode: {source.mode}")

    # 1. Legacy PNG(5 densities × square + round;API<26 回退)
    for dir_name, size in LAUNCHER_SIZES.items():
        d = RES_MIPMAP_DIR / dir_name
        d.mkdir(parents=True, exist_ok=True)
        make_square(source, size).save(d / "ic_launcher_composite.png", optimize=True)
        make_square(source, size).save(d / "ic_launcher.png", optimize=True)
        make_round(source, size).save(d / "ic_launcher_composite_round.png", optimize=True)
        make_round(source, size).save(d / "ic_launcher_round.png", optimize=True)
        print(f"✓ {d}/ic_launcher{{,_round,_composite,_composite_round}}.png ({size}x{size})")

    # 2. adaptive-icon 双层(2026-09-29:取代 bitmap wrapper 修复 Pixel 白盘方块)
    for dir_name, canvas in ADAPTIVE_SIZES.items():
        d = RES_MIPMAP_DIR / dir_name
        d.mkdir(parents=True, exist_ok=True)
        bg, fg = make_adaptive_layers(source, canvas)
        bg.save(d / "ic_launcher_background.png", optimize=True)
        fg.save(d / "ic_launcher_foreground.png", optimize=True)
        print(f"✓ {d}/ic_launcher_{{background,foreground}}.png ({canvas}x{canvas})")

    write_adaptive_xml(RES_MIPMAP_DIR, "ic_launcher.xml")
    write_adaptive_xml(RES_MIPMAP_DIR, "ic_launcher_round.xml")

    # 3. In-app logo(designsystem drawable,登录页等)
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

    print("\n✅ Muse launcher icons regenerated (adaptive bg/fg layers + legacy fallback)")


if __name__ == "__main__":
    main()
