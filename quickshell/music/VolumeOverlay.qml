import QtQuick

Text {
    id: root
    readonly property color ink: "#cdd6f4"
    readonly property color outline: "#11111b"
    text: Math.max(0, level) + "%"
    font.family: "JetBrainsMono Nerd Font"
    font.bold: true
    font.pixelSize: 48
    color: ink
    style: Text.Outline
    styleColor: outline
    padding: 4
    horizontalAlignment: Text.AlignHCenter
    verticalAlignment: Text.AlignVCenter
    opacity: 0
    property int level: -1

    function updateLevel(value) {
        const previous = level
        level = value
        if (value < 0) {
            dismiss.stop()
            opacity = 0
        } else if (previous >= 0 && previous !== value) {
            dismiss.stop()
            opacity = 1
            dismiss.start()
        }
    }

    SequentialAnimation {
        id: dismiss
        PauseAnimation { duration: 2750 }
        NumberAnimation { target: root; property: "opacity"; to: 0; duration: 250 }
    }
}
