import QtQuick
import QtTest
import "../quickshell/music"

Item {
    id: host
    width: 660
    height: 640
    Component { id: playerView; Player {} }
    SetupView {
        id: setup
        anchors.fill: parent
        onRequest: (action, settings) => checks.requests.push([action, settings])
        onCancel: checks.cancels++
    }
    TestCase {
        id: checks
        name: "Setup"
        when: windowShown
        property var requests: []
        property int cancels: 0
        function init() {
            host.width = 660
            host.height = 640
            requests = []
            cancels = 0
            findChild(setup, "setup-install").checked = true
            setup.receive({defaults: {music_directory: "/home/demo/Music", playlist_directory: "/home/demo/Music/Playlists",
                downloads_directory: "/home/demo/Downloads", mpd_mode: "managed", mpd_host: "127.0.0.1", mpd_port: 6601,
                downloads_enabled: false}, config_path: "/home/demo/.config/quickshell-music/config.toml",
                invalid: false, managed_available: true, message: "MPD is included. Choose your library to get started."})
            waitForRendering(setup)
        }
        function test_form_contract() {
            const finish = findChild(setup, "setup-finish")
            verify(finish.enabled)
            compare(findChild(setup, "setup-downloads").checked, false)
            mouseClick(finish)
            compare(requests.length, 1)
            compare(requests[0][0], "save")
            compare(requests[0][1].mpd_mode, "managed")
            compare(requests[0][1].mpd_port, 6601)
            compare(requests[0][1].install_app, true)
            compare(requests[0][1].downloads_enabled, false)
            verify(setup.busy)
            verify(!finish.enabled)
            setup.receive({error: "That port is already in use. Choose another port."})
            verify(!setup.busy && setup.failed)
            verify(finish.enabled)
            compare(findChild(setup, "setup-music").text, "/home/demo/Music")
        }
        function test_invalid_config_blocks_save() {
            setup.receive({error: "Invalid config"})
            setup.invalid = true
            verify(!findChild(setup, "setup-finish").enabled)
        }
        function test_matches_player_design() {
            // Only here: its Escape shortcut would compete with the one in setup.
            const player = createTemporaryObject(playerView, host, {visible: false})
            for (const name of ["surface", "primary", "ink", "muted", "warning", "hover", "selection", "line"])
                verify(Qt.colorEqual(setup[name], player[name]), name)
            for (const name of ["face", "unit", "body", "radius"])
                compare(setup[name], player[name], name)
            verify(Qt.colorEqual(setup.color, player.color))
            verify(Qt.colorEqual(setup.border.color, player.border.color))
        }
        function test_cancel() {
            const close = findChild(setup, "setup-cancel")
            mouseClick(close)
            compare(cancels, 1)
            keyClick(Qt.Key_Escape)
            compare(cancels, 2)
            setup.busy = true
            verify(!close.enabled)
            keyClick(Qt.Key_Escape)
            compare(cancels, 2)
        }
        function test_escape_closes_mpd_list_first() {
            const mode = findChild(setup, "setup-mode")
            mouseClick(mode)
            tryVerify(() => mode.popup.opened)
            keyClick(Qt.Key_Escape)
            tryVerify(() => !mode.popup.visible)
            compare(cancels, 0)
            keyClick(Qt.Key_Escape)
            compare(cancels, 1)
        }
        function test_choose_existing_mpd() {
            const mode = findChild(setup, "setup-mode")
            verify(!findChild(setup, "setup-host").enabled)
            mouseClick(mode)
            tryVerify(() => mode.popup.opened)
            keyClick(Qt.Key_Up)
            keyClick(Qt.Key_Return)
            tryVerify(() => !mode.popup.visible)
            compare(mode.currentIndex, 0)
            compare(findChild(setup, "setup-port").text, "6600")
            verify(findChild(setup, "setup-host").enabled)
            const install = findChild(setup, "setup-install")
            mouseClick(install, 10, install.height / 2)
            verify(!install.checked)
        }
        function test_layout() {
            const finish = findChild(setup, "setup-finish")
            const point = finish.mapToItem(host, 0, 0)
            verify(point.x >= 0 && point.x + finish.width <= host.width)
            verify(point.y >= 0 && point.y + finish.height <= host.height)
            host.width = 520
            host.height = 440
            waitForRendering(setup)
            const small = finish.mapToItem(host, 0, 0)
            verify(small.x >= 0 && small.x + finish.width <= host.width)
            verify(small.y >= 0 && small.y + finish.height <= host.height)
        }
    }
}
