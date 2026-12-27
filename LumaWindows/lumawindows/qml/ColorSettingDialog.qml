import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

UiDialog {
    id: editor
    width: 430
    modal: true
    anchors.centerIn: parent
    standardButtons: Dialog.Ok | Dialog.Cancel
    acceptEnabled: valid
    property int key: 0
    property string original: ""
    property bool white: key === 0x39
    readonly property bool valid: /^#?[0-9A-Fa-f]{6}$/.test(hex.text)
    readonly property color gain: valid ? "#" + hex.text.replace(/^#/, "") : "#" + (original || "FFFFFF")

    function start(row) {
        key = row.key
        title = row.title
        original = row.value
        hex.text = row.value
        open()
    }
    function calibrated(value) {
        let input = Qt.color(value)
        let r = Math.round(input.r * 255), g = Math.round(input.g * 255), b = Math.round(input.b * 255)
        if (gain.toString().toLowerCase() === "#a9ff47" && b &&
            Math.abs(5 * r - 2 * b) <= 8 && Math.abs(5 * g - 4 * b) <= 8) {
            r = Math.floor(b * 52 / 255); g = Math.floor(b * 140 / 255); b = Math.floor(b * 250 / 255)
        }
        return Qt.rgba(Math.floor(r * gain.r) / 255, Math.floor(g * gain.g) / 255, Math.floor(b * gain.b) / 255, 1)
    }
    onAccepted: {
        if (valid) studio.saveSetting(key, hex.text, original)
    }
    ColumnLayout {
        width: editor.availableWidth
        spacing: 10
        Label {
            Layout.fillWidth: true
            visible: editor.white
            text: "屏幕实时预览 · 确定后保存到荧光棒"
        }
        RowLayout {
            visible: editor.white
            Layout.fillWidth: true
            Repeater {
                model: [{text:"白光", hex:"#FFFFFF"}, {text:"天依蓝", hex:"#66CCFF"}, {text:"粉色", hex:"#FF80BF"}]
                ColumnLayout {
                    required property var modelData
                    Layout.fillWidth: true
                    Rectangle { Layout.fillWidth: true; Layout.preferredHeight: 44; radius: 10; color: editor.calibrated(modelData.hex) }
                    Label { text: modelData.text; Layout.alignment: Qt.AlignHCenter }
                }
            }
        }
        ColorPicker {
            Layout.fillWidth: true
            Layout.preferredHeight: 112
            current: editor.gain
            onChosen: (color, final) => hex.text = color.slice(1).toUpperCase()
        }
        RowLayout {
            Layout.fillWidth: true
            UiField { id: hex; objectName: "calibrationHex"; Layout.fillWidth: true; maximumLength: 7; placeholderText: "RRGGBB" }
            Rectangle { Layout.preferredWidth: 28; Layout.preferredHeight: 28; radius: 8; color: editor.gain; border.color: "#8095a8" }
        }
        RowLayout {
            visible: editor.white
            Layout.fillWidth: true
            Repeater {
                model: [{name:"标准白", hex:"A9FF47"}, {name:"粉青", hex:"C0FF47"}, {name:"旧版", hex:"BFFF45"}, {name:"关闭校正", hex:"FFFFFF"}]
                UiButton {
                    required property var modelData
                    text: modelData.name
                    selected: hex.text.replace(/^#/, "").toUpperCase() === modelData.hex
                    onClicked: hex.text = modelData.hex
                }
            }
        }
        ColumnLayout {
            visible: editor.white
            Layout.fillWidth: true
            Repeater {
                model: ["红", "绿", "蓝"]
                RowLayout {
                    required property int index
                    required property string modelData
                    Layout.fillWidth: true
                    Label { text: modelData }
                    UiSlider {
                        Layout.fillWidth: true
                        from: 0; to: 255; stepSize: 1
                        value: Math.round([editor.gain.r, editor.gain.g, editor.gain.b][index] * 255)
                        onMoved: {
                            let channels = [editor.gain.r, editor.gain.g, editor.gain.b].map(n => Math.round(n * 255))
                            channels[index] = Math.round(value)
                            hex.text = channels.map(n => n.toString(16).padStart(2, "0")).join("").toUpperCase()
                        }
                    }
                }
            }
        }
    }
}
