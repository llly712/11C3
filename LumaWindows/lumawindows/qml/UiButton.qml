import QtQuick
import QtQuick.Controls

Button {
    id: button
    property bool primary: false
    property bool selected: false
    property bool quiet: false
    property string symbol: ""
    property bool showLabel: true
    property bool alignStart: false
    readonly property color foreground: !enabled ? (studio.dark ? "#7b899a" : "#7f8b97") :
        primary ? "#102b3b" : selected ? (studio.dark ? "#bfe7ff" : "#105f87") :
        studio.dark ? "#eef3f8" : "#23374a"
    leftPadding: 13
    rightPadding: 13
    topPadding: 7
    bottomPadding: 7
    implicitHeight: 36
    hoverEnabled: true
    contentItem: Item {
        implicitWidth: (glyph.visible ? 19 : 0) + (caption.visible ? caption.implicitWidth : 0)
                       + (glyph.visible && caption.visible ? 8 : 0)
        implicitHeight: Math.max(19, caption.implicitHeight)
        Item {
            height: parent.height
            width: Math.min(parent.width, parent.implicitWidth)
            x: button.alignStart ? 0 : (parent.width - width) / 2
            UiIcon {
                id: glyph
                name: button.symbol
                tint: button.foreground
                width: 19; height: 19
                anchors.verticalCenter: parent.verticalCenter
                visible: name.length > 0
            }
            Text {
                id: caption
                visible: button.showLabel && button.text.length > 0
                text: button.text
                anchors.verticalCenter: parent.verticalCenter
                x: glyph.visible ? 27 : 0
                width: Math.max(0, parent.width - x)
                horizontalAlignment: Text.AlignLeft
                font.family: button.font.family
                font.pixelSize: button.font.pixelSize
                font.weight: button.primary || button.selected ? Font.DemiBold : Font.Normal
                color: button.foreground
                elide: Text.ElideRight
            }
        }
    }
    background: Rectangle {
        radius: 11
        color: button.primary ? (button.down ? "#44b1e8" : "#66ccff") :
               button.selected ? (studio.dark ? "#284458" : "#d5ebf9") :
               button.hovered || button.down ? (studio.dark ? "#304357" : "#e0ecf5") :
               button.quiet ? "transparent" : studio.dark ? "#263442" : "#edf3f8"
        border.width: button.visualFocus ? 2 : 0
        border.color: studio.dark ? "#66ccff" : "#0079aa"
        opacity: button.enabled ? 1 : .64
        scale: button.down && !studio.reduceMotion ? .973 : 1
        Behavior on scale { enabled: !studio.reduceMotion; NumberAnimation { duration: 125 } }
        Behavior on color { enabled: !studio.reduceMotion; ColorAnimation { duration: 120 } }
    }
}
