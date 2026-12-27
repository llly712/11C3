import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

Item {
    id: page
    property bool activeRendering: true
    property bool advanced: false
    property int selectedLibrary: 0
    property real aPoint: 0
    property real bPoint: 0
    property bool audioEnabled: true
    property bool sending: false
    property bool audition: false
    property bool armAudition: false
    property bool confirmedAll: false
    property bool globalPopupOpen: false
    readonly property bool validPlaybackShortcut: enabled && !editing && !globalPopupOpen &&
        !projectDialog.visible && !transformDialog.visible && !saveDialog.visible && !exportDialog.visible && !motorDialog.visible &&
        !liveDialog.visible && !deleteDialog.visible && !generator.visible && !scoreMenu.visible &&
        !library.expanded && !speed.expanded && !snapping.expanded && !previewDevice.expanded
    property bool editing: colorField.activeFocus || lengthField.contentItem.activeFocus ||
                           bpm.contentItem.activeFocus || offset.contentItem.activeFocus
    readonly property color ink: studio.dark ? "#e8eff7" : "#1d2a39"
    readonly property color muted: studio.dark ? "#a6b6c8" : "#53697f"
    readonly property color surface: studio.dark ? "#17212d" : "#ffffff"
    readonly property color edge: studio.dark ? "#334458" : "#dae5ef"
    property var selection: ({})
    property var nextCue: ({})
    property int selectionIndex: -1
    property int selectionTrack: -1
    readonly property string draftHex: /^#?[0-9a-fA-F]{6}$/.test(colorField.text.trim())
        ? "#" + colorField.text.trim().replace(/^#/, "").toUpperCase() : ""
    readonly property bool draftChanged: !!selection.color && draftHex.length > 0 &&
        (draftHex !== selection.color.toUpperCase() || fade.checked !== selection.fade ||
         cueBrightness.value !== selection.brightness)
    readonly property bool showingDraft: draftChanged && !sending && studio.playhead >= selection.at &&
        studio.playhead < selection.at + selection.length
    readonly property color previewColor: showingDraft ? draftAt() : (studio.state.preview || "#000000")
    readonly property bool previewLit: previewColor.r + previewColor.g + previewColor.b > .001 &&
                                      (studio.score.count > 0)

    function draftAt() {
        const interpolate = fade.checked && !!nextCue.color && selection.length > 0
        const amount = interpolate ? Math.min(1, Math.max(0, (studio.playhead - selection.at) / selection.length)) : 0
        const before = scaled(Qt.color(draftHex), cueBrightness.value / 100)
        const after = interpolate ? scaled(Qt.color(nextCue.color), nextCue.brightness / 100) : before
        return Qt.rgba(before.r + (after.r - before.r) * amount,
                       before.g + (after.g - before.g) * amount,
                       before.b + (after.b - before.b) * amount, 1)
    }
    function scaled(color, level) { return Qt.rgba(color.r * level, color.g * level, color.b * level, 1) }

    function refresh() {
        const changedSelection = selectionIndex !== studio.score.selected || selectionTrack !== studio.score.track
        selectionIndex = studio.score.selected
        selectionTrack = studio.score.track
        selection = studio.cue(studio.score.selected)
        nextCue = studio.cue(studio.score.selected + 1)
        if (changedSelection || !colorField.activeFocus)
            colorField.text = selection.color || "#66CCFF"
        if (changedSelection || !lengthField.contentItem.activeFocus)
            lengthField.value = Math.round(selection.length || 1000)
        fade.checked = !!selection.fade
        if (!cueBrightness.pressed)
            cueBrightness.value = selection.brightness === undefined ? 100 : selection.brightness
        if (page.enabled && !studio.state.playing)
            studio.seek(studio.playhead)
    }
    function start(live) {
        sending = live
        studio.previewAudio(audioEnabled)
        studio.play(speed.currentValue, loop.checked, live, playbackBrightness.value,
                    advanced && sectionLoop.checked ? Math.min(aPoint, bPoint) : 0,
                    advanced && sectionLoop.checked ? Math.max(aPoint, bPoint) : 0)
    }
    function toggle() {
        if (studio.state.playing) studio.stop(false)
        else requestOutput(studio.state.connected, false)
    }
    function requestOutput(live, preview) {
        if (live && studio.state.role === "transmitter" && studio.state.kind !== "simulation"
            && (studio.state.targetMode || 0) === 0 && !confirmedAll) {
            armAudition = preview
            liveDialog.open()
        } else if (preview) {
            audition = true
        } else start(live)
    }
    function save(copy) {
        nameEntry.text = studio.score.name
        saveDialog.copy = copy
        saveDialog.open()
    }
    function importing(file) {
        if (/\.(wav|mp3|flac)$/i.test(file)) {
            generator.file = studio.pickAudio(file)
            generator.open()
        } else studio.importPath(file)
    }
    Connections {
        target: studio
        function onTimelineChanged() { page.refresh() }
        function onChanged() {
            if (!studio.state.playing) page.sending = false
            if (!studio.state.connected) {
                page.audition = false
                page.confirmedAll = false
            }
        }
    }
    onEnabledChanged: {
        if (enabled) refresh()
        else audition = false
    }
    onAuditionChanged: {
        studio.setScorePreviewOutput(audition)
        if (audition) previewDebounce.start()
        else previewDebounce.stop()
    }
    onPreviewColorChanged: if (audition && !studio.state.playing) previewDebounce.start()
    Timer {
        id: previewDebounce
        interval: 85
        onTriggered: if (page.audition && page.enabled && !studio.state.playing && studio.score.count)
            studio.previewScoreOnDevice(page.previewColor.toString(), playbackBrightness.value)
    }
    Component.onCompleted: refresh()

    Shortcut { sequence: "Ctrl+S"; enabled: page.enabled; onActivated: page.save(false) }
    Shortcut { sequence: "Ctrl+Z"; enabled: page.enabled && !page.editing; onActivated: studio.undo(false) }
    Shortcut { sequence: "Ctrl+Y"; enabled: page.enabled && !page.editing; onActivated: studio.undo(true) }
    Shortcut { sequence: "Ctrl+C"; enabled: page.enabled && !page.editing; onActivated: studio.editAction("copy", studio.score.selected, 0) }
    Shortcut { sequence: "Ctrl+V"; enabled: page.enabled && !page.editing; onActivated: studio.editAction("paste", studio.score.selected, 0) }
    Shortcut { sequence: "Space"; enabled: page.validPlaybackShortcut; onActivated: page.toggle() }
    Shortcut { sequence: "S"; enabled: page.enabled && page.advanced && !page.editing; onActivated: studio.editAction("split", studio.score.selected, studio.playhead) }
    Shortcut { sequence: "Delete"; enabled: page.enabled && !page.editing; onActivated: studio.editAction("delete", studio.score.selected, 0) }

    DropArea {
        anchors.fill: parent
        onDropped: drop => {
            if (drop.hasUrls && drop.urls.length > 0) {
                page.importing(drop.urls[0].toString())
                drop.acceptProposedAction()
            }
        }
    }
    ColumnLayout {
        anchors.fill: parent
        spacing: 10
        Flow {
            Layout.fillWidth: true
            Layout.preferredHeight: childrenRect.height
            spacing: 6
            UiSelect {
                id: library
                width: Math.min(215, page.width * .25)
                model: studio.library
                onActivated: { page.selectedLibrary = currentIndex; studio.loadScore(currentIndex) }
            }
            UiButton { text: "新建"; symbol: "plus"; onClicked: studio.createScore() }
            UiButton { text: "导入"; symbol: "folder"; onClicked: studio.importPath("") }
            UiButton { text: "从音乐生成"; onClicked: generator.open() }
            UiButton { text: "保存"; onClicked: page.save(false) }
            UiButton { text: "导出 CSV"; symbol: "export"; onClicked: exportDialog.open() }
            UiButton { text: "进阶"; selected: page.advanced; onClicked: page.advanced = !page.advanced }
            UiButton { symbol: "more"; Accessible.name: "灯谱菜单"; onClicked: scoreMenu.open()
                Menu {
                    id: scoreMenu
                    MenuItem { text: "另存副本"; onTriggered: page.save(true) }
                    MenuItem { text: "删除所选本地灯谱"; enabled: page.selectedLibrary >= 6; onTriggered: deleteDialog.open() }
                }
            }
        }
        Rectangle {
            Layout.fillWidth: true
            Layout.preferredHeight: 66
            color: page.surface
            border.color: page.edge
            radius: 12
            RowLayout {
                anchors { fill: parent; margins: 12 }
                spacing: 12
                Rectangle { width: 40; height: 40; radius: 12; color: page.previewColor; border.color: page.edge
                }
                ColumnLayout {
                    Layout.fillWidth: true
                    Label { text: studio.score.name; color: page.ink; font.weight: Font.DemiBold }
                    Label {
                        text: (studio.playhead / 1000).toFixed(2) + " / " + (studio.score.duration / 1000).toFixed(2) + " 秒"
                        color: page.muted
                        font.pixelSize: 12
                    }
                }
                UiCheck { id: loop; text: "循环" }
                UiButton { text: "停止"; symbol: "stop"; onClicked: studio.stop(true) }
                UiButton {
                    id: play
                    text: studio.state.playing ? "暂停" : studio.state.connected ? "设备播放" : "预览播放"
                    symbol: studio.state.playing ? "pause" : "play"
                    primary: true
                    onClicked: page.toggle()
                }
                UiButton {
                    text: "仅屏幕播放"
                    visible: studio.state.connected
                    onClicked: studio.state.playing ? studio.stop(false) : page.start(false)
                }
            }
        }
        RowLayout {
            Layout.fillWidth: true
            visible: page.advanced
            spacing: 6
            UiSelect {
                id: speed
                model: [{text:"0.5×", rate:.5}, {text:"1×", rate:1}, {text:"1.5×",rate:1.5}, {text:"2×",rate:2}]
                textRole: "text"; valueRole: "rate"; currentIndex: 1
            }
            Label { text: "播放亮度"; color: page.muted }
            UiSpin {
                id: playbackBrightness
                from: 0; to: 100; value: 100; editable: true
                onValueModified: if (page.audition && !studio.state.playing) previewDebounce.start()
            }
            UiSelect {
                id: snapping
                model: ["自由", "10 ms", "100 ms", "节拍"]
            }
            UiCheck { id: sectionLoop; text: "A/B" }
            UiButton { text: "设 A"; onClicked: page.aPoint = studio.playhead }
            UiButton { text: "设 B"; onClicked: page.bPoint = studio.playhead }
            UiButton { text: "伴奏"; selected: page.audioEnabled; onClicked: page.audioEnabled = !page.audioEnabled }
            UiButton { text: "工程设置"; onClicked: projectDialog.open() }
            Item { Layout.fillWidth: true }
        }
        RowLayout {
            Layout.fillWidth: true
            Layout.fillHeight: true
            Layout.minimumHeight: 145
            spacing: 12
            Timeline {
                id: timeline
                objectName: "timeline"
                Layout.fillWidth: true
                Layout.fillHeight: true
                advanced: page.advanced
                running: page.activeRendering && page.visible
                draftIndex: page.draftChanged ? studio.score.selected : -1
                draftColor: page.draftHex || "#000000"
                snap: [0, 10, 100, 60000 / studio.score.bpm][snapping.currentIndex]
            }
            Rectangle {
                Layout.fillHeight: true
                Layout.preferredWidth: Math.min(330, Math.max(195, page.width * .29))
                border.color: page.edge
                radius: 16
                gradient: Gradient {
                    GradientStop { position: 0; color: studio.dark ? "#182a3e" : "#edf7ff" }
                    GradientStop { position: 1; color: studio.dark ? "#122031" : "#e4f1fb" }
                }
                ColumnLayout {
                    anchors.fill: parent; anchors.margins: 12
                    spacing: 5
                    RowLayout {
                        Layout.fillWidth: true
                        Label { Layout.fillWidth: true; text: "实时预览"; color: page.ink; font.weight: Font.DemiBold }
                        UiSelect {
                            id: previewDevice
                            implicitWidth: 108
                            model: ["荧光棒", "发射板"]
                        }
                    }
                    DeviceModel {
                        objectName: "scoreDevicePreview"
                        Layout.fillWidth: true
                        Layout.fillHeight: true
                        board: previewDevice.currentIndex === 1
                        connected: true
                        on: page.previewLit
                        running: page.activeRendering && page.visible
                        brightness: playbackBrightness.value / 100
                        lampColor: page.previewColor
                        animateColor: false
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        Label {
                            text: page.previewColor.toString().toUpperCase()
                            color: page.muted
                            font.family: "Consolas"
                        }
                        Item { Layout.fillWidth: true }
                        Label { text: page.showingDraft ? "未应用" : "通道 " + (studio.score.track + 1); color: page.muted }
                    }
                    UiButton {
                        objectName: "scoreAudition"
                        Layout.fillWidth: true
                        text: page.audition ? "设备预览已开启" : "发送实时预览"
                        symbol: "device"
                        selected: page.audition
                        enabled: studio.state.connected
                        onClicked: {
                            if (page.audition) page.audition = false
                            else page.requestOutput(true, true)
                        }
                    }
                }
            }
        }
        Flow {
            Layout.fillWidth: true
            Layout.preferredHeight: childrenRect.height
            spacing: 6
            UiSelect {
                visible: studio.score.tracks > 1
                model: Array.from({length:studio.score.tracks}, (_, index) => "通道 " + (index + 1))
                currentIndex: studio.score.track
                onActivated: studio.selectTrack(currentIndex)
            }
            UiButton { text: "插入"; symbol: "plus"; onClicked: studio.editAction("insert", studio.score.selected, 0) }
            UiButton { text: "复制片段"; enabled: studio.score.selected >= 0; onClicked: studio.editAction("duplicate", studio.score.selected, 0) }
            UiButton { text: "删除片段"; enabled: studio.score.selected >= 0; onClicked: studio.editAction("delete", studio.score.selected, 0) }
            UiButton { text: "撤销"; symbol: "undo"; enabled: studio.score.undo; onClicked: studio.undo(false) }
            UiButton { text: "重做"; symbol: "redo"; enabled: studio.score.redo; onClicked: studio.undo(true) }
            UiButton {
                visible: page.advanced
                text: "切分"
                onClicked: studio.editAction("split", studio.score.selected, studio.playhead)
            }
            UiButton {
                visible: page.advanced
                text: "合并"
                enabled: studio.score.selection.length > 1
                onClicked: studio.editAction("merge", studio.score.selected, 0)
            }
            UiButton { visible: page.advanced; text: "轨道与变换"; onClicked: transformDialog.open() }
        }
        Rectangle {
            visible: studio.score.selected >= 0
            Layout.fillWidth: true
            Layout.preferredHeight: page.advanced ? 82 : 105
            color: page.surface
            border.color: page.edge
            radius: 12
            RowLayout {
                anchors { fill: parent; margins: 12 }
                spacing: 10
                ColorPicker {
                    Layout.fillWidth: true
                    Layout.fillHeight: true
                    current: page.draftHex || page.selection.color || "#66CCFF"
                    onChosen: (color, final) => { colorField.text = color }
                }
                UiField {
                    id: colorField
                    objectName: "scoreColorInput"
                    Layout.preferredWidth: 100
                    maximumLength: 7
                    placeholderText: "#66CCFF"
                }
                UiSpin { id: lengthField; from: 1; to: 3600000; editable: true; stepSize: 100 }
                Label { text: "ms"; color: page.muted }
                ColumnLayout {
                    spacing: 0
                    Label { text: "片段亮度 " + Math.round(cueBrightness.value) + "%"; color: page.muted }
                    UiSlider {
                        id: cueBrightness
                        objectName: "cueBrightness"
                        Layout.preferredWidth: 108
                        from: 0; to: 100; value: 100; stepSize: 1
                    }
                }
                UiCheck { id: fade; text: "渐变到下一段" }
                UiButton {
                    objectName: "cueMotor"
                    text: page.selection.motor ? "振动 " + page.selection.motor : "振动"
                    symbol: "motor"
                    onClicked: motorDialog.open()
                }
                UiButton { text: "应用"; primary: true; onClicked: studio.editCue(colorField.text, lengthField.value, fade.checked, Math.round(cueBrightness.value)) }
            }
        }
    }
    UiDialog {
        id: motorDialog
        title: "片段振动"
        modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        onOpened: {
            strength.value = page.selection.motor || 0
            pattern.currentIndex = page.selection.motorHold ? 1 : 0
        }
        onAccepted: studio.editCueMotor(Math.round(strength.value), pattern.currentIndex === 1)
        ColumnLayout {
            width: motorDialog.availableWidth
            Label { text: strength.value > 0 ? "强度 " + strength.value + " / 15" : "关闭振动" }
            UiSlider { id: strength; objectName: "cueMotorStrength"; Layout.fillWidth: true; from: 0; to: 15; stepSize: 1 }
            UiSelect { id: pattern; enabled: strength.value > 0; model: ["抖一下（约 80 ms）", "持续到片段结束"] }
            Label {
                text: "通过 11C3 发射板发送 D9。支持给已选片段批量设置。"
                Layout.fillWidth: true
                wrapMode: Text.WordWrap
                color: page.muted
            }
        }
    }
    UiDialog {
        id: projectDialog
        title: "工程设置"
        modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        onOpened: { audioFile.text = studio.score.audio; offset.value = studio.score.offset; bpm.value = studio.score.bpm; firstBeat.value = studio.score.beatOffset; marker.clear() }
        onAccepted: studio.projectOptions(audioFile.text, offset.value, bpm.value, firstBeat.value, marker.text)
        GridLayout {
            columns: 2
            Label { text: "本地伴奏" }
            RowLayout {
                UiField { id: audioFile; Layout.preferredWidth: 240 }
                UiButton { text: "选择"; onClicked: { let file = studio.pickAudio(""); if (file) audioFile.text = file } }
            }
            Label { text: "伴奏偏移（ms）" }
            UiSpin { id: offset; from: -60000; to: 60000; editable: true }
            Label { text: "BPM" }
            UiSpin { id: bpm; from: 30; to: 400; editable: true }
            Label { text: "首拍位置（ms）" }
            UiSpin { id: firstBeat; from: 0; to: 600000; editable: true }
            Label { text: "当前位置的标记" }
            UiField { id: marker; placeholderText: "段落名称" }
        }
    }
    UiDialog {
        id: transformDialog
        title: "轨道与变换"
        modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Close
        GridLayout {
            columns: 2
            UiButton { text: timeline.solo < 0 ? "独奏当前通道" : "退出独奏"; onClicked: timeline.solo = timeline.solo < 0 ? studio.score.track : -1 }
            UiButton {
                text: timeline.locked.indexOf(studio.score.track) >= 0 ? "解锁当前通道" : "锁定当前通道"
                onClicked: {
                    let current = studio.score.track
                    timeline.locked = timeline.locked.indexOf(current) >= 0 ? timeline.locked.filter(v => v !== current) : timeline.locked.concat([current])
                }
            }
            UiSpin { id: factor; from: 10; to: 400; value: 100; editable: true }
            UiButton { text: "按百分比伸缩"; onClicked: studio.editAction("scale", 0, factor.value / 100) }
            UiSpin { id: shift; from: -60000; to: 60000; editable: true }
            UiButton { text: "整体偏移（ms）"; onClicked: studio.editAction("offset", 0, shift.value) }
            UiSpin { id: copyTrack; from: 1; to: studio.score.tracks; editable: true }
            UiButton { text: "复制所选颜色到通道"; onClicked: studio.editAction("copyTrack", 0, copyTrack.value - 1) }
        }
    }
    UiDialog {
        id: saveDialog
        property bool copy: false
        title: copy ? "另存副本" : "保存灯谱"
        modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Save | Dialog.Cancel
        onOpened: {
            const keys = ["rgb", "47", "42", "original", "d8", "d9"]
            format.currentIndex = Math.max(0, keys.indexOf(studio.score.exportFormat))
        }
        UiField { id: nameEntry; width: 260; maximumLength: 90; onAccepted: saveDialog.accept() }
        onAccepted: studio.saveScore(nameEntry.text, copy)
    }
    UiDialog {
        id: exportDialog
        title: "导出 CSV"
        modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Save | Dialog.Cancel
        onAccepted: studio.exportScore(format.currentValue)
        ColumnLayout {
            UiSelect {
                id: format
                model: [{text:"普通 RGB 时间序列", key:"rgb"}, {text:"十通道 47 列", key:"47"},
                        {text:"十通道 42 列", key:"42"}, {text:"沿用原十通道列", key:"original"},
                        {text:"D8 空口帧 CSV", key:"d8"}, {text:"D9 空口帧 CSV", key:"d9"}]
                textRole: "text"; valueRole: "key"
            }
            Label {
                Layout.preferredWidth: 390
                wrapMode: Text.WordWrap
                text: { let name = studio.score.name; return studio.exportWarnings(format.currentValue) }
                color: page.muted
            }
        }
    }
    UiDialog {
        id: liveDialog; title: "确认全员灯光"; modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: {
            page.confirmedAll = true
            if (page.armAudition) page.audition = true
            else page.start(true)
        }
        Label {
            width: 380
            wrapMode: Text.WordWrap
            text: "将灯谱发往当前设备及已设置的目标。设备拥堵时跳过过期帧，实时发送仅使用颜色。停止后保留设备最后收到的灯光。"
            color: page.muted
        }
    }
    UiDialog {
        id: deleteDialog; title: "删除本地灯谱"; modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: studio.deleteScore(page.selectedLibrary)
        Label { text: "删除选中的本地灯谱文件？"; color: page.muted }
    }
    GenerateDialog { id: generator; objectName: "audioGenerator"; anchors.centerIn: parent }
}
