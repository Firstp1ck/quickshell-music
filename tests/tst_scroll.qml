import QtQuick
import QtTest
import "../quickshell/music"

Item {
    width: 660
    height: 510
    Player {
        id: player
        anchors.fill: parent
        onCommand: (action, arg) => checks.fail("Unexpected player command: " + action)
    }

    TestCase {
        id: checks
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

        function test_pageKeys() {
            const view = findChild(player, "tracks")
            for (let page = 0; page < 3; page++) {
                player.page = page
                view.positionViewAtBeginning()
                view.currentIndex = 0
                view.forceActiveFocus()
                waitForRendering(view)
                keyClick(Qt.Key_D, Qt.ControlModifier)
                fuzzyCompare(view.contentY - view.originY, view.height, 1)
                compare(view.currentIndex, view.visibleRows)
                keyClick(Qt.Key_U, Qt.ControlModifier)
                verify(view.atYBeginning)
                compare(view.currentIndex, 0)
                keyClick(Qt.Key_U, Qt.ControlModifier)
                verify(view.atYBeginning)
                view.positionViewAtEnd()
                keyClick(Qt.Key_D, Qt.ControlModifier)
                verify(view.atYEnd)
            }
        }

        function test_pageFromSearch() {
            player.page = 0
            const view = findChild(player, "tracks")
            const search = findChild(player, "search")
            search.text = "Song"
            search.forceActiveFocus()
            waitForRendering(view)
            keyClick(Qt.Key_D, Qt.ControlModifier)
            fuzzyCompare(view.contentY - view.originY, view.height, 1)
            keyClick(Qt.Key_U, Qt.ControlModifier)
            verify(view.atYBeginning)
            compare(search.text, "Song")
            verify(search.activeFocus)
            search.clear()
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
