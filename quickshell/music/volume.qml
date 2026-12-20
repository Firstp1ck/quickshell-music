//@ pragma AppId quickshell.music.volume
import QtQuick
import Quickshell
import Quickshell.Hyprland
import Quickshell.Io
import Quickshell.Wayland

PanelWindow {
    id: window
    visible: overlay.opacity > 0
    implicitWidth: overlay.implicitWidth
    implicitHeight: overlay.implicitHeight
    color: "transparent"
    exclusionMode: ExclusionMode.Ignore
    mask: Region {}
    WlrLayershell.layer: WlrLayer.Overlay
    WlrLayershell.namespace: "music-volume"
    WlrLayershell.keyboardFocus: WlrKeyboardFocus.None

    VolumeOverlay {
        id: overlay
        parent: window.contentItem
        anchors.fill: parent
    }

    Process {
        id: monitor
        command: ["python3", Quickshell.shellDir + "/music.py", "watch-volume"]
        running: true
        stdout: SplitParser {
            onRead: data => {
                const focused = Hyprland.focusedMonitor?.name
                window.screen = Quickshell.screens.find(s => s.name === focused) ?? Quickshell.screens[0]
                overlay.updateLevel(Number(data))
            }
        }
        onExited: {
            overlay.updateLevel(-1)
            reconnect.start()
        }
    }
    Timer {
        id: reconnect
        interval: 3000
        onTriggered: monitor.running = true
    }
}
