#!/usr/bin/env python3
"""Turns Phosphor icons (MIT, https://github.com/phosphor-icons/core) into vector drawables.

Usage: python3 tools/icons.py <folder with regular/ fill/ bold/ SVG folders>
"""
import re
import sys
from pathlib import Path

# drawable name -> (weight, Phosphor name)
ICONS = {
    # names the app had before
    "uv_air": ("fill", "hand-pointing"), "uv_apps": ("fill", "squares-four"),
    "uv_back": ("bold", "caret-left"), "uv_check": ("bold", "check"), "uv_close": ("bold", "x"),
    "uv_displays": ("fill", "monitor"), "uv_down": ("bold", "caret-down"),
    "uv_erase": ("fill", "backspace"), "uv_focus": ("bold", "crosshair-simple"),
    "uv_help": ("bold", "question"), "uv_home": ("fill", "house"), "uv_info": ("fill", "info"),
    "uv_keyboard": ("fill", "keyboard"), "uv_lock": ("fill", "lock-simple"),
    "uv_mark": ("fill", "eyeglasses"), "uv_moon": ("fill", "moon"), "uv_play": ("fill", "play"),
    "uv_resize": ("bold", "arrows-out-simple"), "uv_restore": ("bold", "arrows-in-simple"),
    "uv_settings": ("fill", "gear-six"), "uv_stop": ("bold", "power"), "uv_tasks": ("fill", "cards"),
    "uv_transfer": ("bold", "arrows-left-right"), "uv_warning": ("fill", "warning"),
    # new ones
    "uv_forward": ("bold", "caret-right"), "uv_up": ("bold", "caret-up"),
    "uv_more": ("bold", "dots-three"), "uv_minus": ("bold", "minus"), "uv_plus": ("bold", "plus"),
    "uv_sliders": ("bold", "sliders-horizontal"), "uv_sun": ("fill", "sun"),
    "uv_night": ("fill", "moon-stars"), "uv_computer": ("fill", "desktop"),
    "uv_headset": ("fill", "virtual-reality"), "uv_film": ("fill", "film-slate"),
    "uv_walk": ("fill", "person-simple-walk"), "uv_pin": ("fill", "push-pin"),
    "uv_pause": ("fill", "pause"), "uv_sound": ("fill", "speaker-high"),
    "uv_sound_low": ("fill", "speaker-low"), "uv_battery": ("fill", "battery-full"),
    "uv_battery_mid": ("fill", "battery-medium"), "uv_battery_low": ("fill", "battery-low"),
    "uv_battery_charge": ("fill", "battery-charging"), "uv_wifi": ("bold", "wifi-high"),
    "uv_glasses": ("fill", "eyeglasses"), "uv_cube": ("fill", "cube"), "uv_space": ("bold", "cube-focus"),
    "uv_scenery": ("fill", "mountains"), "uv_search": ("bold", "magnifying-glass"),
    "uv_trash": ("fill", "trash"), "uv_stack": ("fill", "stack"),
    "uv_phone": ("fill", "device-mobile"), "uv_phone_off": ("fill", "device-mobile-slash"),
    "uv_mouse": ("fill", "mouse-simple"), "uv_move": ("bold", "arrows-out-cardinal"),
    "uv_window": ("fill", "app-window"), "uv_split": ("fill", "square-split-horizontal"),
    "uv_pip": ("fill", "picture-in-picture"), "uv_ruler": ("fill", "ruler"),
    "uv_link": ("bold", "link"), "uv_shield": ("fill", "shield-check"),
    "uv_folder": ("fill", "folder-open"), "uv_reset": ("bold", "arrow-counter-clockwise"),
    "uv_corners": ("bold", "corners-out"), "uv_contrast": ("fill", "circle-half"),
    "uv_gauge": ("fill", "gauge"), "uv_plug": ("fill", "plugs-connected"), "uv_sparkle": ("fill", "sparkle"),
    "uv_one": ("fill", "number-circle-one"), "uv_two": ("fill", "number-circle-two"),
    "uv_three": ("fill", "number-circle-three"), "uv_four": ("fill", "number-circle-four"),
    "uv_rewind": ("fill", "rewind"), "uv_ahead": ("fill", "fast-forward"),
    "uv_gamepad": ("fill", "game-controller"), "uv_direct": ("fill", "monitor-arrow-up"), "uv_size": ("fill", "frame-corners"),
}

HEAD = """<?xml version="1.0" encoding="utf-8"?>
<!-- Phosphor Icons, {weight} "{name}" (MIT). Made by tools/icons.py. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp" android:viewportWidth="256" android:viewportHeight="256">
"""


def main():
    source = Path(sys.argv[1])
    out = Path(__file__).resolve().parent.parent / "app/src/main/res/drawable"
    for drawable, (weight, name) in ICONS.items():
        svg = (source / weight / f"{name}.svg").read_text()
        body = "".join(
            f'    <path android:fillColor="#FFFFFFFF" android:pathData="{d}" />\n'
            for d in re.findall(r'<path[^>]*\bd="([^"]+)"', svg)
        )
        if not body or re.search(r"<(circle|rect|line|poly)", svg):
            raise SystemExit(f"{name}: not made of paths only")
        (out / f"{drawable}.xml").write_text(HEAD.format(weight=weight, name=name) + body + "</vector>\n")
    print(len(ICONS), "icons")


if __name__ == "__main__":
    main()
