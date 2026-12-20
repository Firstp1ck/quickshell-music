#!/bin/sh
if command -v hyprctl >/dev/null 2>&1 &&
    hyprctl -j clients 2>/dev/null | grep -q '"class": "quickshell.music.window"'; then
    exec hyprctl dispatch focuswindow 'class:^quickshell\.music\.window$'
fi
exec qs -n -p "$(dirname "$0")/window.qml"
