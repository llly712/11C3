import QtQuick
import QtQuick.Controls

Item {
    id: root
    property color current: "#66ccff"
    property real hx: current.hsvHue < 0 ? 0 : current.hsvHue
    property real sy: 1 - current.hsvSaturation
    readonly property bool interacting: pointer.pressed
    property color pointColor: Qt.hsva(hx, 1 - sy, 1, 1)
    signal chosen(string color, bool final)

    function pick(x, y, final) {
        hx = Math.max(0, Math.min(1, x / width))
        sy = Math.max(0, Math.min(1, y / height))
        chosen(pointColor.toString(), final)
    }
    onCurrentChanged: {
        if (!pointer.pressed) {
            hx = current.hsvHue < 0 ? hx : current.hsvHue
            sy = 1 - current.hsvSaturation
        }
    }
    Rectangle {
        anchors.fill: parent
        radius: 10
        gradient: Gradient {
            orientation: Gradient.Horizontal
            GradientStop { position: 0; color: "#ff0000" }
            GradientStop { position: 1/6; color: "#ffff00" }
            GradientStop { position: 2/6; color: "#00ff00" }
            GradientStop { position: 3/6; color: "#00ffff" }
            GradientStop { position: 4/6; color: "#0000ff" }
            GradientStop { position: 5/6; color: "#ff00ff" }
            GradientStop { position: 1; color: "#ff0000" }
        }
        Rectangle {
            anchors.fill: parent
            radius: parent.radius
            gradient: Gradient {
                GradientStop { position: 0; color: "#00ffffff" }
                GradientStop { position: 1; color: "#ffffff" }
            }
        }
    }
    Rectangle {
        width: 20; height: 20; radius: width / 2
        x: Math.max(1, Math.min(root.width - width - 1, root.width * root.hx - width / 2))
        y: Math.max(1, Math.min(root.height - height - 1, root.height * root.sy - height / 2))
        color: root.pointColor
        scale: pointer.pressed && !studio.reduceMotion ? 1.32 : 1
        border.color: "#ffffff"; border.width: 2.5
        Behavior on scale { enabled: !studio.reduceMotion; NumberAnimation { duration: 130; easing.type: Easing.OutBack } }
    }
    MouseArea {
        id: pointer
        anchors.fill: parent
        hoverEnabled: true
        cursorShape: Qt.CrossCursor
        onPressed: mouse => root.pick(mouse.x, mouse.y, false)
        onPositionChanged: mouse => { if (pressed) root.pick(mouse.x, mouse.y, false) }
        onReleased: mouse => root.pick(mouse.x, mouse.y, true)
        onCanceled: root.chosen(root.pointColor.toString(), true)
    }
}
