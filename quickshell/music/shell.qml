//@ pragma AppId quickshell.music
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
        onCommand: (action, arg) => backend.write(JSON.stringify([action, arg]) + "\n")
        onDismiss: Quickshell.execDetached(["python3", Quickshell.shellDir + "/launcher.py", "--hide-scratchpad"])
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
