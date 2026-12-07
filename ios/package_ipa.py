#!/usr/bin/env python3
"""Inject legacy-compatible iOS app icons into an xtool-built IPA."""

from __future__ import annotations

import argparse
import os
import plistlib
import tempfile
import zipfile
from pathlib import Path


IPHONE_ICON_BASES = ["AppIcon20x20", "AppIcon29x29", "AppIcon40x40", "AppIcon60x60"]
IPAD_ICON_BASES = IPHONE_ICON_BASES + ["AppIcon76x76", "AppIcon83.5x83.5"]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input_ipa", type=Path)
    parser.add_argument("output_ipa", type=Path)
    parser.add_argument("--icon-dir", type=Path, default=Path(__file__).parent / "Resources" / "AppIcons")
    args = parser.parse_args()

    if not args.input_ipa.is_file():
        raise SystemExit(f"找不到输入 IPA：{args.input_ipa}")
    app_icons = sorted(args.icon_dir.glob("*.png"))
    required = {
        "AppIcon20x20.png", "AppIcon20x20@2x.png", "AppIcon20x20@3x.png",
        "AppIcon29x29.png", "AppIcon29x29@2x.png", "AppIcon29x29@3x.png",
        "AppIcon40x40.png", "AppIcon40x40@2x.png", "AppIcon40x40@3x.png",
        "AppIcon60x60.png", "AppIcon60x60@2x.png", "AppIcon60x60@3x.png", "AppIcon76x76.png",
        "AppIcon76x76@2x.png", "AppIcon83.5x83.5@2x.png", "AppIcon1024.png",
    }
    actual = {path.name for path in app_icons}
    missing = sorted(required - actual)
    if missing:
        raise SystemExit("缺少图标文件：" + ", ".join(missing))

    args.output_ipa.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.input_ipa, "r") as source:
        plist_members = [
            info.filename for info in source.infolist()
            if info.filename.startswith("Payload/")
            and info.filename.endswith(".app/Info.plist")
        ]
        if len(plist_members) != 1:
            raise SystemExit(f"预期找到一个主 App Info.plist，实际找到 {len(plist_members)} 个")
        plist_member = plist_members[0]
        app_prefix = plist_member.removesuffix("Info.plist")
        app_info = plistlib.loads(source.read(plist_member))
        app_info["CFBundleIconFile"] = "AppIcon60x60"
        app_info["CFBundleIconFiles"] = ["AppIcon60x60"]
        app_info["CFBundleIcons"] = {
            "CFBundlePrimaryIcon": {
                "CFBundleIconFiles": IPHONE_ICON_BASES,
                "UIPrerenderedIcon": False,
            }
        }
        app_info["CFBundleIcons~ipad"] = {
            "CFBundlePrimaryIcon": {
                "CFBundleIconFiles": IPAD_ICON_BASES,
                "UIPrerenderedIcon": False,
            }
        }

        icon_names = {path.name for path in app_icons}
        with tempfile.NamedTemporaryFile(prefix="soundflow-", suffix=".ipa", dir=args.output_ipa.parent, delete=False) as tmp:
            temp_output = Path(tmp.name)
        try:
            with zipfile.ZipFile(temp_output, "w", compression=zipfile.ZIP_DEFLATED) as destination:
                for info in source.infolist():
                    relative = info.filename.removeprefix(app_prefix)
                    if info.filename.startswith(app_prefix) and relative in icon_names:
                        continue
                    if info.filename == plist_member:
                        destination.writestr(info, plistlib.dumps(app_info, fmt=plistlib.FMT_XML, sort_keys=True))
                    else:
                        destination.writestr(info, source.read(info.filename) if not info.is_dir() else b"")
                for icon in app_icons:
                    destination.write(icon, app_prefix + icon.name)
            os.replace(temp_output, args.output_ipa)
        finally:
            if temp_output.exists():
                temp_output.unlink()

    with zipfile.ZipFile(args.output_ipa, "r") as packaged:
        final_plist = plistlib.loads(packaged.read(plist_member))
        entries = set(packaged.namelist())
        missing_in_bundle = [app_prefix + name for name in sorted(icon_names) if app_prefix + name not in entries]
        if missing_in_bundle:
            raise SystemExit("图标未写入 IPA：" + ", ".join(missing_in_bundle))
        if final_plist.get("CFBundleIcons", {}).get("CFBundlePrimaryIcon", {}).get("CFBundleIconFiles") != IPHONE_ICON_BASES:
            raise SystemExit("IPA 的 iPhone 图标配置校验失败")
        if final_plist.get("CFBundleIcons~ipad", {}).get("CFBundlePrimaryIcon", {}).get("CFBundleIconFiles") != IPAD_ICON_BASES:
            raise SystemExit("IPA 的 iPad 图标配置校验失败")
    print(f"已写入并验证 {len(app_icons)} 个图标：{args.output_ipa}")


if __name__ == "__main__":
    main()
