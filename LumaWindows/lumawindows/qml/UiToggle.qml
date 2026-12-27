import QtQuick
import QtQuick.Controls

Switch {
    id: toggle
    hoverEnabled: true
    indicator: Rectangle {
        implicitWidth: 43
        implicitHeight: 25
        x: toggle.leftPadding
        y: (toggle.height - height) / 2
        radius: height / 2
        color: toggle.checked ? (studio.dark ? "#9bd8fa" : "#1277a5") :
                                (studio.dark ? "#314457" : "#e1eaf3")
        border.color: toggle.visualFocus ? "#66ccff" : (studio.dark ? "#49637d" : "#aac0d1")
        border.width: toggle.visualFocus ? 2 : 1
        opacity: toggle.enabled ? 1 : .55
        Rectangle {
            width: 17; height: 17; radius: width / 2
            y: 4
            x: 4 + toggle.visualPosition * (parent.width - width - 8)
            color: toggle.checked && studio.dark ? "#11344a" : "#ffffff"
            Behavior on x {
                enabled: !studio.reduceMotion && !toggle.pressed
                NumberAnimation { duration: 175; easing.type: Easing.OutCubic }
            }
        }
        Behavior on color { enabled: !studio.reduceMotion; ColorAnimation { duration: 150 } }
    }
}
