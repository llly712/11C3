import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

UiDialog {
    id: dialog
    title: "从音乐生成"
    modal: true
    width: 470
    property string file: ""
    property bool advanced: false
    property string image: ""
    property var imageColors: []
    property var imageSelection: []
    function refreshPalette() {
        imageColors = image ? studio.imagePalette(image, imageStyle.currentIndex === 1) : []
        imageSelection = imageColors.slice()
        if (imageColors.length)
            mode.currentIndex = 3
    }
    function toggleColor(color) {
        imageSelection = imageSelection.includes(color)
            ? imageSelection.filter(value => value !== color)
            : imageColors.filter(value => value === color || imageSelection.includes(value))
    }
    property string lyrics: ""
    onClosed: { if (studio.state.working) studio.cancelAudio() }
    ScrollView {
        id: scroll
        width: dialog.availableWidth
        implicitHeight: Math.min(form.implicitHeight, Math.max(240, dialog.parent.height - 92))
        contentWidth: availableWidth
        clip: true
        ColumnLayout {
        id: form
        width: scroll.availableWidth
        spacing: 8
        Rectangle {
            Layout.fillWidth: true
            Layout.preferredHeight: 75
            radius: 10
            color: studio.dark ? "#243345" : "#edf3f8"
            DropArea {
                anchors.fill: parent
                onDropped: drop => {
                    if (drop.hasUrls) dialog.file = studio.pickAudio(drop.urls[0].toString())
                }
            }
            UiButton {
                anchors.centerIn: parent
                width: Math.min(parent.width - 24, 360)
                text: dialog.file ? dialog.file.replace(/.*[\\/]/, "") : "拖入或选择 WAV、MP3、FLAC"
                onClicked: { let path = studio.pickAudio(""); if (path) dialog.file = path }
            }
        }
        RowLayout {
            Layout.fillWidth: true
            enabled: !studio.state.working
            UiButton {
                objectName: "pickPaletteImage"
                text: dialog.image ? "更换参考图" : "导入图片取色"
                symbol: "folder"
                onClicked: {
                    const path = studio.pickAsset("image")
                    if (path) {
                        dialog.image = path
                        dialog.refreshPalette()
                    }
                }
            }
            UiSelect {
                id: imageStyle
                objectName: "imagePaletteStyle"
                model: ["原图配色", "莫奈柔和"]
                enabled: !!dialog.image
                onActivated: dialog.refreshPalette()
            }
            UiButton {
                visible: !!dialog.image
                text: "移除"
                quiet: true
                onClicked: {
                    dialog.image = ""
                    dialog.refreshPalette()
                }
            }
        }
        ColumnLayout {
            visible: !!dialog.image
            Layout.fillWidth: true
            Label {
                Layout.fillWidth: true
                elide: Text.ElideMiddle
                text: dialog.imageColors.length
                    ? dialog.image.replace(/.*[\\/]/, "") + " · 点色块选择"
                    : "图片无法读取，或没有可提取的主色"
            }
            RowLayout {
                enabled: !studio.state.working
                Repeater {
                    model: dialog.imageColors
                    Swatch {
                        required property string modelData
                        Layout.preferredWidth: 36
                        Layout.preferredHeight: 36
                        swatch: modelData
                        current: dialog.imageSelection.includes(modelData) ? modelData : "transparent"
                        opacity: dialog.imageSelection.includes(modelData) ? 1 : .47
                        onSelected: dialog.toggleColor(modelData)
                    }
                }
            }
        }
        GridLayout {
            Layout.fillWidth: true
            columns: 2
            Label { text: "风格" }
            UiSelect { id: mode; enabled: !ai.checked && !dialog.imageSelection.length; model: ["节奏跟随", "情绪渐变", "频谱映射", "分段设计"] }
            Label { text: "主题色" }
            UiField { id: theme; placeholderText: "留空使用风格配色"; maximumLength: 7 }
            Label { text: "变化强度 " + Math.round(intensity.value) + "%" }
            UiSlider { id: intensity; Layout.fillWidth: true; from: 0; to: 100; value: 100; stepSize: 1 }
            Label { text: "生成格式" }
            UiSelect {
                id: protocol
                model: [{text:"普通 RGB CSV", key:"rgb"}, {text:"D8 空口帧 CSV", key:"d8"},
                        {text:"D9 空口帧 CSV", key:"d9"}]
                textRole: "text"; valueRole: "key"
            }
            Label { text: motor.enabled ? "鼓点震动 " + Math.round(motor.value) + "/15" : "D8 不支持震动" }
            UiSlider { id: motor; Layout.fillWidth: true; from: 0; to: 15; stepSize: 1; enabled: protocol.currentValue !== "d8" }
        }
        UiCheck {
            id: ai
            text: "使用大模型设计分段灯光"
            enabled: !studio.state.working
            onToggled: if (checked) mode.currentIndex = 3
        }
        Label {
            visible: ai.checked
            Layout.fillWidth: true; wrapMode: Text.WordWrap
            text: "仅发送段落特征、色板和已选歌词。接口、模型和 Key 在设置中配置。"
        }
        RowLayout {
            UiCheck { id: gentle; text: "减少闪烁"; checked: true }
            UiButton { text: "高级选项"; quiet: true; onClicked: dialog.advanced = !dialog.advanced }
        }
        GridLayout {
            visible: dialog.advanced
            columns: 2
            Label { text: "HEX 色板" }
            UiField { id: palette; placeholderText: "#66CCFF #FF9ABD" }
            Label { text: "参考素材" }
            RowLayout {
                UiButton { text: dialog.lyrics ? "已选歌词" : "导入 LRC"; onClicked: dialog.lyrics = studio.pickAsset("lrc") }
            }
            Label { text: "换色间隔（拍）" }
            UiSpin { id: beats; from: 1; to: 16; value: 4; editable: true }
            Label { text: "鼓点灵敏度（%）" }
            UiSpin { id: sensitivity; from: 25; to: 175; value: 100; editable: true }
            Label { text: "亮度范围（%）" }
            RowLayout {
                UiSpin { id: low; from: 0; to: high.value; editable: true }
                UiSpin { id: high; from: low.value; to: 100; value: 100; editable: true }
            }
            Label { text: "采样间隔（ms）" }
            UiSpin { id: step; from: 20; to: 2000; value: 100; stepSize: 10; editable: true }
            Label { text: "起始偏移（ms）" }
            UiSpin { id: offset; from: 0; to: 60000; editable: true }
            Label { text: "通道数" }
            UiSpin { id: tracks; from: 1; to: 10; value: 10; editable: true }
            UiCheck { id: fade; text: "色点渐变" }
            UiCheck { id: selection; text: "只替换所选区间"; enabled: studio.score.selection.length > 0 }
        }
        Label { text: studio.state.analysis; visible: text.length > 0 }
        ProgressBar {
            Layout.fillWidth: true
            visible: studio.state.working
            indeterminate: studio.state.progress < 0
            value: Math.max(0, studio.state.progress)
        }
        RowLayout {
            Layout.fillWidth: true
            Item { Layout.fillWidth: true }
            UiButton {
                text: studio.state.working ? "取消生成" : "关闭"
                onClicked: studio.state.working ? studio.cancelAudio() : dialog.close()
            }
            UiButton {
                text: "生成并预览"
                primary: true
                enabled: !studio.state.working && dialog.file.length > 0
                onClicked: studio.generate({file: dialog.file, mode: "ABCD"[mode.currentIndex], theme: theme.text,
                    intensity: intensity.value, gentle: gentle.checked, step: step.value, tracks: tracks.value,
                    beats: beats.value, low: low.value, high: high.value, offset: offset.value, sensitivity: sensitivity.value,
                    fade: fade.checked, palette: dialog.imageSelection.length ? dialog.imageSelection.join(" ") : palette.text,
                    lrc: dialog.lyrics,
                    selection: selection.checked, ai: ai.checked, format: protocol.currentValue,
                    motor: motor.enabled ? Math.round(motor.value) : 0})
            }
        }
    }
    }
    Connections {
        target: studio
        function onChanged() {
            if (dialog.visible && !studio.state.working && studio.state.analysis === "已生成")
                dialog.close()
        }
    }
}
