hl.on("hyprland.start", function()
    hl.exec_cmd('qs -n -p "$HOME/.config/quickshell/music/volume.qml"')
end)

hl.window_rule({
    name = "pypr-music-float",
    match = { class = "quickshell.music" },
    float = true,
    border_size = 0,
})

hl.window_rule({
    name = "music-window-float",
    match = { class = "quickshell.music.window" },
    float = true,
    center = true,
    border_size = 0,
})
