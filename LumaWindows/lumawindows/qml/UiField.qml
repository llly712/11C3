import QtQuick
import QtQuick.Controls

TextField {
    id: field
    leftPadding: 12
    rightPadding: 12
    topPadding: 8
    bottomPadding: 8
    implicitHeight: 38
    selectByMouse: true
    color: studio.dark ? "#eaf2fc" : "#192e44"
    placeholderTextColor: studio.dark ? "#95a9be" : "#617b91"
    background: Rectangle {
        radius: 11
        color: studio.dark ? "#192635" : "#f4f8fc"
        border.width: field.activeFocus ? 2 : 1
        border.color: field.activeFocus ? (studio.dark ? "#92d7fc" : "#0879ac")
                                       : (studio.dark ? "#3a5066" : "#cfdfed")
        opacity: field.enabled ? 1 : .6
        Behavior on border.color { enabled: !studio.reduceMotion; ColorAnimation { duration: 140 } }
    }
}
