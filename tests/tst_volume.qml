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
            if (checks.autoConfirm) checks.updateLevel(arg)
        }
    }
    TestCase {
        id: checks
        name: "MusicVolume"
        when: windowShown
        property var levels: []
        property bool autoConfirm: true
        function updateLevel(level) {
            player.receive({state: "pause", elapsed: 0, volume: level})
        }
        function test_controls() {
            const volume = findChild(player, "volume")
            const mute = findChild(player, "mute")
            const control = findChild(player, "volumeControl")
            updateLevel(-1)
            verify(!volume.enabled && !mute.enabled)
            updateLevel(37)
            compare(volume.value, 37)
            compare(levels.length, 0)
            // Mute and unmute update immediately without waiting for a timer.
            mouseClick(mute)
            compare(volume.value, 0)
            compare(levels.length, 1)
            compare(levels[0], 0)
            mouseClick(mute)
            compare(volume.value, 37)
            compare(levels.length, 2)
            compare(levels[1], 37)
            // Keyboard fine adjustment and track click.
            volume.forceActiveFocus()
            keyClick(Qt.Key_Right)
            tryVerify(() => levels.length === 3)
            compare(levels[2], 38)
            mouseClick(volume, volume.width / 2, volume.height / 2)
            tryVerify(() => levels.length === 4)
            fuzzyCompare(levels[3], 50, 1)
            // Wheel scrolling over the volume area steps by 5% per Hyprland notch (±60).
            wait(30)
            updateLevel(50)
            const beforeWheel = levels.length
            mouseWheel(control, control.width / 2, control.height / 2, 0, -60)
            compare(volume.value, 45)
            compare(levels.length, beforeWheel + 1)
            compare(levels[beforeWheel], 45)
            wait(30)
            mouseWheel(control, control.width / 2, control.height / 2, 0, 60)
            compare(volume.value, 50)
            compare(levels.length, beforeWheel + 2)
            compare(levels[beforeWheel + 1], 50)
            // Stale MPD status echoes must not snap the slider backwards.
            wait(30)
            autoConfirm = false
            mouseWheel(control, control.width / 2, control.height / 2, 0, 60)
            compare(volume.value, 55)
            updateLevel(50)
            compare(volume.value, 55)
            updateLevel(55)
            updateLevel(85)
            compare(volume.value, 85)
            autoConfirm = true
            // Clamping at 100 and reversing immediately without dead-zone carry.
            wait(30)
            updateLevel(98)
            mouseWheel(control, control.width / 2, control.height / 2, 0, 60)
            compare(volume.value, 100)
            wait(30)
            mouseWheel(control, control.width / 2, control.height / 2, 0, 60)
            compare(volume.value, 100)
            wait(30)
            mouseWheel(control, control.width / 2, control.height / 2, 0, -60)
            compare(volume.value, 95)
        }
    }
}
