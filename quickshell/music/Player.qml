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
    property var recent: []
    property int sortIndex: 0
    property var queue: []
    property var lists: []
    property string expanded: ""
    readonly property var playlistRows: {
        if (page !== 2) return []
        const byFile = new Map()
        if (expanded) {
            for (const song of library) byFile.set(song.file, song)
        }
        const rows = []
        for (const list of lists) {
            const open = list.name === expanded
            rows.push({header: true, name: list.name, title: list.name, count: list.files.length,
                       error: list.error, open: open})
            if (!open) continue
            list.files.forEach((file, position) => {
                const track = byFile.get(file)
                rows.push({name: list.name, position: position, file: file, missing: !track,
                           title: track?.title ?? file.split("/").pop(), artist: track?.artist,
                           album: track?.album, duration: track?.duration})
            })
        }
        return rows
    }
    readonly property var recentRows: {
        if (page !== 3) return []
        const byFile = new Map()
        for (const song of library) byFile.set(song.file, song)
        return recent.map((entry, position) => {
            const track = byFile.get(entry.file)
            return {
                id: entry.id,
                position: position,
                file: entry.file,
                played_at: entry.played_at,
                missing: !track,
                title: track?.title ?? entry.file.split("/").pop(),
                artist: track?.artist,
                album: track?.album,
                duration: track?.duration
            }
        })
    }
    property var stateInfo: ({state: "offline"})
    property string message: ""
    property bool messageDone: false
    property string dismissHint: "Hide player (Esc)"
    // 0 library, 1 queue, 2 playlists, 3 last played, 4 favorites
    property int page: 0
    // Library and favorites share the search field, sorting and row actions.
    readonly property bool browsing: page === 0 || page === 4
    readonly property var favorites: library.filter(t => history[t.file]?.favorite)
    property real elapsed: 0
    property int lastAudible: 25
    property int pendingVolume: -1
    property bool volumeDirty: false
    property double lastVolumeSent: 0
    property real wheelCarry: 0
    readonly property bool hasVolume: online && (stateInfo.volume ?? -1) >= 0
    readonly property bool compact: width < 630
    readonly property bool online: stateInfo.state !== "offline"
    readonly property bool playing: stateInfo.state === "play"
    readonly property var song: stateInfo.current ?? ({})
    readonly property var upcomingQueue: {
        if (!queue.length || stateInfo.state === "stop" || !song.id) return queue
        const index = queue.findIndex(t => t.id === song.id)
        if (index < 0) return queue
        if (stateInfo.shuffle) {
            const current = queue[index]
            const nextId = stateInfo.next_id ?? ""
            const nextTrack = nextId && nextId !== current.id ? queue.find(t => t.id === nextId) : null
            const rest = queue.filter(t => t.id !== current.id && (!nextTrack || t.id !== nextTrack.id))
            return nextTrack ? [current, nextTrack].concat(rest) : [current].concat(rest)
        }
        const tail = queue.slice(index)
        return stateInfo.mode === "repeat" ? tail.concat(queue.slice(0, index)) : tail
    }
    readonly property real duration: stateInfo.duration ?? 0
    readonly property var rows: browsing ? results : page === 1 ? upcomingQueue : page === 2 ? playlistRows : recentRows
    readonly property var results: {
        const needle = search.text.trim().toLocaleLowerCase()
        const rows = (page === 4 ? favorites : library).filter(t =>
            !needle || [t.title, t.artist, t.album, t.file].join(" ").toLocaleLowerCase().includes(needle))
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
    signal command(string action, var arg)
    signal dismiss()
    color: surface
    radius: 10
    border.color: primary

    function receive(data) {
        const place = view.place()
        if (data.library !== undefined) library = data.library
        if (data.history !== undefined) history = data.history
        if (data.recent !== undefined) recent = data.recent
        if (data.queue !== undefined) queue = data.queue
        if (data.lists !== undefined) lists = data.lists
        view.restore(place)
        if (data.message !== undefined) {
            message = data.message
            messageDone = !!data.done
            if (message.startsWith("Saved ")) nameField.clear()
        }
        if (data.state !== undefined) {
            stateInfo = data
            if (data.volume > 0 && pendingVolume < 0) lastAudible = data.volume
            if (hasVolume) {
                if (data.volume === pendingVolume) {
                    pendingVolume = -1
                    volumeConfirm.stop()
                }
                if (!volume.pressed && !volumeDirty && pendingVolume < 0)
                    volume.value = data.volume
            }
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
    function activate(item, index) {
        if (!online || item.missing) return
        if (browsing || page === 3) command("start", item.file)
        else if (page === 1) command("playid", item.id)
        else if (item.header) {
            if (!item.count) return
            expanded = item.open ? "" : item.name
            // Collapsing the previous playlist can move this header up.
            const header = playlistRows.findIndex(row => row.header && row.name === item.name)
            view.currentIndex = header
            view.positionViewAtIndex(header, ListView.Beginning)
        } else {
            command("load_at", {name: item.name, index: item.position, file: item.file})
        }
    }
    function openMenu(item, x, y, byKeyboard) {
        if (!online || !item || item.header || (item.missing && page !== 2)) return
        songMenu.track = item
        songMenu.page = page
        songMenu.files = page === 2 ? lists.find(list => list.name === item.name)?.files ?? [] : []
        songMenu.byKeyboard = !!byKeyboard
        songMenu.popup(root, x, y)
    }
    function sameRow(a, b) {
        return a.file === b.file && a.id === b.id && a.name === b.name && a.position === b.position
    }
    function flushVolume() {
        volumeDirty = false
        volumeCooldown.stop()
        if (!hasVolume) return
        const level = Math.max(0, Math.min(100, Math.round(volume.value)))
        if (level > 0) lastAudible = level
        if (pendingVolume === level) return
        pendingVolume = level
        lastVolumeSent = Date.now()
        volumeConfirm.restart()
        command("volume", level)
    }
    function queueVolume(immediate) {
        if (!hasVolume) return
        const level = Math.max(0, Math.min(100, Math.round(volume.value)))
        if (level > 0) lastAudible = level
        if (immediate || Date.now() - lastVolumeSent >= 25) flushVolume()
        else {
            volumeDirty = true
            if (!volumeCooldown.running) volumeCooldown.start()
        }
    }
    function adjustVolume(level, immediate) {
        if (!hasVolume) return
        const target = Math.max(0, Math.min(100, Math.round(level)))
        if (target === Math.round(volume.value) && pendingVolume < 0) return
        volume.value = target
        queueVolume(immediate)
    }
    Timer {
        id: volumeCooldown
        interval: 25
        onTriggered: if (root.volumeDirty) root.flushVolume()
    }
    Timer {
        id: volumeConfirm
        interval: 400
        onTriggered: {
            root.pendingVolume = -1
            if (root.hasVolume && !volume.pressed && !root.volumeDirty)
                volume.value = root.stateInfo.volume
        }
    }
    Timer {
        id: tick
        interval: 1000
        repeat: true
        onTriggered: root.elapsed = Math.min(root.duration, root.elapsed + 1)
    }
    Shortcut { sequence: "Ctrl+D"; onActivated: view.scrollBy(view.height, true) }
    Shortcut { sequence: "Ctrl+U"; onActivated: view.scrollBy(-view.height, true) }
    // An open menu handles Escape itself and must not take the player with it.
    Shortcut { sequence: "Escape"; enabled: !songMenu.visible; onActivated: root.dismiss() }
    Shortcut { sequence: "Ctrl+F"; onActivated: { if (!root.browsing) root.page = 0; search.forceActiveFocus() } }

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
        property int symbolSize: 17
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
            font.pixelSize: control.symbol ? control.symbolSize : 13
            color: !control.enabled ? Qt.alpha(root.muted, 0.5) : control.selected || control.hovered ? root.primary : root.ink
        }
        background: Rectangle {
            radius: root.unit
            color: control.down ? root.line : control.hovered ? root.hover : control.selected ? root.selection : "transparent"
            border.color: control.visualFocus ? root.primary : "transparent"
        }
    }
    component SongMenuItem: MenuItem {
        id: menuItem
        property bool shown: subMenu?.shown ?? true
        property string note: ""
        visible: shown
        // Arrow keys would still stop on a hidden entry.
        enabled: shown
        implicitHeight: 28
        leftPadding: 10
        rightPadding: 10
        contentItem: RowLayout {
            spacing: root.unit
            LabelText {
                Layout.fillWidth: true
                text: menuItem.text
                font.pixelSize: 13
                color: !menuItem.enabled ? Qt.alpha(root.muted, 0.6) : menuItem.highlighted ? root.primary : root.ink
            }
            LabelText {
                visible: !!text
                text: menuItem.subMenu ? "\uf054" : menuItem.note
                font.pixelSize: 11
                color: root.muted
            }
        }
        arrow: null
        background: Rectangle {
            radius: root.unit
            color: menuItem.highlighted && menuItem.enabled ? root.hover : "transparent"
        }
    }
    component SongMenuLine: MenuSeparator {
        property bool shown: true
        visible: shown
        padding: 0
        verticalPadding: 4
        contentItem: Rectangle { implicitHeight: 1; color: root.line }
    }
    component SongMenuPanel: Menu {
        id: panel
        property bool shown: true
        width: 214
        padding: 4
        delegate: SongMenuItem {}
        // The default ListView misplaces hidden entries and skips keyboard
        // focus past them. A column leaves them out of the layout.
        contentItem: Flickable {
            id: menuFlick
            implicitHeight: menuColumn.implicitHeight
            contentHeight: menuColumn.implicitHeight
            interactive: contentHeight > height
            boundsBehavior: Flickable.StopAtBounds
            clip: true
            ScrollIndicator.vertical: ScrollIndicator {}
            readonly property Item currentEntry: panel.itemAt(panel.currentIndex)
            onCurrentEntryChanged: {
                if (!currentEntry) return
                contentY = Math.max(currentEntry.y + currentEntry.height - height, Math.min(contentY, currentEntry.y))
            }
            Column {
                id: menuColumn
                Repeater { model: panel.contentModel }
            }
        }
        background: Rectangle {
            radius: root.unit
            color: root.surface
            border.color: Qt.alpha(root.primary, 0.5)
        }
    }
    component PlaylistMenu: SongMenuPanel {
        id: playlistMenu
        property string exclude: ""
        property string emptyText: ""
        readonly property var targets: root.lists.filter(list => list.name !== exclude)
        signal chosen(string name)
        SongMenuItem {
            shown: !playlistMenu.targets.length
            enabled: false
            text: playlistMenu.emptyText
        }
        Instantiator {
            model: playlistMenu.targets
            delegate: SongMenuItem {
                required property var modelData
                text: modelData.name
                note: modelData.error ? "unreadable" : modelData.files.includes(songMenu.track.file) ? "added" : ""
                enabled: !note
                onTriggered: playlistMenu.chosen(modelData.name)
            }
            onObjectAdded: (index, object) => playlistMenu.insertItem(index + 1, object)
            onObjectRemoved: (index, object) => playlistMenu.removeItem(object)
        }
    }
    component Entry: TextField {
        id: field
        // TextField handles Ctrl+U as clear-line before window shortcuts.
        Keys.onPressed: event => {
            if (event.modifiers !== Qt.ControlModifier || (event.key !== Qt.Key_D && event.key !== Qt.Key_U)) return
            event.accepted = true
            view.scrollBy(event.key === Qt.Key_D ? view.height : -view.height, true)
        }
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

    SongMenuPanel {
        id: songMenu
        objectName: "songMenu"
        // Captured on opening, so a refresh of the list cannot retarget the menu.
        property var track: ({})
        property var files: []
        property int page: 0
        property bool byKeyboard: false
        readonly property bool inQueue: page === 1
        readonly property bool inPlaylist: page === 2
        readonly property bool local: !!track.file
        readonly property bool playable: !track.missing
        readonly property bool current: inQueue && track.id === root.song.id
        // Without modal, the click that closes the menu would also play a row.
        modal: true
        dim: false
        // Qt 6.8 does not give focus back to the list on its own.
        onClosed: if (byKeyboard) view.forceActiveFocus()
        SongMenuItem {
            objectName: "menu-play"
            shown: songMenu.playable
            text: songMenu.inPlaylist ? "Play playlist from here" : "Play now"
            onTriggered: {
                const track = songMenu.track
                if (songMenu.inPlaylist) root.command("load_at", {name: track.name, index: track.position, file: track.file})
                else if (songMenu.inQueue) root.command("playid", track.id)
                else root.command("start", track.file)
            }
        }
        SongMenuItem {
            objectName: "menu-next"
            shown: songMenu.playable && !songMenu.current
            text: "Play next"
            onTriggered: songMenu.inQueue ? root.command("move_next", songMenu.track.id)
                                          : root.command("add_next", songMenu.track.file)
        }
        SongMenuItem {
            objectName: "menu-queue"
            shown: songMenu.playable && !songMenu.inQueue
            text: "Add to queue"
            onTriggered: root.command("add", songMenu.track.file)
        }
        SongMenuLine { shown: songMenu.playable && songMenu.local }
        PlaylistMenu {
            objectName: "menu-move"
            title: "Move song to…"
            shown: songMenu.inPlaylist
            exclude: songMenu.track.name ?? ""
            emptyText: "No other playlists"
            onChosen: name => root.command("playlist_move", {name: songMenu.track.name, index: songMenu.track.position,
                                                             file: songMenu.track.file, files: songMenu.files, target: name})
        }
        PlaylistMenu {
            objectName: "menu-add"
            title: songMenu.inPlaylist ? "Copy song to…" : "Add to playlist…"
            shown: songMenu.playable && songMenu.local
            exclude: songMenu.inPlaylist ? songMenu.track.name ?? "" : ""
            emptyText: songMenu.inPlaylist ? "No other playlists" : "No playlists yet"
            onChosen: name => root.command("playlist_add", {file: songMenu.track.file, target: name})
        }
        SongMenuItem {
            objectName: "menu-favorite"
            shown: songMenu.playable && songMenu.local
            text: root.history[songMenu.track.file]?.favorite ? "Remove from favorites" : "Add to favorites"
            onTriggered: root.command("favorite", songMenu.track.file)
        }
        SongMenuLine { shown: songMenu.inQueue || songMenu.inPlaylist }
        SongMenuItem {
            objectName: "menu-remove"
            shown: songMenu.inQueue || songMenu.inPlaylist
            text: songMenu.inQueue ? "Remove from queue" : "Remove from playlist"
            onTriggered: {
                const track = songMenu.track
                if (songMenu.inQueue) root.command("deleteid", track.id)
                else root.command("playlist_remove", {name: track.name, index: track.position, file: track.file, files: songMenu.files})
            }
        }
    }
    onOnlineChanged: if (!online) songMenu.close()

    ColumnLayout {
        anchors.fill: parent
        anchors.margins: 16
        spacing: root.unit
        RowLayout {
            spacing: root.unit
            Image {
                objectName: "appIcon"
                source: Qt.resolvedUrl("icon.svg")
                sourceSize: Qt.size(26, 26)
                Layout.preferredWidth: 26
                Layout.preferredHeight: 26
                fillMode: Image.PreserveAspectFit
                smooth: true
                mipmap: true
            }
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
            ActionButton { text: ""; symbol: true; hint: root.dismissHint; onClicked: root.dismiss() }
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
            RowLayout {
                objectName: "volumeControl"
                spacing: 2
                WheelHandler {
                    target: null
                    enabled: root.hasVolume
                    acceptedDevices: PointerDevice.Mouse | PointerDevice.TouchPad
                    onWheel: event => {
                        // Hyprland scroll_factor 0.5 halves mouse wheel deltas (60 per notch),
                        // so dividing by 12 gives a 5% step per physical notch while keeping
                        // smooth accumulation for high-resolution wheels and touchpads.
                        const raw = event.pixelDelta.y ? event.pixelDelta.y / 12 : event.angleDelta.y / 12
                        root.wheelCarry += raw
                        const step = Math.trunc(root.wheelCarry)
                        if (!step) return
                        root.wheelCarry -= step
                        const current = Math.round(volume.value)
                        const target = Math.max(0, Math.min(100, current + step))
                        if (target === current) {
                            root.wheelCarry = 0
                            return
                        }
                        root.adjustVolume(target, false)
                    }
                }
                ActionButton {
                    objectName: "mute"
                    symbol: true
                    text: volume.value === 0 ? "󰖁" : volume.value < 50 ? "" : ""
                    selected: root.hasVolume && volume.value === 0
                    enabled: root.hasVolume
                    hint: !root.hasVolume ? "MPD volume unavailable" : selected ? "Unmute music" : "Mute music"
                    onClicked: root.adjustVolume(selected ? root.lastAudible : 0, true)
                }
                Slider {
                    id: volume
                    objectName: "volume"
                    Accessible.name: "Music volume"
                    enabled: root.hasVolume
                    Layout.minimumWidth: 55
                    Layout.preferredWidth: root.compact ? 92 : 128
                    implicitHeight: 28
                    to: 100
                    stepSize: 1
                    wheelEnabled: false
                    onMoved: root.queueVolume(false)
                    onPressedChanged: if (!pressed && root.volumeDirty) root.flushVolume()
                    HoverHandler { cursorShape: Qt.PointingHandCursor }
                    background: Rectangle {
                        x: volume.leftPadding
                        y: (volume.height - height) / 2
                        width: volume.availableWidth
                        height: 5
                        radius: 2.5
                        color: root.line
                        Rectangle {
                            width: volume.visualPosition * parent.width
                            height: parent.height
                            radius: 2.5
                            color: root.hasVolume ? root.primary : "transparent"
                        }
                    }
                    handle: Rectangle {
                        x: volume.leftPadding + volume.visualPosition * (volume.availableWidth - width)
                        y: (volume.height - height) / 2
                        width: volume.hovered || volume.pressed ? 14 : 12
                        height: width
                        radius: width / 2
                        visible: root.hasVolume
                        color: volume.visualFocus || volume.pressed || volume.hovered ? root.ink : root.primary
                    }
                }
                LabelText {
                    Layout.preferredWidth: 34
                    font.pixelSize: 12
                    color: root.hasVolume ? root.ink : root.muted
                    horizontalAlignment: Text.AlignRight
                    text: root.hasVolume ? Math.round(volume.value) + "%" : "N/A"
                }
            }
            Item { Layout.fillWidth: true }
            ActionButton {
                text: ""
                symbol: true
                hint: "Shuffle"
                selected: !!root.stateInfo.shuffle
                onClicked: root.command("random", "")
            }
            ActionButton {
                readonly property string mode: root.stateInfo.mode ?? "off"
                hint: ({off: "Repeat off", repeat: "Repeat all", one: "Repeat one"})[mode]
                text: mode === "one" ? "󰑘" : "󰑖"
                symbol: true
                symbolSize: 22
                selected: mode !== "off"
                onClicked: root.command(({off: "repeat", repeat: "one", one: "off"})[mode], "")
            }
        }
        Rectangle { Layout.fillWidth: true; implicitHeight: 1; color: root.line }
        RowLayout {
            spacing: root.unit
            Repeater {
                model: [
                    {page: 0, name: "Library", icon: ""},
                    {page: 1, name: "Queue", icon: ""},
                    {page: 2, name: "Playlists", icon: "󰲸", size: 23},
                    {page: 4, name: "Favorites", icon: ""},
                    {page: 3, name: "Last played", icon: ""}
                ]
                ActionButton {
                    required property var modelData
                    readonly property int count: [root.library.length, root.upcomingQueue.length, root.lists.length, root.recent.length, root.favorites.length][modelData.page]
                    objectName: "tab-" + modelData.name.toLowerCase().replace(" ", "-")
                    implicitWidth: 44
                    text: modelData.icon
                    symbol: true
                    symbolSize: modelData.size ?? 17
                    hint: modelData.name + " (" + count + ")"
                    selected: root.page === modelData.page
                    onClicked: { root.page = modelData.page; root.message = "" }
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
            visible: root.browsing
            Entry {
                id: search
                placeholderText: root.page === 4 ? "Search favorites" : "Search tracks, artists or folders"
                objectName: "search"
                onTextChanged: view.positionViewAtBeginning()
                onAccepted: if (root.results.length) root.activate(root.results[0])
                KeyNavigation.down: view
            }
            ActionButton { visible: search.text.length > 0; text: ""; hint: "Clear search"; onClicked: search.clear() }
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
            text: "Expand a playlist to choose a track. Playback replaces the queue."
            font.pixelSize: 12
            color: root.muted
            Layout.fillWidth: true
        }
        ListView {
            id: view
            objectName: "tracks"
            readonly property int visibleRows: Math.max(1, Math.floor(height / 40))
            readonly property real rowHeight: height / visibleRows
            readonly property int rowsPerStep: Math.min(4, Math.max(1, visibleRows - 1))
            Layout.fillWidth: true
            Layout.fillHeight: true
            clip: true
            boundsBehavior: Flickable.StopAtBounds
            model: root.rows
            ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }
            function scrollBy(distance, keyboard) {
                cancelFlick()
                const end = originY + Math.max(0, contentHeight - height)
                const top = Math.max(originY, Math.min(end, contentY + distance))
                if (keyboard && activeFocus && count) {
                    const first = Math.round((top - originY) / rowHeight)
                    const next = currentIndex + Math.sign(distance) * visibleRows
                    currentIndex = Math.max(first, Math.min(count - 1, first + visibleRows - 1, next))
                }
                contentY = top
            }
            WheelHandler {
                target: null
                acceptedDevices: PointerDevice.Mouse | PointerDevice.TouchPad
                onWheel: event => {
                    // A standard wheel step is 120 units. Keep fractional input
                    // from compositor scaling and high-resolution wheels.
                    const distance = event.pixelDelta.y ? event.pixelDelta.y * 1.75
                        : event.angleDelta.y / 120 * view.rowsPerStep * view.rowHeight
                    view.scrollBy(-distance, false)
                }
            }
            // New rows reset the list to its first entry. Remember the visible
            // and selected songs, since their row numbers can change.
            function place() {
                const visible = []
                for (let i = Math.max(0, indexAt(1, contentY + 1)); i < count; i++) {
                    const item = itemAtIndex(i)
                    if (!item || item.y >= contentY + height) break
                    visible.push({index: i, offset: contentY - item.y})
                }
                return {rows: root.rows, atTop: atYBeginning, visible: visible, current: currentIndex}
            }
            // The row closest to its old number, because songs can repeat.
            function find(old, index) {
                const wanted = old[index]
                const same = row => row && row.file === wanted.file && row.id === wanted.id
                    && row.name === wanted.name && !row.header === !wanted.header
                for (let step = 0; step < Math.max(old.length, count); step++) {
                    if (same(root.rows[index - step])) return index - step
                    if (same(root.rows[index + step])) return index + step
                }
                return -1
            }
            function restore(place) {
                if (root.rows === place.rows || !count) return
                if (place.current >= 0 && place.current < place.rows.length) {
                    const row = find(place.rows, place.current)
                    currentIndex = row < 0 ? Math.min(place.current, count - 1) : row
                }
                if (place.atTop) {
                    positionViewAtBeginning()
                    return
                }
                // Follow the row that moved least. The first one may have been
                // removed, or sorted to the other end of the list.
                let anchor = null
                for (const old of place.visible) {
                    const row = find(place.rows, old.index)
                    const moved = Math.abs(row - old.index)
                    if (row >= 0 && (!anchor || moved < anchor.moved)) anchor = {row: row, offset: old.offset, moved: moved}
                }
                if (!anchor) {
                    if (!place.visible.length) return
                    anchor = {row: Math.min(place.visible[0].index, count - 1), offset: place.visible[0].offset}
                }
                positionViewAtIndex(anchor.row, ListView.Beginning)
                const item = itemAtIndex(anchor.row)
                const end = originY + Math.max(0, contentHeight - height)
                if (item) contentY = Math.max(originY, Math.min(item.y + anchor.offset, end))
            }
            function openCurrentMenu() {
                if (!currentItem) return
                const spot = currentItem.mapToItem(root, 40, rowHeight / 2)
                root.openMenu(root.rows[currentIndex], spot.x, spot.y, true)
            }
            Keys.onMenuPressed: openCurrentMenu()
            Keys.onPressed: event => {
                if (event.key !== Qt.Key_F10 || event.modifiers !== Qt.ShiftModifier) return
                event.accepted = true
                openCurrentMenu()
            }
            Keys.onReturnPressed: if (currentIndex >= 0) root.activate(model[currentIndex], currentIndex)
            delegate: Rectangle {
                id: row
                required property var modelData
                required property int index
                readonly property bool header: !!modelData.header
                readonly property bool entry: root.page === 2 && !header
                readonly property bool active: root.page === 1 ? modelData.id === root.song.id
                    : root.page === 3 ? index === 0 && modelData.file === root.song.file
                    : entry && modelData.file === root.song.file
                width: view.width - 12
                height: view.rowHeight
                radius: root.unit
                color: click.hovered || (songMenu.visible && !header && root.sameRow(modelData, songMenu.track)) ? root.hover : active || (header && modelData.open) ? root.selection : "transparent"
                border.color: view.activeFocus && ListView.isCurrentItem ? root.primary : "transparent"
                TapHandler {
                    acceptedButtons: Qt.RightButton
                    onTapped: point => {
                        const spot = row.mapToItem(root, point.position)
                        root.openMenu(row.modelData, spot.x, spot.y)
                    }
                }
                RowLayout {
                    anchors.fill: parent
                    spacing: root.unit
                    ActionButton {
                        visible: row.header
                        text: ""
                        symbol: true
                        hint: "Shuffle " + (row.modelData.name ?? "")
                        enabled: root.online && !!row.modelData.count
                        onClicked: root.command("shuffle_list", row.modelData.name)
                    }
                    LabelText {
                        visible: row.entry
                        Layout.preferredWidth: 34
                        horizontalAlignment: Text.AlignRight
                        color: row.active ? root.primary : root.muted
                        font.pixelSize: 12
                        text: row.entry ? String(row.modelData.position + 1) : ""
                    }
                    Button {
                        id: click
                        Layout.fillWidth: true
                        Layout.fillHeight: true
                        enabled: root.online && !row.modelData.missing && (!row.header || row.modelData.count > 0)
                        focusPolicy: Qt.NoFocus
                        hoverEnabled: true
                        background: null
                        Accessible.name: (row.header ? (row.modelData.open ? "Collapse " : "Expand ") : "Play ")
                                         + row.modelData.title
                        onClicked: root.activate(row.modelData, row.index)
                        contentItem: ColumnLayout {
                            spacing: 0
                            LabelText {
                                Layout.fillWidth: true
                                text: (row.header ? (row.modelData.open ? "  " : "  ") : "") + (row.modelData.title ?? "")
                                color: row.active || (row.header && row.modelData.open) ? root.primary : root.ink
                                font.bold: row.active || row.header
                            }
                            LabelText {
                                Layout.fillWidth: true
                                visible: !row.header
                                color: row.modelData.missing ? root.warning : root.muted
                                font.pixelSize: 11
                                text: row.modelData.missing ? "Missing from library"
                                    : [row.modelData.artist, row.modelData.album].filter(Boolean).join("  /  ")
                            }
                        }
                    }
                    LabelText {
                        visible: !!row.modelData.file && !row.modelData.missing
                        color: root.muted
                        font.pixelSize: 12
                        text: root.playCount(row.modelData.file)
                    }
                    ActionButton {
                        visible: !!row.modelData.file && !row.modelData.missing
                        selected: !!root.history[row.modelData.file]?.favorite
                        enabled: root.online
                        text: selected ? "" : ""
                        hint: selected ? "Remove from favorites" : "Add to favorites"
                        symbol: true
                        onClicked: root.command("favorite", row.modelData.file)
                    }
                    LabelText {
                        visible: !row.modelData.missing
                        color: row.modelData.error ? root.warning : root.muted
                        font.pixelSize: 12
                        text: row.header ? (row.modelData.error || row.modelData.count + (row.modelData.count === 1 ? " track" : " tracks"))
                                         : root.clock(Number(row.modelData.duration ?? 0))
                    }
                    ActionButton {
                        visible: !row.entry && !row.modelData.missing
                        text: ["+", "−", "Play", "+", "+"][root.page]
                        hint: ["Add to queue", "Remove from queue", "Play playlist", "Add to queue", "Add to queue"][root.page]
                        enabled: root.online && (!row.header || row.modelData.count > 0)
                        onClicked: {
                            if (row.header) root.command("load", row.modelData.name)
                            else if (root.page === 1) root.command("deleteid", row.modelData.id)
                            else root.command("add", row.modelData.file)
                        }
                    }
                }
            }
            LabelText {
                anchors.centerIn: parent
                visible: !view.count
                color: root.muted
                text: ["No tracks found", "Use + in Library to add tracks", "Save a queue to create a playlist", "No recently played tracks yet",
                       root.favorites.length ? "No favorites found" : "Click a song's star to add it here"][root.page]
            }
        }
        LabelText {
            Layout.fillWidth: true
            visible: !!text
            text: root.message || root.stateInfo.error || (root.stateInfo.updating ? "Refreshing library…" : "")
            color: root.message && root.messageDone ? root.primary : root.warning
            wrapMode: Text.Wrap
            maximumLineCount: 2
        }
    }
}
