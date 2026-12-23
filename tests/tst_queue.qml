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
        name: "QueueUpcoming"
        when: windowShown
        property var commands: []
        readonly property var songs: [
            {file: "t1.mp3", title: "Track 1", id: "10", duration: "180"},
            {file: "t2.mp3", title: "Track 2", id: "20", duration: "180"},
            {file: "t3.mp3", title: "Track 3", id: "30", duration: "180"},
            {file: "t4.mp3", title: "Track 4", id: "40", duration: "180"},
            {file: "t5.mp3", title: "Track 5", id: "50", duration: "180"}
        ]

        function ids() {
            return player.upcomingQueue.map(t => t.id)
        }

        function test_upcoming_modes() {
            player.page = 1
            player.receive({library: songs, queue: songs, lists: []})

            // Stopped: show full queue.
            player.receive({state: "stop", current: {}, next_id: "", mode: "off", shuffle: false, elapsed: 0, volume: 80})
            compare(ids(), ["10", "20", "30", "40", "50"])
            compare(findChild(player, "tab-queue").hint, "Queue (5)")

            // Playing track 3 of 5 (repeat off): current at top, already-played hidden.
            player.receive({state: "play", current: songs[2], next_id: "40", mode: "off", shuffle: false, elapsed: 12, duration: 180, volume: 80})
            compare(ids(), ["30", "40", "50"])
            compare(findChild(player, "tab-queue").hint, "Queue (3)")

            // Advancing to track 4 hides track 3 and puts track 4 at the top.
            player.receive({state: "play", current: songs[3], next_id: "50", mode: "off", shuffle: false, elapsed: 0, duration: 180, volume: 80})
            compare(ids(), ["40", "50"])

            // Last track with repeat off shows only the current track.
            player.receive({state: "play", current: songs[4], next_id: "", mode: "off", shuffle: false, elapsed: 5, duration: 180, volume: 80})
            compare(ids(), ["50"])

            // Repeat all wraps upcoming tracks after the current track.
            player.receive({state: "play", current: songs[2], next_id: "40", mode: "repeat", shuffle: false, elapsed: 5, duration: 180, volume: 80})
            compare(ids(), ["30", "40", "50", "10", "20"])

            // Repeat one keeps current at top followed by remaining tracks.
            player.receive({state: "play", current: songs[2], next_id: "30", mode: "one", shuffle: false, elapsed: 5, duration: 180, volume: 80})
            compare(ids(), ["30", "40", "50"])

            // Shuffle keeps current at row 0 and MPD's next_id at row 1.
            player.receive({state: "play", current: songs[3], next_id: "20", mode: "off", shuffle: true, elapsed: 5, duration: 180, volume: 80})
            compare(ids(), ["40", "20", "10", "30", "50"])

            // Activating row 1 (track 2) sends its real MPD song id.
            commands = []
            player.activate(player.upcomingQueue[1], 1)
            compare(commands.length, 1)
            compare(commands[0][0], "playid")
            compare(commands[0][1], "20")
        }
    }
}
