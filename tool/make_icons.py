#!/usr/bin/env python3
"""Writes panels/vendor/material-symbols.js: the path data of the icons the web screen uses, from an unpacked
@material-symbols/svg-400 npm package (Google Material Symbols, rounded, Apache 2.0).
Usage: python3 tool/make_icons.py <unpacked package dir>. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later."""
import pathlib
import re
import shutil
import sys

NAMES = """add arrow_back article battery_status_good bluetooth bluetooth_connected bluetooth_searching bug_report cable
cell_tower change_history check_circle-fill chevron_right close content_copy delete description download edit
error-fill explore fiber_manual_record-fill filter_alt flag folder_open help hourglass_top info
keyboard_arrow_down lan landscape layers link_off map menu menu_book mobile_share more_vert my_location
navigation notifications_active open_in_full open_in_new output palette pause pin_drop play_arrow play_circle
public radar radio_button_unchecked refresh remove replay route satellite_alt save scatter_plot science search
select_all send settings share signal_cellular_alt smart_display speed stop swap_vert target terminal tune usb
vertical_align_bottom visibility
""".split()


def main():
    src = pathlib.Path(sys.argv[1])
    out = pathlib.Path(__file__).resolve().parent.parent / "panels" / "vendor"
    lines = ["// Google Material Symbols (rounded, weight 400), path data only; view box 0 -960 960 960.",
             "// Apache License 2.0: material-symbols.LICENSE.txt. Made by tool/make_icons.py; do not edit.",
             "export const SYMBOLS = Object.freeze({"]
    for n in sorted(set(NAMES)):
        svg = (src / "rounded" / (n + ".svg")).read_text()
        d = re.fullmatch(r'<svg[^>]*viewBox="0 -960 960 960"[^>]*><path d="([^"]+)"/></svg>', svg.strip()).group(1)
        lines.append(f"\t{n.replace('-fill', '')}: '{d}',")
    lines.append("});")
    (out / "material-symbols.js").write_text("\n".join(lines) + "\n")
    shutil.copy(src / "LICENSE", out / "material-symbols.LICENSE.txt")


main()
