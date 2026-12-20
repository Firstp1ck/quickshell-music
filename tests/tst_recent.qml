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
    }

    TestCase {
        id: checks
        name: "LastPlayed"
        when: windowShown
        property var commands: []

        function test_recent_tab() {
            const songs = [
                {file: "a.mp3", title: "Track A", artist: "Artist", album: "Album", duration: "180", id: "1"},
                {file: "b.mp3", title: "Track B", artist: "Artist", album: "Album", duration: "200", id: "2"}
            ]
            const recent = [
                {id: 3, file: "a.mp3", played_at: 300},
                {id: 2, file: "b.mp3", played_at: 200},
                {id: 1, file: "a.mp3", played_at: 100},
                {id: 0, file: "gone.mp3", played_at: 50}
            ]
            player.receive({library: songs, queue: [], lists: [], recent: recent, history: {"a.mp3": {plays: 2, last: 300, favorite: false}}})
            player.receive({state: "play", current: songs[0], next_id: "", mode: "off", shuffle: false, elapsed: 10, duration: 180, volume: 80})

            const tab = findChild(player, "tab-last-played")
            compare(tab.text, "Last played 4")
            mouseClick(tab)
            compare(player.page, 3)
            compare(player.recentRows.length, 4)
            compare(player.recentRows[0].title, "Track A")
            compare(player.recentRows[1].title, "Track B")
            compare(player.recentRows[2].title, "Track A")
            verify(player.recentRows[3].missing)

            // Activating a recent entry plays it; activating a missing entry does nothing.
            commands = []
            player.activate(player.recentRows[1], 1)
            compare(commands.length, 1)
            compare(commands[0][0], "start")
            compare(commands[0][1], "b.mp3")

            player.activate(player.recentRows[3], 3)
            compare(commands.length, 1)

            // Compact mode drops counts on tabs so all four fit cleanly.
            host.width = 450
            host.height = 288
            waitForRendering(player)
            compare(tab.text, "Last played")
            verify(tab.x + tab.width <= host.width)
        }
    }
}
