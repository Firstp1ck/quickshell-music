pragma ComponentBehavior: Bound
import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Dialogs
import QtQuick.Layouts

Rectangle {
    id: root
    // Same values as Player.qml; tst_setup.qml compares the two.
    readonly property color surface: "#11111b"
    readonly property color primary: "#96d8ff"
    readonly property color ink: "#cdd6f4"
    readonly property color muted: "#a6adc8"
    readonly property color warning: "#f9e2af"
    readonly property color hover: "#122646"
    readonly property color selection: Qt.alpha(primary, 0.12)
    readonly property color line: Qt.alpha(primary, 0.22)
    readonly property string face: "JetBrainsMono Nerd Font"
    readonly property int unit: 6
    readonly property int body: 14
    property string configPath: ""
    property string message: "Checking your installation…"
    property bool failed: false
    property bool busy: true
    property bool invalid: false
    property bool managedAvailable: true
    property bool receivedDefaults: false
    signal request(string action, var settings)
    signal cancel()
    color: surface
    radius: 10
    border.color: primary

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

    component LabelText: Text {
        color: root.ink
        font.family: root.face
        font.pixelSize: root.body
        textFormat: Text.PlainText
        wrapMode: Text.Wrap
        verticalAlignment: Text.AlignVCenter
    }
    component FieldLabel: LabelText {
        Layout.topMargin: root.unit
        color: root.muted
        font.pixelSize: 12
    }
    component Entry: TextField {
        id: field
        Layout.fillWidth: true
        implicitHeight: 34
        leftPadding: 10
        color: enabled ? root.ink : Qt.alpha(root.muted, 0.6)
        font.family: root.face
        font.pixelSize: root.body
        selectByMouse: true
        selectionColor: root.primary
        selectedTextColor: root.surface
        background: Rectangle {
            radius: root.unit
            color: "transparent"
            border.color: field.activeFocus ? root.primary : root.line
        }
    }
    component ActionButton: Button {
        id: control
        property bool selected: false
        property bool outlined: false
        property string hint: text
        property bool symbol: false
        implicitHeight: 32
        implicitWidth: Math.max(34, contentItem.implicitWidth + (symbol ? 16 : 24))
        padding: 0
        hoverEnabled: true
        focusPolicy: Qt.StrongFocus
        Accessible.name: hint
        ToolTip.visible: hovered && hint !== text
        ToolTip.delay: 500
        ToolTip.text: hint
        contentItem: LabelText {
            text: control.text
            horizontalAlignment: Text.AlignHCenter
            wrapMode: Text.NoWrap
            font.bold: true
            font.pixelSize: control.symbol ? 17 : 13
            color: !control.enabled ? Qt.alpha(root.muted, 0.5) : control.selected || control.hovered ? root.primary : root.ink
        }
        background: Rectangle {
            radius: root.unit
            color: control.down ? root.line : control.hovered ? root.hover : control.selected ? root.selection : "transparent"
            border.color: control.visualFocus ? root.primary : control.outlined ? root.line : "transparent"
        }
    }
    component Option: CheckBox {
        id: option
        Layout.fillWidth: true
        implicitHeight: 32
        padding: 0
        spacing: 10
        hoverEnabled: true
        font.family: root.face
        font.pixelSize: 13
        indicator: Rectangle {
            y: (option.height - height) / 2
            implicitWidth: 20
            implicitHeight: 20
            radius: root.unit
            color: option.down ? root.line : option.hovered ? root.hover : option.checked ? root.selection : "transparent"
            border.color: option.visualFocus ? root.primary : root.line
            LabelText {
                anchors.centerIn: parent
                visible: option.checked
                text: "\uf00c"
                font.pixelSize: 12
                color: option.enabled ? root.primary : Qt.alpha(root.muted, 0.6)
            }
        }
        contentItem: LabelText {
            leftPadding: option.indicator.width + option.spacing
            text: option.text
            font: option.font
            color: !option.enabled ? Qt.alpha(root.muted, 0.6) : option.hovered ? root.primary : root.ink
        }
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
        anchors.margins: 16
        spacing: root.unit
        RowLayout {
            spacing: root.unit
            Image {
                source: Qt.resolvedUrl("icon.svg")
                sourceSize: Qt.size(26, 26)
                Layout.preferredWidth: 26
                Layout.preferredHeight: 26
            }
            LabelText {
                Layout.fillWidth: true
                color: root.primary
                font.bold: true
                font.pixelSize: 17
                text: "Set up Quickshell Music"
            }
            ActionButton {
                objectName: "setup-cancel"
                text: "\uf00d"
                symbol: true
                hint: "Cancel setup (Esc)"
                enabled: !root.busy
                onClicked: root.cancel()
            }
        }
        LabelText {
            Layout.fillWidth: true
            color: root.muted
            text: "Choose your library and how to run MPD. Your existing music and listening history stay in place."
        }
        Rectangle { Layout.fillWidth: true; Layout.topMargin: root.unit; implicitHeight: 1; color: root.line }
        ScrollView {
            id: scroll
            Layout.fillWidth: true
            Layout.fillHeight: true
            contentWidth: availableWidth
            clip: true
            ColumnLayout {
                // Leaves the scroll bar its own space, like the player's lists.
                width: scroll.availableWidth - (scroll.contentHeight > scroll.height ? 12 : 0)
                spacing: root.unit
                FieldLabel { text: "Music folder" }
                RowLayout {
                    spacing: root.unit
                    Entry { id: music; objectName: "setup-music"; Accessible.name: "Music folder" }
                    ActionButton { text: "Browse…"; outlined: true; implicitHeight: 34; enabled: !root.busy; onClicked: folder.open() }
                }
                FieldLabel { text: "Playlist folder" }
                Entry { id: playlists; Accessible.name: "Playlist folder" }
                FieldLabel { text: "MPD" }
                ComboBox {
                    id: mode
                    objectName: "setup-mode"
                    Layout.fillWidth: true
                    implicitHeight: 34
                    model: ["Use an existing MPD", "Set up MPD for me"]
                    enabled: !root.busy
                    font.family: root.face
                    font.pixelSize: 13
                    Accessible.name: "MPD"
                    onActivated: {
                        port.text = currentIndex === 1 ? "6601" : "6600"
                        if (currentIndex === 1) install.checked = true
                    }
                    contentItem: LabelText {
                        leftPadding: 10
                        font: mode.font
                        text: mode.displayText
                        color: mode.enabled ? root.primary : Qt.alpha(root.muted, 0.6)
                    }
                    indicator: LabelText {
                        x: mode.width - width - 12
                        anchors.verticalCenter: parent.verticalCenter
                        text: "\uf078"
                        color: mode.enabled ? root.primary : Qt.alpha(root.muted, 0.6)
                        font.pixelSize: 12
                    }
                    background: Rectangle {
                        color: mode.hovered ? root.hover : root.surface
                        radius: root.unit
                        border.color: mode.visualFocus ? root.primary : root.line
                    }
                    delegate: ItemDelegate {
                        id: choice
                        required property string modelData
                        required property int index
                        width: ListView.view.width
                        implicitHeight: 28
                        leftPadding: 10
                        highlighted: mode.highlightedIndex === index
                        contentItem: LabelText {
                            text: choice.modelData
                            font: mode.font
                            color: choice.highlighted ? root.primary : root.ink
                        }
                        background: Rectangle { radius: root.unit; color: choice.highlighted ? root.hover : "transparent" }
                    }
                    popup: Popup {
                        y: mode.height + 2
                        width: mode.width
                        padding: 4
                        topMargin: root.unit
                        bottomMargin: root.unit
                        contentItem: ListView {
                            implicitHeight: contentHeight
                            model: mode.popup.visible ? mode.delegateModel : null
                            currentIndex: mode.highlightedIndex
                            boundsBehavior: Flickable.StopAtBounds
                        }
                        background: Rectangle {
                            radius: root.unit
                            color: root.surface
                            border.color: Qt.alpha(root.primary, 0.5)
                        }
                    }
                }
                LabelText {
                    Layout.fillWidth: true
                    visible: mode.currentIndex === 1
                    color: root.managedAvailable ? root.muted : root.warning
                    font.pixelSize: 12
                    text: root.managedAvailable
                        ? "Installs a separate MPD user service using PipeWire, without sudo. It starts at login and keeps playing when you close the window. A stable copy of the app is installed for the service."
                        : "Managed MPD is missing from this installation. Use the AppImage or choose an existing MPD."
                }
                GridLayout {
                    columns: 2
                    columnSpacing: root.unit
                    rowSpacing: root.unit
                    FieldLabel { text: "Host" }
                    FieldLabel { text: "Port" }
                    Entry { id: host; objectName: "setup-host"; enabled: mode.currentIndex === 0; Accessible.name: "MPD host" }
                    Entry {
                        id: port
                        objectName: "setup-port"
                        Layout.fillWidth: false
                        Layout.preferredWidth: 86
                        validator: IntValidator { bottom: 1; top: 65535 }
                        Accessible.name: "MPD port"
                    }
                }
                Option {
                    id: install
                    objectName: "setup-install"
                    Layout.topMargin: root.unit
                    checked: true
                    enabled: mode.currentIndex === 0 && !root.busy
                    text: "Install an application menu entry and command"
                }
                Option {
                    id: moveDownloads
                    objectName: "setup-downloads"
                    text: "Move new completed audio downloads into my library"
                }
                ColumnLayout {
                    visible: moveDownloads.checked
                    Layout.fillWidth: true
                    spacing: root.unit
                    FieldLabel { Layout.topMargin: 0; text: "Downloads folder" }
                    Entry { id: downloads; Accessible.name: "Downloads folder" }
                    LabelText {
                        Layout.fillWidth: true
                        color: root.warning
                        font.pixelSize: 12
                        text: "Files are moved, leaving no copy in Downloads. Existing files are excluded at activation. Requires ffprobe, fuser and GNU mv."
                    }
                }
            }
        }
        Rectangle { Layout.fillWidth: true; implicitHeight: 1; color: root.line }
        LabelText {
            objectName: "setup-message"
            Layout.fillWidth: true
            text: root.message
            font.pixelSize: 13
            color: root.failed ? root.warning : root.ink
        }
        LabelText {
            Layout.fillWidth: true
            visible: !!root.configPath
            text: "Settings: " + root.configPath
            wrapMode: Text.WrapAnywhere
            color: root.muted
            font.pixelSize: 11
        }
        RowLayout {
            Layout.fillWidth: true
            spacing: root.unit
            Item { Layout.fillWidth: true }
            ActionButton {
                text: "Check connection"
                outlined: true
                enabled: !root.busy && !root.invalid && root.receivedDefaults
                onClicked: root.submit("check")
            }
            ActionButton {
                objectName: "setup-finish"
                text: mode.currentIndex === 1 ? "Install and start MPD" : "Finish setup"
                selected: true
                enabled: !root.busy && !root.invalid && root.receivedDefaults
                onClicked: root.submit("save")
            }
        }
    }
}
