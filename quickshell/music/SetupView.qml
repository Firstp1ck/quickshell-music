pragma ComponentBehavior: Bound
import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Dialogs
import QtQuick.Layouts

Rectangle {
    id: root
    color: "#11111b"
    radius: 10
    readonly property color ink: "#cdd6f4"
    readonly property color muted: "#a6adc8"
    readonly property color accent: "#96d8ff"
    property string configPath: ""
    property string message: "Checking your installation…"
    property bool failed: false
    property bool busy: true
    property bool invalid: false
    property bool managedAvailable: true
    property bool receivedDefaults: false
    signal request(string action, var settings)
    signal cancel()

    function receive(data) {
        busy = false
        if (data.defaults !== undefined) {
            const value = data.defaults
            music.text = value.music_directory
            playlists.text = value.playlist_directory
            downloads.text = value.downloads_directory
            host.text = value.mpd_host
            mode.currentIndex = value.mpd_mode === "managed" ? 1 : 0
            port.text = String(value.mpd_port)
            moveDownloads.checked = value.downloads_enabled
            configPath = data.config_path
            invalid = data.invalid
            managedAvailable = data.managed_available
            receivedDefaults = true
        }
        failed = data.error !== undefined || invalid
        if (data.error !== undefined) message = data.error
        else if (data.message !== undefined) message = data.message
    }
    function submit(action) {
        busy = true
        failed = false
        message = action === "save" ? "Saving setup and checking MPD…" : "Checking MPD…"
        request(action, {music_directory: music.text, playlist_directory: playlists.text,
            downloads_directory: downloads.text, mpd_mode: mode.currentIndex === 1 ? "managed" : "existing",
            mpd_host: mode.currentIndex === 1 ? "127.0.0.1" : host.text, mpd_port: Number(port.text),
            downloads_enabled: moveDownloads.checked, install_app: install.checked})
    }

    component Caption: Text {
        color: root.ink
        font.family: "JetBrainsMono Nerd Font"
        font.pixelSize: 13
        wrapMode: Text.WordWrap
    }
    component Entry: TextField {
        color: root.ink
        font.family: "JetBrainsMono Nerd Font"
        font.pixelSize: 13
        selectByMouse: true
        implicitHeight: 34
        padding: 8
        background: Rectangle { radius: 6; color: "#122646"; border.color: parent.activeFocus ? root.accent : "#33465b" }
    }
    component Action: Button {
        font.family: "JetBrainsMono Nerd Font"
        font.pixelSize: 13
        padding: 10
        contentItem: Text { text: parent.text; color: parent.enabled ? root.accent : root.muted; font: parent.font; horizontalAlignment: Text.AlignHCenter }
        background: Rectangle { radius: 6; color: parent.hovered ? "#1d3856" : "#202b3b"; border.color: parent.activeFocus ? root.accent : "transparent" }
    }
    FolderDialog {
        id: folder
        title: "Choose your music folder"
        onAccepted: {
            music.text = decodeURIComponent(selectedFolder.toString().replace(/^file:\/\//, ""))
            playlists.text = music.text + "/Playlists"
        }
    }
    Shortcut { sequence: "Escape"; enabled: !root.busy; onActivated: root.cancel() }
    ColumnLayout {
        anchors.fill: parent
        anchors.margins: 20
        spacing: 10
        RowLayout {
            Image { source: "icon.svg"; sourceSize: Qt.size(32, 32); Layout.preferredWidth: 32; Layout.preferredHeight: 32 }
            Caption { text: "Set up Quickshell Music"; font.pixelSize: 20; font.bold: true; Layout.fillWidth: true }
        }
        Caption { text: "Choose your library and how to run MPD. Your existing music and listening history stay in place."; Layout.fillWidth: true; color: root.muted }
        ScrollView {
            Layout.fillWidth: true
            Layout.fillHeight: true
            contentWidth: availableWidth
            clip: true
            ColumnLayout {
                width: parent.width
                spacing: 8
                Caption { text: "Music folder" }
                RowLayout {
                    Layout.fillWidth: true
                    Entry { id: music; objectName: "setup-music"; Layout.fillWidth: true; Accessible.name: "Music folder" }
                    Action { text: "Browse…"; enabled: !root.busy; onClicked: folder.open() }
                }
                Caption { text: "Playlist folder" }
                Entry { id: playlists; Layout.fillWidth: true; Accessible.name: "Playlist folder" }
                Caption { text: "MPD" }
                ComboBox {
                    id: mode
                    objectName: "setup-mode"
                    Layout.fillWidth: true
                    model: ["Use an existing MPD", "Set up MPD for me"]
                    enabled: !root.busy
                    font.family: "JetBrainsMono Nerd Font"
                    palette.button: "#202b3b"
                    palette.buttonText: root.ink
                    palette.text: root.ink
                    palette.base: "#122646"
                    onActivated: {
                        port.text = currentIndex === 1 ? "6601" : "6600"
                        if (currentIndex === 1) install.checked = true
                    }
                }
                Caption {
                    Layout.fillWidth: true
                    visible: mode.currentIndex === 1
                    color: root.muted
                    text: root.managedAvailable
                        ? "Installs a separate MPD user service using PipeWire, without sudo. It starts at login and keeps playing when you close the window. A stable copy of the app is installed for the service."
                        : "Managed MPD is missing from this installation. Use the AppImage or choose an existing MPD."
                }
                RowLayout {
                    Layout.fillWidth: true
                    Caption { text: "Host" }
                    Entry { id: host; Layout.fillWidth: true; enabled: mode.currentIndex === 0; Accessible.name: "MPD host" }
                    Caption { text: "Port" }
                    Entry { id: port; objectName: "setup-port"; Layout.preferredWidth: 86; validator: IntValidator { bottom: 1; top: 65535 } Accessible.name: "MPD port" }
                }
                CheckBox {
                    id: install
                    objectName: "setup-install"
                    checked: true
                    enabled: mode.currentIndex === 0 && !root.busy
                    text: "Install an application menu entry and command"
                    palette.windowText: root.ink
                    font.family: "JetBrainsMono Nerd Font"
                    font.pixelSize: 13
                }
                CheckBox {
                    id: moveDownloads
                    objectName: "setup-downloads"
                    text: "Move new completed audio downloads into my library"
                    palette.windowText: root.ink
                    font.family: "JetBrainsMono Nerd Font"
                    font.pixelSize: 13
                }
                ColumnLayout {
                    visible: moveDownloads.checked
                    Layout.fillWidth: true
                    Caption { text: "Downloads folder" }
                    Entry { id: downloads; Layout.fillWidth: true; Accessible.name: "Downloads folder" }
                    Caption { Layout.fillWidth: true; color: "#f9e2af"; text: "Files are moved, leaving no copy in Downloads. Existing files are excluded at activation. Requires ffprobe, fuser and GNU mv." }
                }
            }
        }
        Caption {
            objectName: "setup-message"
            Layout.fillWidth: true
            text: root.message
            color: root.failed ? "#f9e2af" : root.muted
        }
        Caption { Layout.fillWidth: true; text: "Settings: " + root.configPath; color: root.muted; font.pixelSize: 11 }
        RowLayout {
            Layout.fillWidth: true
            Action { text: "Cancel"; enabled: !root.busy; onClicked: root.cancel() }
            Item { Layout.fillWidth: true }
            Action { text: "Check connection"; enabled: !root.busy && !root.invalid && root.receivedDefaults; onClicked: root.submit("check") }
            Action {
                objectName: "setup-finish"
                text: mode.currentIndex === 1 ? "Install and start MPD" : "Finish setup"
                enabled: !root.busy && !root.invalid && root.receivedDefaults
                onClicked: root.submit("save")
            }
        }
    }
}
