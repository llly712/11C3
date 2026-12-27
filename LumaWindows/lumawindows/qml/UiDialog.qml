import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

Dialog {
    id: sheet
    focus: true
    property bool acceptEnabled: true
    padding: 20
    spacing: 13
    implicitWidth: Math.max(350, contentWidth + leftPadding + rightPadding)
    background: Rectangle {
        radius: 20
        color: studio.dark ? "#1b2939" : "#ffffff"
        border.color: studio.dark ? "#3c536b" : "#cfdfed"
    }
    Overlay.modal: Rectangle { color: studio.dark ? "#a0091018" : "#681d3248" }
    header: Label {
        text: sheet.title
        padding: 20
        bottomPadding: 3
        font.pixelSize: 18
        font.weight: Font.DemiBold
        color: studio.dark ? "#edf5ff" : "#182d43"
    }
    footer: Item {
        visible: sheet.standardButtons !== Dialog.NoButton
        implicitHeight: visible ? 61 : 0
        Row {
            anchors { right: parent.right; bottom: parent.bottom; margins: 16 }
            spacing: 8
            UiButton {
                visible: !!(sheet.standardButtons & (Dialog.Cancel | Dialog.Close | Dialog.No))
                text: sheet.standardButtons & Dialog.Close ? "关闭" : "取消"
                onClicked: sheet.reject()
            }
            UiButton {
                visible: !!(sheet.standardButtons & (Dialog.Ok | Dialog.Save | Dialog.Yes))
                text: sheet.standardButtons & Dialog.Save ? "保存" : "确定"
                primary: true
                enabled: sheet.acceptEnabled
                onClicked: sheet.accept()
            }
        }
    }
    enter: Transition {
        NumberAnimation { property: "opacity"; from: 0; to: 1; duration: studio.reduceMotion ? 0 : 170 }
        NumberAnimation { property: "scale"; from: .97; to: 1; duration: studio.reduceMotion ? 0 : 190; easing.type: Easing.OutCubic }
    }
    exit: Transition {
        NumberAnimation { property: "opacity"; to: 0; duration: studio.reduceMotion ? 0 : 100 }
    }
}
