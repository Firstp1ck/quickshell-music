import QtQuick
import QtTest
import "../quickshell/music"

Item {
    id: host
    width: 700
    height: 680
    SetupView {
        id: setup
        anchors.fill: parent
        onRequest: (action, settings) => checks.requests.push([action, settings])
    }
    TestCase {
        id: checks
        name: "Setup"
        when: windowShown
        property var requests: []
        function init() {
            host.width = 700
            host.height = 680
            requests = []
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
