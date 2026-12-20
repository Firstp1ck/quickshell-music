import QtQuick
import QtTest
import "../quickshell/music"

Item {
    width: 660
    height: 510
    Player { id: player; anchors.fill: parent }

    TestCase {
        name: "PlayerScroll"
        when: windowShown

        function initTestCase() {
            const songs = Array.from({length: 342}, (_, i) => ({
                file: "track" + i, title: "Song " + i, id: String(i)
            }))
            player.receive({library: songs, queue: songs, lists: [{name: "Mix", files: songs.map(t => t.file)}]})
            player.receive({state: "stop", elapsed: 0})
            player.expanded = ["Mix"]
        }

        function test_wheel() {
            const view = findChild(player, "tracks")
            for (let page = 0; page < 3; page++) {
                player.page = page
                view.positionViewAtBeginning()
                waitForRendering(view)
                const row = view.itemAtIndex(0).height
                mouseWheel(view, 120, 80, 0, -60)
                fuzzyCompare(view.contentY - view.originY, row * 2, 1)
                mouseWheel(view, 120, 80, 0, -120)
                fuzzyCompare(view.contentY - view.originY, row * 6, 1)
                mouseWheel(view, 120, 80, 0, 240)
                verify(view.atYBeginning)
                view.positionViewAtEnd()
                mouseWheel(view, 120, 80, 0, -120)
                verify(view.atYEnd)
            }
        }
    }
}
