import QtQuick
import QtQuick.Controls

ComboBox {
    id: select
    readonly property bool expanded: popup.visible
    leftPadding: 13
    rightPadding: 37
    topPadding: 8
    bottomPadding: 8
    implicitWidth: Math.max(120, 51 + implicitContentWidth)
    implicitHeight: 38
    hoverEnabled: true

    contentItem: Text {
        text: select.displayText
        font: select.font
        color: studio.dark ? "#eaf2fc" : "#192e44"
        verticalAlignment: Text.AlignVCenter
        elide: Text.ElideRight
    }
    indicator: UiIcon {
        name: "down"
        width: 18; height: 18
        x: select.width - width - 10
        y: (select.height - height) / 2
        rotation: select.popup.visible ? 180 : 0
        Behavior on rotation { enabled: !studio.reduceMotion; NumberAnimation { duration: 160; easing.type: Easing.OutCubic } }
    }
    background: Rectangle {
        radius: 11
        color: select.hovered || select.popup.visible ? (studio.dark ? "#26384b" : "#e8f2fa")
                                                      : (studio.dark ? "#192635" : "#f4f8fc")
        border.width: select.visualFocus || select.popup.visible ? 2 : 1
        border.color: select.visualFocus || select.popup.visible ? (studio.dark ? "#92d7fc" : "#0879ac")
                                                                  : (studio.dark ? "#3a5066" : "#cfdfed")
        opacity: select.enabled ? 1 : .6
        Behavior on color { enabled: !studio.reduceMotion; ColorAnimation { duration: 140 } }
    }
    delegate: ItemDelegate {
        id: option
        required property int index
        required property var model
        width: ListView.view ? ListView.view.width : select.width
        height: 36
        text: select.textRole ? model[select.textRole] : model.modelData
        font: select.font
        highlighted: select.highlightedIndex === index
        contentItem: Text {
            text: option.text
            font: option.font
            color: studio.dark ? "#eaf2fc" : "#192e44"
            leftPadding: 10
            verticalAlignment: Text.AlignVCenter
            elide: Text.ElideRight
        }
        background: Rectangle {
            radius: 8
            color: option.highlighted ? (studio.dark ? "#304962" : "#dcedfa") : "transparent"
        }
    }
    popup: Popup {
        y: select.height + 5
        width: select.width
        height: Math.min(contentItem.implicitHeight + padding * 2, 245)
        padding: 4
        enter: Transition {
            NumberAnimation { property: "opacity"; from: 0; to: 1; duration: studio.reduceMotion ? 0 : 145 }
        }
        contentItem: ListView {
            implicitHeight: contentHeight
            clip: true
            model: select.popup.visible ? select.delegateModel : null
            currentIndex: select.highlightedIndex
            ScrollIndicator.vertical: ScrollIndicator {}
        }
        background: Rectangle {
            radius: 12
            color: studio.dark ? "#203044" : "#ffffff"
            border.color: studio.dark ? "#3a5066" : "#cfdfed"
        }
    }
}
