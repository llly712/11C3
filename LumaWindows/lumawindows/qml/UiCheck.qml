import QtQuick
import QtQuick.Controls

CheckBox {
    id: box
    leftPadding: 1
    spacing: 7
    implicitHeight: 34
    indicator: Rectangle {
        implicitWidth: 19
        implicitHeight: 19
        x: box.leftPadding
        y: (box.height - height) / 2
        radius: 6
        color: box.checked ? (studio.dark ? "#9bd8fa" : "#1277a5") :
                             (studio.dark ? "#192635" : "#f4f8fc")
        border.color: box.checked || box.visualFocus ? "#66ccff" : (studio.dark ? "#4f6983" : "#a6c0d5")
        border.width: box.visualFocus ? 2 : 1
        UiIcon {
            anchors.centerIn: parent
            width: 13; height: 13
            name: "check"
            tint: studio.dark ? "#102d40" : "#ffffff"
            opacity: box.checked ? 1 : 0
            Behavior on opacity { enabled: !studio.reduceMotion; NumberAnimation { duration: 135 } }
        }
        Behavior on color { enabled: !studio.reduceMotion; ColorAnimation { duration: 135 } }
    }
}
