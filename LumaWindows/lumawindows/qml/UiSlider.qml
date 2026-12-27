import QtQuick
import QtQuick.Controls

Slider {
    id: control
    implicitHeight: 32
    leftPadding: 1
    rightPadding: 1
    background: Rectangle {
        x: control.leftPadding
        y: (control.height - height) / 2
        width: control.availableWidth
        height: 6
        radius: 3
        color: studio.dark ? "#334e65" : "#d4e4f0"
        opacity: control.enabled ? 1 : .5
        Rectangle {
            width: control.visualPosition * parent.width
            height: parent.height
            radius: parent.radius
            color: studio.dark ? "#88d6ff" : "#2994c7"
        }
    }
    handle: Rectangle {
        x: control.leftPadding + control.visualPosition * (control.availableWidth - width)
        y: (control.height - height) / 2
        width: 18
        height: width
        radius: width / 2
        color: studio.dark ? "#1b2939" : "#ffffff"
        border.width: control.visualFocus ? 2.5 : 1.5
        border.color: studio.dark ? "#98ddff" : "#1279a6"
        opacity: control.enabled ? 1 : .5
        scale: control.pressed && !studio.reduceMotion ? 1.18 : 1
        Behavior on scale { enabled: !studio.reduceMotion; NumberAnimation { duration: 130 } }
    }
}
