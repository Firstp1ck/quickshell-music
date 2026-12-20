import QtQuick
import QtTest
import "../quickshell/music"

Item {
    width: 660
    height: 510
    Player {
        id: player
        anchors.fill: parent
        onCommand: (action, arg) => {
            checks.compare(action, "volume")
            checks.levels.push(arg)
            checks.updateLevel(arg)
        }
    }
    TestCase {
        id: checks
        name: "MusicVolume"
        when: windowShown
        property var levels: []
        function updateLevel(level) {
            player.receive({state: "pause", elapsed: 0, volume: level})
        }
        function test_controls() {
            const volume = findChild(player, "volume")
            const mute = findChild(player, "mute")
            updateLevel(-1)
            verify(!volume.enabled && !mute.enabled)
            updateLevel(37)
            compare(volume.value, 37)
            compare(levels.length, 0)
            mouseClick(mute)
            compare(volume.value, 0)
            mouseClick(mute)
            compare(volume.value, 37)
            volume.forceActiveFocus()
            keyClick(Qt.Key_Right)
            tryVerify(() => levels.length === 3)
            compare(levels[2], 38)
            mouseClick(volume, volume.width / 2, volume.height / 2)
            tryVerify(() => levels.length === 4)
            fuzzyCompare(levels[3], 50, 1)
            updateLevel(85)
            compare(volume.value, 85)
            compare(levels.length, 4)
        }
    }
}
