import QtQuick
import QtTest
import "../quickshell/music"

Item {
    id: host
    width: 660
    height: 510
    Player {
        id: player
        anchors.fill: parent
        onCommand: (action, arg) => checks.commands.push([action, arg])
        onDismiss: checks.dismissed++
    }

    TestCase {
        id: checks
        name: "SongMenu"
        when: windowShown
        property var commands: []
        property int dismissed: 0
        readonly property var songs: Array.from({length: 40}, (_, i) => ({
            file: "s" + i + ".mp3", title: "Song " + i, artist: "Artist", album: "Album", id: String(100 + i), duration: "180"
        }))
        readonly property var catalog: [
            {name: "Mix", files: songs.map(t => t.file).concat(["gone.mp3"])},
            {name: "Chill", files: ["s3.mp3"]},
            {name: "Broken", files: [], error: "Cannot read playlist"},
            {name: "Drive", files: []}
        ]
        readonly property var view: findChild(player, "tracks")
        readonly property var menu: findChild(player, "songMenu")

        function init() {
            host.width = 660
            host.height = 510
            player.receive({library: songs, queue: songs.slice(0, 5), lists: catalog, history: {}, message: ""})
            player.receive({state: "play", current: songs[1], next_id: "102", mode: "off", shuffle: false, elapsed: 1, duration: 180, volume: 80})
            player.expanded = "Mix"
            player.sortIndex = 4
            commands = []
            dismissed = 0
        }
        function cleanup() {
            menu.close()
            tryVerify(() => !menu.visible)
        }
        function open(page, index) {
            player.page = page
            waitForRendering(player)
            view.positionViewAtIndex(index, ListView.Contain)
            waitForRendering(player)
            const item = view.itemAtIndex(index)
            mouseClick(item, 150, item.height / 2, Qt.RightButton)
        }
        // Entry positions are only final once the opened popup was laid out.
        function settle(popup) {
            tryVerify(() => popup.opened && popup.height >= Math.min(popup.implicitHeight, host.height)
                            && popup.implicitHeight > 28)
            waitForRendering(player)
        }
        function labels(from) {
            const result = []
            for (let i = 0; i < from.count; i++) {
                const item = from.itemAt(i)
                if (item.visible && item.text) result.push(item.text)
            }
            return result
        }
        function pick(from, text) {
            for (let i = 0; i < from.count; i++) {
                const item = from.itemAt(i)
                if (!item.visible || item.text !== text) continue
                mouseMove(item, 20, item.height / 2)
                mouseClick(item, 20, item.height / 2)
                return item
            }
            fail("No menu entry " + text)
        }
        function submenu(title) {
            const item = pick(menu, title)
            settle(item.subMenu)
            return item.subMenu
        }

        function test_move_from_playlist() {
            open(2, 3)
            settle(menu)
            compare(labels(menu), ["Play playlist from here", "Play next", "Add to queue", "Move song to…",
                                   "Copy song to…", "Add to favorites", "Remove from playlist"])
            const targets = submenu("Move song to…")
            compare(labels(targets), ["Chill", "Broken", "Drive"])
            verify(targets.itemAt(1).enabled)
            verify(!targets.itemAt(2).enabled)
            pick(targets, "Drive")
            compare(commands, [["playlist_move", {name: "Mix", index: 2, file: "s2.mp3", files: catalog[0].files, target: "Drive"}]])
            tryVerify(() => !menu.visible)
        }

        function test_target_with_song_is_disabled() {
            open(2, 4)
            settle(menu)
            const targets = submenu("Move song to…")
            verify(!targets.itemAt(1).enabled)
            pick(targets, "Chill")
            compare(commands, [])
        }

        function test_missing_track_can_be_moved_or_removed() {
            open(2, 41)
            settle(menu)
            compare(labels(menu), ["Move song to…", "Remove from playlist"])
            pick(menu, "Remove from playlist")
            compare(commands, [["playlist_remove", {name: "Mix", index: 40, file: "gone.mp3", files: catalog[0].files}]])
        }

        function test_library_and_queue_actions() {
            open(0, 2)
            settle(menu)
            compare(labels(menu), ["Play now", "Play next", "Add to queue", "Add to playlist…", "Add to favorites"])
            pick(submenu("Add to playlist…"), "Mix")
            compare(commands, [])
            cleanup()
            open(0, 2)
            settle(menu)
            pick(submenu("Add to playlist…"), "Drive")
            compare(commands, [["playlist_add", {file: "s2.mp3", target: "Drive"}]])

            // The queue starts at the current song, which cannot be played next.
            commands = []
            open(1, 0)
            settle(menu)
            compare(labels(menu), ["Play now", "Add to playlist…", "Add to favorites", "Remove from queue"])
            cleanup()
            open(1, 2)
            settle(menu)
            pick(menu, "Play next")
            compare(commands, [["move_next", "103"]])
        }

        function test_no_menu_on_playlist_header() {
            open(2, 0)
            verify(!menu.visible)
        }

        function test_no_other_playlists() {
            player.receive({lists: [catalog[0]]})
            open(2, 1)
            settle(menu)
            compare(labels(submenu("Move song to…")), ["No other playlists"])
        }

        function test_keyboard_and_dismissal() {
            player.page = 0
            view.currentIndex = 1
            view.forceActiveFocus()
            // Keep the pointer off the menu, since hovering also selects entries.
            mouseMove(player, 5, 5)
            keyClick(Qt.Key_F10, Qt.ShiftModifier)
            settle(menu)
            keyClick(Qt.Key_Escape)
            tryVerify(() => !menu.visible)
            compare(dismissed, 0)
            verify(view.activeFocus)
            keyClick(Qt.Key_Menu)
            settle(menu)
            // Down skips separators and hidden entries, Right opens the playlists.
            for (let i = 0; i < 4; i++) keyClick(Qt.Key_Down)
            keyClick(Qt.Key_Right)
            const targets = menu.itemAt(5).subMenu
            compare(targets.title, "Add to playlist…")
            tryVerify(() => targets.opened)
            keyClick(Qt.Key_Escape)
            keyClick(Qt.Key_Escape)
            tryVerify(() => !menu.visible)
            compare(dismissed, 0)
            compare(commands, [])
            keyClick(Qt.Key_Escape)
            compare(dismissed, 1)
        }

        function test_click_outside_only_closes() {
            open(0, 1)
            settle(menu)
            const item = view.itemAtIndex(5)
            mouseClick(item, 40, item.height / 2)
            tryVerify(() => !menu.visible)
            compare(commands, [])
        }

        function test_scroll_survives_playlist_edit() {
            player.page = 2
            view.currentIndex = 7
            wait(300)
            view.positionViewAtIndex(30, ListView.Center)
            waitForRendering(view)
            // Compare where a row appears, since list coordinates may shift.
            const spot = () => view.itemAtIndex(27).y - view.contentY
            const before = spot()
            verify(!view.atYBeginning)
            const lists = catalog.slice()
            lists[0] = {name: "Mix", files: catalog[0].files.filter(file => file !== "s28.mp3")}
            player.receive({lists: lists})
            compare(view.count, 41 + catalog.length - 1)
            fuzzyCompare(spot(), before, 1)
            wait(300)
            fuzzyCompare(spot(), before, 1)
            compare(view.currentIndex, 7)

            // Removing a song above both keeps the same songs in place.
            const above = catalog.slice()
            above[0] = {name: "Mix", files: lists[0].files.filter(file => file !== "s2.mp3")}
            const top = () => player.rows[view.indexAt(1, view.contentY + 1)].file
            const first = top()
            player.receive({lists: above})
            wait(300)
            compare(top(), first)
            compare(player.rows[view.currentIndex].file, "s6.mp3")

            // A song that jumps to the front must not take the view along.
            player.page = 0
            player.sortIndex = 2
            const played = {}
            songs.forEach((song, i) => played[song.file] = {last: 100 - i, plays: 1})
            player.receive({history: played})
            waitForRendering(view)
            view.positionViewAtIndex(20, ListView.Beginning)
            const files = player.rows.map(row => row.file)
            player.receive({history: Object.assign({}, played, {[files[20]]: {last: 500, plays: 1}})})
            wait(300)
            compare(player.rows[0].file, files[20])
            compare(top(), files[19])
        }

        function test_menus_fit_minimum_window() {
            host.width = 450
            host.height = 288
            open(2, 2)
            settle(menu)
            const targets = submenu("Move song to…")
            for (const popup of [menu, targets]) {
                const spot = popup.contentItem.mapToItem(host, 0, 0)
                verify(spot.x >= 0 && spot.x + popup.contentItem.width <= host.width)
                verify(spot.y >= 0 && spot.y + popup.contentItem.height <= host.height)
            }
        }
    }
}
