pragma ComponentBehavior: Bound
import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Layouts

Rectangle {
    id: root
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
    property var library: []
    property var history: ({})
    property bool favoritesOnly: false
    property int sortIndex: 0
    property var queue: []
    property var lists: []
    property var stateInfo: ({state: "offline"})
    property string message: ""
    property int page: 0
    property real elapsed: 0
    readonly property bool online: stateInfo.state !== "offline"
    readonly property bool playing: stateInfo.state === "play"
    readonly property var song: stateInfo.current ?? ({})
    readonly property real duration: stateInfo.duration ?? 0
    readonly property var results: {
        const needle = search.text.trim().toLocaleLowerCase()
        const rows = library.filter(t => (!favoritesOnly || history[t.file]?.favorite) &&
            (!needle || [t.title, t.artist, t.album, t.file].join(" ").toLocaleLowerCase().includes(needle)))
        const order = sortIndex
        if (order === 4) return rows
        const stats = order === 1 || order === 2 ? history : null
        return rows.sort((a, b) => {
            if (order === 0)
                return (b.added || b["last-modified"] || "").localeCompare(a.added || a["last-modified"] || "")
            if (order === 1)
                return (stats[b.file]?.plays ?? 0) - (stats[a.file]?.plays ?? 0)
            if (order === 2)
                return (stats[b.file]?.last ?? 0) - (stats[a.file]?.last ?? 0)
            return a.title.localeCompare(b.title)
        })
    }
    signal command(string action, string arg)
    signal dismiss()
    color: surface
    radius: 10
    border.color: primary

    function receive(data) {
        if (data.library !== undefined) library = data.library
        if (data.history !== undefined) history = data.history
        if (data.queue !== undefined) queue = data.queue
        if (data.lists !== undefined) lists = data.lists
        if (data.message !== undefined) {
            message = data.message
            if (message.startsWith("Saved ")) nameField.clear()
        }
        if (data.state !== undefined) {
            stateInfo = data
            elapsed = data.elapsed
            tick.restart()
            if (!playing) tick.stop()
        }
    }
    function playCount(file) {
        const plays = history[file]?.plays ?? 0
        return plays + (plays === 1 ? " play" : " plays")
    }
    function clock(seconds) {
        return Math.floor(seconds / 60) + ":" + String(Math.floor(seconds % 60)).padStart(2, "0")
    }
    function activate(item) {
        if (!online) return
        if (page === 0) command("start", item.file)
        else if (page === 1) command("playid", item.id)
        else command("load", item)
    }
    Timer {
        id: tick
        interval: 1000
        repeat: true
        onTriggered: root.elapsed = Math.min(root.duration, root.elapsed + 1)
    }
    Shortcut { sequence: "Escape"; onActivated: root.dismiss() }
    Shortcut { sequence: "Ctrl+F"; onActivated: { root.page = 0; search.forceActiveFocus() } }

    component LabelText: Text {
        color: root.ink
        font.family: root.face
        font.pixelSize: root.body
        textFormat: Text.PlainText
        elide: Text.ElideRight
        verticalAlignment: Text.AlignVCenter
    }
    component ActionButton: Button {
        id: control
        property bool selected: false
        property string hint: text
        property bool symbol: false
        implicitHeight: 32
        implicitWidth: Math.max(34, contentItem.implicitWidth + 16)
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
            font.bold: true
            font.pixelSize: control.symbol ? 17 : 13
            color: !control.enabled ? Qt.alpha(root.muted, 0.5) : control.selected || control.hovered ? root.primary : root.ink
        }
        background: Rectangle {
            radius: root.unit
            color: control.down ? root.line : control.hovered ? root.hover : control.selected ? root.selection : "transparent"
            border.color: control.visualFocus ? root.primary : "transparent"
        }
    }
    component Entry: TextField {
        id: field
        Layout.fillWidth: true
        implicitHeight: 34
        leftPadding: 10
        color: root.ink
        font.family: root.face
        font.pixelSize: root.body
        placeholderTextColor: root.muted
        selectionColor: root.primary
        selectedTextColor: root.surface
        background: Rectangle {
            radius: root.unit
            color: "transparent"
            border.color: field.activeFocus ? root.primary : root.line
        }
    }

    ColumnLayout {
        anchors.fill: parent
        anchors.margins: 16
        spacing: root.unit
        RowLayout {
            spacing: root.unit
            LabelText {
                Layout.fillWidth: true
                color: root.primary
                font.bold: true
                font.pixelSize: 17
                text: !root.online ? "Connecting to MPD…" : root.song.title ?? "Music"
            }
            LabelText {
                visible: !!root.song.file
                color: root.muted
                font.pixelSize: 12
                text: root.playCount(root.song.file)
            }
            ActionButton {
                visible: !!root.song.file
                selected: !!root.history[root.song.file]?.favorite
                enabled: root.online
                text: selected ? "" : ""
                hint: selected ? "Remove from favorites" : "Add to favorites"
                symbol: true
                onClicked: root.command("favorite", root.song.file)
            }
            ActionButton { text: ""; symbol: true; hint: "Hide player (Esc)"; onClicked: root.dismiss() }
        }
        LabelText {
            Layout.fillWidth: true
            color: root.muted
            text: [root.song.artist, root.song.album].filter(Boolean).join("  /  ") || root.library.length + " tracks"
        }
        RowLayout {
            LabelText { text: root.clock(root.elapsed); font.pixelSize: 12 }
            Slider {
                id: seek
                Layout.fillWidth: true
                implicitHeight: 20
                enabled: root.duration > 0 && root.stateInfo.state !== "stop"
                to: Math.max(1, root.duration)
                value: root.elapsed
                live: false
                onMoved: if (!pressed) root.command("seek", String(value))
                onPressedChanged: if (!pressed) root.command("seek", String(valueAt(position)))
                background: Rectangle {
                    x: seek.leftPadding
                    y: (seek.height - height) / 2
                    width: seek.availableWidth
                    height: 4
                    radius: 2
                    color: root.line
                    Rectangle { width: seek.visualPosition * parent.width; height: parent.height; radius: 2; color: root.primary }
                }
                handle: Rectangle {
                    x: seek.leftPadding + seek.visualPosition * (seek.availableWidth - width)
                    y: (seek.height - height) / 2
                    width: 10
                    height: width
                    radius: 5
                    color: seek.visualFocus || seek.pressed ? root.ink : root.primary
                }
            }
            LabelText { text: root.clock(root.duration); font.pixelSize: 12 }
        }
        RowLayout {
            enabled: root.online
            spacing: root.unit
            ActionButton { text: ""; symbol: true; hint: "Previous"; onClicked: root.command("previous", "") }
            ActionButton {
                text: root.playing ? "" : ""
                symbol: true
                selected: true
                hint: root.playing ? "Pause" : "Play"
                onClicked: root.command("toggle", "")
            }
            ActionButton { text: ""; symbol: true; hint: "Next"; onClicked: root.command("next", "") }
            ActionButton { text: ""; symbol: true; hint: "Stop"; onClicked: root.command("stop", "") }
            Item { Layout.fillWidth: true }
            ActionButton { text: "  Shuffle"; selected: !!root.stateInfo.shuffle; onClicked: root.command("random", "") }
            ActionButton {
                readonly property string mode: root.stateInfo.mode ?? "off"
                text: "  " + ({off: "Repeat off", repeat: "Repeat all", one: "Repeat one"})[mode]
                selected: mode !== "off"
                onClicked: root.command(({off: "repeat", repeat: "one", one: "off"})[mode], "")
            }
        }
        Rectangle { Layout.fillWidth: true; implicitHeight: 1; color: root.line }
        RowLayout {
            spacing: root.unit
            Repeater {
                model: ["Library", "Queue", "Playlists"]
                ActionButton {
                    required property string modelData
                    required property int index
                    text: modelData + " " + [root.library.length, root.queue.length, root.lists.length][index]
                    selected: root.page === index
                    onClicked: { root.page = index; root.message = "" }
                }
            }
            Item { Layout.fillWidth: true }
            ActionButton {
                text: ""
                symbol: true
                hint: "Refresh library"
                enabled: root.online && !root.stateInfo.updating
                onClicked: root.command("update", "")
            }
        }
        RowLayout {
            visible: root.page === 0
            Entry {
                id: search
                placeholderText: "Search tracks, artists or folders"
                objectName: "search"
                onTextChanged: view.positionViewAtBeginning()
                onAccepted: if (root.results.length) root.activate(root.results[0])
                KeyNavigation.down: view
            }
            ActionButton { visible: search.text.length > 0; text: ""; hint: "Clear search"; onClicked: search.clear() }
            ActionButton {
                text: root.width >= 560 ? "  Favorites" : ""
                hint: selected ? "Show all tracks" : "Show favorites only"
                selected: root.favoritesOnly
                onClicked: root.favoritesOnly = !root.favoritesOnly
            }
            ComboBox {
                id: sort
                model: ["Newest", "Most played", "Last played", "Title A–Z", "Folder"]
                currentIndex: root.sortIndex
                onActivated: index => root.sortIndex = index
                implicitWidth: 138
                implicitHeight: 34
                font.family: root.face
                font.pixelSize: 13
                Accessible.name: "Sort library"
                palette.window: root.surface
                palette.base: root.surface
                palette.text: root.ink
                palette.buttonText: root.ink
                palette.highlight: root.hover
                palette.highlightedText: root.primary
                contentItem: LabelText {
                    leftPadding: 10
                    font: sort.font
                    text: sort.displayText
                    color: root.primary
                }
                indicator: LabelText {
                    x: sort.width - width - 12
                    anchors.verticalCenter: parent.verticalCenter
                    text: ""
                    color: root.primary
                    font.pixelSize: 12
                }
                background: Rectangle {
                    color: sort.hovered ? root.hover : root.surface
                    radius: root.unit
                    border.color: sort.visualFocus ? root.primary : root.line
                }
            }
        }
        RowLayout {
            visible: root.page === 1
            Entry {
                id: nameField
                placeholderText: "New playlist name"
                onAccepted: if (saveButton.enabled) saveButton.clicked()
            }
            ActionButton {
                id: saveButton
                text: "Save queue"
                selected: true
                enabled: root.online && root.queue.length > 0 && nameField.text.trim().length > 0
                onClicked: root.command("save", nameField.text.trim())
            }
        }
        LabelText {
            visible: root.page === 2
            text: "Play a playlist to replace the current queue."
            color: root.muted
            Layout.fillWidth: true
        }
        ListView {
            id: view
            Layout.fillWidth: true
            Layout.fillHeight: true
            clip: true
            boundsBehavior: Flickable.StopAtBounds
            model: root.page === 0 ? root.results : root.page === 1 ? root.queue : root.lists
            ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }
            Keys.onReturnPressed: if (currentIndex >= 0) root.activate(model[currentIndex])
            delegate: Rectangle {
                id: row
                required property var modelData
                required property int index
                readonly property bool active: root.page === 1 && modelData.id === root.song.id
                width: view.width - 12
                height: view.height / Math.max(1, Math.floor(view.height / 40))
                radius: root.unit
                color: click.hovered ? root.hover : active ? root.selection : "transparent"
                border.color: view.activeFocus && ListView.isCurrentItem ? root.primary : "transparent"
                RowLayout {
                    anchors.fill: parent
                    spacing: root.unit
                    Button {
                        id: click
                        Layout.fillWidth: true
                        Layout.fillHeight: true
                        enabled: root.online
                        focusPolicy: Qt.NoFocus
                        hoverEnabled: true
                        background: null
                        Accessible.name: root.page === 2 ? "Play " + row.modelData : "Play " + row.modelData.title
                        onClicked: root.activate(row.modelData)
                        contentItem: ColumnLayout {
                            spacing: 0
                            LabelText {
                                Layout.fillWidth: true
                                text: root.page === 2 ? String(row.modelData) : row.modelData.title ?? ""
                                color: row.active ? root.primary : root.ink
                                font.bold: row.active || root.page === 2
                            }
                            LabelText {
                                Layout.fillWidth: true
                                visible: root.page !== 2
                                color: root.muted
                                font.pixelSize: 11
                                text: [row.modelData.artist, row.modelData.album].filter(Boolean).join("  /  ")
                            }
                        }
                    }
                    LabelText {
                        visible: !!row.modelData.file
                        color: root.muted
                        font.pixelSize: 12
                        text: root.playCount(row.modelData.file)
                    }
                    ActionButton {
                        visible: !!row.modelData.file
                        selected: !!root.history[row.modelData.file]?.favorite
                        enabled: root.online
                        text: selected ? "" : ""
                        hint: selected ? "Remove from favorites" : "Add to favorites"
                        symbol: true
                        onClicked: root.command("favorite", row.modelData.file)
                    }
                    LabelText {
                        visible: root.page !== 2
                        color: root.muted
                        font.pixelSize: 12
                        text: root.clock(Number(row.modelData.duration ?? 0))
                    }
                    ActionButton {
                        text: ["+", "−", "Play"][root.page]
                        hint: ["Add to queue", "Remove from queue", "Play playlist"][root.page]
                        enabled: root.online
                        onClicked: {
                            if (root.page === 2) root.activate(row.modelData)
                            else if (root.page === 0) root.command("add", row.modelData.file)
                            else root.command("deleteid", row.modelData.id)
                        }
                    }
                }
            }
            LabelText {
                anchors.centerIn: parent
                visible: !view.count
                color: root.muted
                text: [root.favoritesOnly ? "No favorites found" : "No tracks found", "Use + in Library to add tracks", "Save a queue to create a playlist"][root.page]
            }
        }
        LabelText {
            Layout.fillWidth: true
            visible: !!text
            text: root.message || root.stateInfo.error || (root.stateInfo.updating ? "Refreshing library…" : "")
            color: root.message.startsWith("Saved ") ? root.primary : root.warning
            wrapMode: Text.Wrap
            maximumLineCount: 2
        }
    }
}
