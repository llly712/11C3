import QtQuick
import QtQuick.Controls

SpinBox {
    id: spin
    implicitWidth: 124
    implicitHeight: 38
    rightPadding: 31
    leftPadding: 11
    contentItem: TextInput {
        text: spin.displayText
        font: spin.font
        color: studio.dark ? "#eaf2fc" : "#192e44"
        selectionColor: "#8fd6ff"
        selectedTextColor: "#152d40"
        horizontalAlignment: Qt.AlignLeft
        verticalAlignment: Qt.AlignVCenter
        readOnly: !spin.editable
        validator: spin.validator
        inputMethodHints: spin.inputMethodHints
    }
    background: Rectangle {
        radius: 11
        color: studio.dark ? "#192635" : "#f4f8fc"
        border.width: spin.activeFocus ? 2 : 1
        border.color: spin.activeFocus ? (studio.dark ? "#92d7fc" : "#0879ac")
                                       : (studio.dark ? "#3a5066" : "#cfdfed")
    }
    up.indicator: Rectangle {
        x: parent.width - 28; y: 2
        width: 26; height: (parent.height - 4) / 2
        radius: 6
        color: spin.up.pressed ? (studio.dark ? "#304962" : "#dcedfa") : "transparent"
        UiIcon { name: "up"; width: 15; height: 15; anchors.centerIn: parent }
    }
    down.indicator: Rectangle {
        x: parent.width - 28; y: parent.height / 2
        width: 26; height: (parent.height - 4) / 2
        radius: 6
        color: spin.down.pressed ? (studio.dark ? "#304962" : "#dcedfa") : "transparent"
        UiIcon { name: "down"; width: 15; height: 15; anchors.centerIn: parent }
    }
}
