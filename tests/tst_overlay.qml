import QtQuick
import QtTest
import "../quickshell/music"

Item {
    width: 320
    height: 160

    VolumeOverlay {
        id: overlay
        anchors.centerIn: parent
    }

    TestCase {
        name: "VolumeOverlay"
        when: windowShown

        function test_changes() {
            overlay.updateLevel(35)
            compare(overlay.opacity, 0)
            overlay.updateLevel(35)
            compare(overlay.opacity, 0)
            overlay.updateLevel(40)
            compare(overlay.opacity, 1)
            tryVerify(() => overlay.opacity < 1 && overlay.opacity > 0, 3000)
            overlay.updateLevel(0)
            compare(overlay.opacity, 1)
            compare(overlay.text, "0%")
            wait(2500)
            compare(overlay.opacity, 1)
            overlay.updateLevel(0)
            tryCompare(overlay, "opacity", 0, 800)
            overlay.updateLevel(100)
            compare(overlay.text, "100%")
            compare(overlay.opacity, 1)
            overlay.updateLevel(-1)
            compare(overlay.opacity, 0)
            overlay.updateLevel(60)
            compare(overlay.opacity, 0)
        }
    }
}
