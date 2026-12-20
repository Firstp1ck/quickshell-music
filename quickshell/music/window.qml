//@ pragma AppId quickshell.music.window
import QtQuick
import Quickshell
import Quickshell.Io

FloatingWindow {
    id: window
    title: "Music"
    visible: true
    implicitWidth: 660
    implicitHeight: 510
    minimumSize: Qt.size(450, 288)
    color: player.surface

    Player {
        id: player
        parent: window.contentItem
        anchors.fill: parent
        dismissHint: "Close player (Esc)"
        onCommand: (action, arg) => backend.write(JSON.stringify([action, arg]) + "\n")
        onDismiss: Qt.quit()
    }

    Process {
        id: backend
        command: ["python3", "-u", Quickshell.shellDir + "/music.py", "panel"]
        stdinEnabled: true
        running: true
        stdout: SplitParser {
            onRead: data => player.receive(JSON.parse(data))
        }
        onExited: {
            player.stateInfo = {state: "offline"}
            reconnect.start()
        }
    }
    Timer {
        id: reconnect
        interval: 3000
        onTriggered: backend.running = true
    }
    onVisibleChanged: if (!visible) Qt.quit()
}
