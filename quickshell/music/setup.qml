//@ pragma AppId quickshell.music.setup
import QtQuick
import Quickshell
import Quickshell.Io

FloatingWindow {
    id: window
    title: "Set up Quickshell Music"
    visible: true
    implicitWidth: 660
    implicitHeight: 640
    minimumSize: Qt.size(520, 440)
    color: setup.surface
    SetupView {
        id: setup
        parent: window.contentItem
        anchors.fill: parent
        onCancel: Qt.quit()
        onRequest: (action, settings) => backend.write(JSON.stringify([action, settings]) + "\n")
    }
    Process {
        id: backend
        command: ["python3", "-u", Quickshell.shellDir + "/launcher.py", "--setup-backend"]
        stdinEnabled: true
        running: true
        stdout: SplitParser {
            onRead: data => {
                const value = JSON.parse(data)
                setup.receive(value)
                if (value.done) Qt.exit(10)
            }
        }
        onExited: {
            setup.busy = false
            setup.invalid = true
            setup.failed = true
            setup.message = "Setup stopped. Close this window and reopen Quickshell Music to retry."
        }
    }
    onVisibleChanged: if (!visible) Qt.quit()
}
