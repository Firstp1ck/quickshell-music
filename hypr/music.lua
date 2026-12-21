hl.on("hyprland.start", function()
    hl.exec_cmd('"$HOME/.local/bin/quickshell-music" --overlay')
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
