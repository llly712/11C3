import QtQuick
import QtQuick.Controls

Button {
    id: root
    property color swatch
    property color current
    signal selected(string color)
    width: 35; height: 35
    hoverEnabled: true
    Accessible.name: swatch.toString()
    background: Rectangle {
        radius: width / 2
        color: "transparent"
        border.width: root.visualFocus || root.current === root.swatch ? 2 : 0
        border.color: studio.dark ? "#66ccff" : "#087aa8"
        Rectangle {
            anchors.fill: parent
            anchors.margins: 4
            radius: width / 2
            color: root.swatch
            border.color: studio.dark ? "#456176" : "#d5e1eb"
            scale: root.down ? 0.88 : root.hovered ? 1.08 : 1
            Behavior on scale { enabled: !studio.reduceMotion; NumberAnimation { duration: 130 } }
        }
    }
    onClicked: selected(swatch.toString())
}
