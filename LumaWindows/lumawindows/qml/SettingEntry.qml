import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

Button {
    id: entry
    property string title: ""
    property string detail: ""
    property string symbol: ""
    property bool featured: false
    text: title
    implicitHeight: featured ? 74 : 59
    leftPadding: 15
    rightPadding: 13
    hoverEnabled: true
    contentItem: RowLayout {
        spacing: 13
        Rectangle {
            Layout.preferredWidth: entry.featured ? 43 : 36
            Layout.preferredHeight: width
            radius: entry.featured ? 14 : 11
            color: entry.featured ? (studio.dark ? "#274f68" : "#d2ecfc")
                                  : (studio.dark ? "#2b3d53" : "#e8f1fa")
            UiIcon {
                anchors.centerIn: parent
                name: entry.symbol
                tint: studio.dark ? "#a8dcff" : "#15688e"
            }
        }
        ColumnLayout {
            Layout.fillWidth: true
            spacing: 2
            Label {
                Layout.fillWidth: true
                text: entry.title
                elide: Text.ElideRight
                color: studio.dark ? "#ebf2fb" : "#172d43"
                font.pixelSize: entry.featured ? 16 : 14
                font.weight: entry.featured ? Font.DemiBold : Font.Medium
            }
            Label {
                Layout.fillWidth: true
                visible: text.length > 0
                text: entry.detail
                elide: Text.ElideRight
                color: studio.dark ? "#a1b8cd" : "#526c82"
                font.pixelSize: 12
            }
        }
        UiIcon { name: "right"; Layout.preferredWidth: 17; Layout.preferredHeight: 17 }
    }
    background: Rectangle {
        radius: 14
        color: entry.hovered || entry.down || entry.visualFocus ? (studio.dark ? "#293e54" : "#e3f0fa") :
              entry.featured ? (studio.dark ? "#233950" : "#eaf5fe") : "transparent"
        border.width: entry.visualFocus ? 2 : 0
        border.color: "#66ccff"
        Behavior on color { enabled: !studio.reduceMotion; ColorAnimation { duration: 145 } }
    }
}
