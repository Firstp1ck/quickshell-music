import QtQuick
import QtTest
import "../quickshell/music"

Item {
    width: 660
    height: 510
    Player {
        id: player
        anchors.fill: parent
        onCommand: (action, arg) => checks.commands.push([action, arg])
    }

    TestCase {
        id: checks
        name: "Tabs"
        when: windowShown
        property var commands: []
        readonly property var view: findChild(player, "tracks")
        readonly property var search: findChild(player, "search")

        function init() {
            const songs = Array.from({length: 30}, (_, i) => ({file: "s" + i, title: "Song " + i, id: String(i), duration: "180"}))
            player.receive({library: songs, queue: [], recent: [], history: {s2: {favorite: true}, s7: {favorite: true}, s9: {favorite: false}},
                            lists: [{name: "Long", files: songs.map(t => t.file)}, {name: "Short", files: ["s1", "s2"]},
                                    {name: "Other", files: ["s3"]}]})
            player.receive({state: "stop", current: {}, mode: "off", elapsed: 0, volume: 80})
            player.sortIndex = 4
            player.expanded = ""
            search.clear()
            commands = []
        }
        function clickRow(index) {
            waitForRendering(view)
            const item = view.itemAtIndex(index)
            mouseClick(item, 100, item.height / 2)
        }
        function headers() {
            return player.playlistRows.filter(row => row.header).map(row => row.name + (row.open ? "*" : ""))
        }

        function test_favorites_tab() {
            const tab = findChild(player, "tab-favorites")
            compare(tab.hint, "Favorites (2)")
            mouseClick(tab)
            compare(player.results.map(t => t.file), ["s2", "s7"])
            verify(search.visible)
            search.text = "song 7"
            compare(player.results.map(t => t.file), ["s7"])
            clickRow(0)
            compare(commands, [["start", "s7"]])
            keyClick(Qt.Key_F, Qt.ControlModifier)
            compare(player.page, 4)
            verify(search.activeFocus)
            search.clear()

            // Removing a star takes the song out of the list.
            player.receive({history: {s7: {favorite: true}}})
            compare(view.count, 1)
            mouseClick(findChild(player, "tab-library"))
            compare(view.count, 30)
        }

        function test_one_playlist_open() {
            mouseClick(findChild(player, "tab-playlists"))
            clickRow(0)
            compare(headers(), ["Long*", "Short", "Other"])
            view.positionViewAtEnd()
            clickRow(31)
            compare(headers(), ["Long", "Short*", "Other"])
            compare(player.playlistRows.length, 5)
            compare(view.currentIndex, 1)
            waitForRendering(view)
            verify(view.itemAtIndex(1).y + 1 >= view.contentY)
            clickRow(1)
            compare(headers(), ["Long", "Short", "Other"])
        }
    }
}
