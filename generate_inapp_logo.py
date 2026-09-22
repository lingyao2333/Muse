#!/usr/bin/env python3
"""
generate_inapp_logo.py — 从灵犀 logo 生成 app 内使用的 PNG(drawable)

输出到 Muse android core designsystem module 的 drawable:
- core/designsystem/src/main/res/drawable/muse_logo.xml (引用 ic_muse_logo_foreground PNG)
- core/designsystem/src/main/res/drawable/ic_muse_logo_foreground.png (透明背景灵犀图)
"""

import os
from pathlib import Path
from PIL import Image

SOURCE_PNG = r"E:\mm-project\ai-project\logo\灵犀\1080-透明.png"
DESIGN_DRAWABLE_DIR = r"E:\mm-project\ai-project\Muse\android\core\designsystem\src\main\res\drawable"


def main():
    src = Image.open(SOURCE_PNG).convert("RGBA")
    print(f"Source size: {src.size}")

    out_dir = Path(DESIGN_DRAWABLE_DIR)
    out_dir.mkdir(parents=True, exist_ok=True)

    # 输出 432x432 高分辨率 PNG(供 Image 缩放使用,Android 会自适应)
    out_size = 432
    logo = src.resize((out_size, out_size), Image.LANCZOS)
    out_path = out_dir / "ic_muse_logo_foreground.png"
    logo.save(out_path, optimize=True)
    print(f"✓ {out_path} ({out_size}x{out_size})")

    # 额外输出几种 density-friendly 尺寸
    sizes = {
        "muse_logo_mdpi.png": 144,
        "muse_logo_hdpi.png": 192,
        "muse_logo_xhdpi.png": 288,
        "muse_logo_xxhdpi.png": 432,
        "muse_logo_xxxhdpi.png": 576,
    }
    for name, sz in sizes.items():
        p = out_dir / name
        src.resize((sz, sz), Image.LANCZOS).save(p, optimize=True)
        print(f"✓ {p} ({sz}x{sz})")

    # 创建 XML drawable wrapper(reference bitmap)
    xml_path = out_dir / "muse_logo.xml"
    xml_path.write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<bitmap xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:src="@drawable/ic_muse_logo_foreground"\n'
        '    android:gravity="center" />\n',
        encoding="utf-8",
    )
    print(f"✓ {xml_path}")

    print("\n✅ Muse in-app logo generated")


if __name__ == "__main__":
    main()