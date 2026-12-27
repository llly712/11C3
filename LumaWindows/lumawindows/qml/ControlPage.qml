import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

Item {
    id: page
    property bool activeRendering: true
    readonly property bool board: studio.state.role === "transmitter"
    readonly property color ink: studio.dark ? "#e8eff7" : "#1d2a39"
    readonly property color muted: studio.dark ? "#a6b6c8" : "#53697f"
    readonly property color surface: studio.dark ? "#17212d" : "#ffffff"
    readonly property color edge: studio.dark ? "#334458" : "#dae5ef"
    readonly property string lightColor: studio.state.color
    readonly property int effect: !board && studio.state.on ? studio.state.effect || 0 : 0
    property real phase: 0
    readonly property real pulse: effect === 1 ? .2 + .8 * (.5 + .5 * Math.cos(phase * Math.PI * 2)) :
                                  effect === 4 ? .73 + .14 * Math.cos(phase * Math.PI * 2) : 1
    readonly property color animatedColor: mainPicker.interacting ? lightColor : effect === 2
        ? Qt.hsva(phase, .88, 1, 1) : effect === 3 ? cheerColor(phase) : lightColor
    property string pendingColor: "#66CCFF"
    property int pendingEffect: 0
    property int appliedTargetMode: 0
    property bool hadConnection: false
    signal connectRequested()

    function cheerColor(progress) {
        const palette = ["#ff0000", "#00ff00", "#1683ff", "#ffe34d"]
        const position = progress * palette.length
        const index = Math.floor(position) % palette.length
        const blend = Math.max(0, (position - Math.floor(position) - .64) / .36)
        const first = Qt.color(palette[index])
        const next = Qt.color(palette[(index + 1) % palette.length])
        return Qt.rgba(first.r + (next.r - first.r) * blend, first.g + (next.g - first.g) * blend,
                       first.b + (next.b - first.b) * blend, 1)
    }
    onEffectChanged: {
        phase = 0
        if (effectMotion.running)
            effectMotion.restart()
    }

    function choose(color, final) {
        if (final && !board && studio.state.connected && studio.state.effect === 2) {
            pendingColor = color
            studio.checkRainbow()
        } else {
            studio.chooseColor(color, final, false)
        }
    }
    Connections {
        target: studio
        function onChanged() {
            if (studio.state.connected) {
                page.hadConnection = true
            } else if (page.hadConnection) {
                page.hadConnection = false
                page.appliedTargetMode = 0
                targetMode.currentIndex = 0
                targetValue.clear()
                hold.value = 0
                motor.value = 0
                studio.setTarget(0, "", 0, 0)
            }
        }
        function onRainbowResult(nativeMode) {
            if (nativeMode)
                rainbowDialog.open()
            else
                studio.chooseColor(page.pendingColor, true, false)
        }
    }

    NumberAnimation {
        id: effectMotion
        target: page
        property: "phase"
        from: 0; to: 1
        duration: page.effect === 2 ? 2048 : page.effect === 3 ? 1000 : page.effect === 4 ? 850 : 2000
        running: page.visible && page.enabled && page.activeRendering && !studio.reduceMotion && page.effect > 0 && page.effect <= 4
        loops: Animation.Infinite
    }
    RowLayout {
        anchors.fill: parent
        spacing: page.width < 900 ? 14 : 23
        Rectangle {
            Layout.fillWidth: true
            Layout.fillHeight: true
            Layout.minimumWidth: 240
            radius: 19
            border.color: page.edge
            gradient: Gradient {
                GradientStop { position: 0; color: studio.dark ? "#142333" : "#edf7fe" }
                GradientStop { position: 1; color: studio.dark ? "#192d40" : "#deecf7" }
            }
            Label {
                anchors { top: parent.top; left: parent.left; margins: 20 }
                text: studio.state.kind === "simulation" && studio.state.connected ? "灯光预览 · 模拟设备" : "灯光预览"
                color: page.muted
            }
            DeviceModel {
                id: device
                objectName: "deviceModel"
                anchors.fill: parent
                anchors.margins: 18
                board: page.board
                connected: studio.state.connected
                on: studio.state.on
                brightness: studio.state.brightness / 100
                lampColor: page.animatedColor
                animateColor: !mainPicker.interacting && page.effect !== 2 && page.effect !== 3
                effectLevel: page.pulse
            }
            Label {
                anchors { left: parent.left; bottom: parent.bottom; margins: 19 }
                text: "拖动查看设备"; color: page.muted; font.pixelSize: 12
            }
        }
        Rectangle {
            Layout.preferredWidth: Math.min(page.width * .49, 507)
            Layout.minimumWidth: 352
            Layout.fillHeight: true
            radius: 19
            border.color: page.edge
            color: page.surface

            ScrollView {
                id: controls
                anchors.fill: parent
                anchors.margins: 19
                clip: true
                contentWidth: availableWidth
                ColumnLayout {
                    width: controls.availableWidth
                    spacing: page.height < 570 || page.board ? 7 : 10
                    RowLayout {
                        Layout.fillWidth: true
                        ColumnLayout {
                            spacing: 3
                            Label { text: "灯光"; color: page.ink; font.pixelSize: 22; font.weight: Font.DemiBold }
                            Label {
                                color: page.muted
                                text: !studio.state.connected ? "等待连接" :
                                      studio.state.remote ? "433 接管中" :
                                      studio.state.boardState === "playing" ? "板载节目正在播放" :
                                      (studio.state.on ? "已开启" : "待机") + " · " + page.effects[studio.state.effect]
                            }
                        }
                        Item { Layout.fillWidth: true }
                        Button {
                            id: power
                            objectName: "powerButton"
                            Accessible.name: studio.state.on ? "关闭灯光" : "开启灯光"
                            Layout.preferredWidth: 58
                            Layout.preferredHeight: 58
                            enabled: !studio.state.remote && studio.state.boardState !== "playing"
                            onClicked: {
                                if (!studio.state.connected) page.connectRequested()
                                else if (page.board && page.appliedTargetMode === 0 && !studio.state.on && studio.state.kind !== "simulation")
                                    allDialog.open()
                                else studio.operate("power", studio.state.on ? 0 : 1)
                            }
                            background: Rectangle {
                                radius: width / 2
                                color: studio.state.on ? "#66ccff" : studio.dark ? "#283846" : "#deebf5"
                                border { color: power.visualFocus ? "#087aa8" : "transparent"; width: 2 }
                                scale: power.down && !studio.reduceMotion ? .91 : 1
                                Behavior on color { enabled: !studio.reduceMotion; ColorAnimation { duration: 150 } }
                                Behavior on scale { enabled: !studio.reduceMotion; NumberAnimation { duration: 160; easing.type: Easing.OutBack } }
                            }
                            contentItem: Item {
                                UiIcon {
                                    anchors.centerIn: parent
                                    width: 27; height: 27
                                    name: "power"
                                    tint: studio.state.on ? "#12314a" : page.muted
                                }
                            }
                        }
                    }
                    UiButton { text: "恢复本地控制"; visible: !!studio.state.remote; onClicked: studio.releaseRF() }
                    UiButton {
                        text: "暂停板载节目"
                        visible: studio.state.boardState === "playing" && studio.state.kind !== "wifi"
                        onClicked: studio.boardCommand("PAUSE")
                    }
                    RowLayout {
                        visible: page.board
                        Layout.fillWidth: true
                        UiSelect {
                            id: targetMode
                            model: ["全员", "分区", "单棒"]
                            onActivated: targetValue.text = ""
                        }
                        UiField { id: targetValue; visible: targetMode.currentIndex > 0; Layout.fillWidth: true
                            placeholderText: targetMode.currentIndex === 2 ? "地址末四位" : "区号"
                            maximumLength: targetMode.currentIndex === 2 ? 4 : 5
                        }
                        UiButton {
                            text: "应用目标"
                            onClicked: page.applyTarget()
                        }
                        UiButton { text: "更多"; onClicked: targetDialog.open() }
                    }
                    Label { text: "灯效"; color: page.muted }
                    GridLayout {
                        id: presets
                        Layout.fillWidth: true
                        columns: page.board ? (width >= 410 ? 6 : 4) : 5
                        rowSpacing: 5
                        columnSpacing: 5
                        Repeater {
                            model: page.effects
                            UiButton {
                                required property int index
                                required property string modelData
                                Layout.fillWidth: true
                                Layout.preferredWidth: 1
                                Layout.minimumWidth: 45
                                Layout.preferredHeight: page.board ? 31 : 36
                                leftPadding: 5
                                rightPadding: 5
                                font.pixelSize: page.board ? 12 : 13
                                text: modelData
                                selected: studio.state.effect === index
                                onClicked: {
                                    if (selected && index > 0 && !page.board)
                                        sceneDialog.open()
                                    else if (page.board && index === 11 || !page.board && index === 4) {
                                        page.pendingEffect = index
                                        flashDialog.open()
                                    } else studio.operate("effect", index)
                                }
                            }
                        }
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        Label { text: "颜色"; color: page.ink; font.weight: Font.DemiBold; Layout.fillWidth: true }
                        UiButton { text: "更多颜色"; quiet: true; onClicked: { entry.text = page.lightColor; hexDialog.open() } }
                    }
                    ColorPicker {
                        id: mainPicker
                        objectName: "mainColorPicker"
                        Layout.fillWidth: true
                        Layout.preferredHeight: page.height < 570 || page.board ? 73 : 105
                        current: page.lightColor
                        onChosen: (color, final) => page.choose(color, final)
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        Label { text: "亮度"; color: page.ink; font.weight: Font.DemiBold; Layout.fillWidth: true }
                        Label { text: Math.round(bright.value) + "%"; color: page.muted }
                    }
                    Slider {
                        id: bright
                        Layout.fillWidth: true
                        implicitHeight: 29
                        from: 0; to: 100; stepSize: 1
                        value: studio.state.brightness
                        onPressedChanged: { if (!pressed && Math.round(value) !== studio.state.brightness) studio.operate("brightness", Math.round(value)) }
                        Keys.onReleased: event => {
                            if (event.key === Qt.Key_Left || event.key === Qt.Key_Right)
                                studio.operate("brightness", Math.round(value))
                        }
                        background: Rectangle {
                            x: bright.leftPadding; y: (bright.height - height) / 2
                            width: bright.availableWidth; height: 7; radius: 4; color: page.edge
                            Rectangle { width: bright.visualPosition * parent.width; height: parent.height; radius: parent.radius; color: "#66ccff" }
                        }
                        handle: Rectangle {
                            x: bright.leftPadding + bright.visualPosition * (bright.availableWidth - width)
                            y: (bright.height - height) / 2; width: 18; height: 18; radius: 9
                            border.color: "#087aa8"; border.width: 1.5; color: page.surface
                        }
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        Label { text: "常用颜色"; color: page.ink; font.weight: Font.DemiBold; Layout.fillWidth: true }
                        UiButton { text: (studio.state.favorites.indexOf(page.lightColor) >= 0 ? "取消收藏" : "收藏当前色"); symbol: "heart"; quiet: true
                            onClicked: { studio.favoriteColor(); pin.restart() }
                            SequentialAnimation on scale {
                                id: pin; running: false
                                NumberAnimation { to: studio.reduceMotion ? 1 : 1.12; duration: 75 }
                                NumberAnimation { to: 1; duration: 125 }
                            }
                        }
                    }
                    Flow {
                        Layout.fillWidth: true
                        Layout.preferredHeight: childrenRect.height
                        spacing: 9
                        Repeater {
                            model: ["#66CCFF", "#F09FC8", "#AE99EF", "#F3D987", "#82DDB8", "#FE8977", "#FFFFFF"]
                            delegate: Swatch {
                                required property string modelData
                                swatch: modelData
                                current: page.lightColor
                                onSelected: color => page.choose(color, true)
                            }
                        }
                    }
                    Label { text: (page.lightColor.toUpperCase() === "#66CCFF" ? "天依蓝　" : "") + page.lightColor.toUpperCase(); color: page.muted; font.pixelSize: 12 }
                    Flow {
                        Layout.fillWidth: true
                        Layout.preferredHeight: childrenRect.height
                        spacing: 6
                        Repeater {
                            model: Array.from(new Set(studio.state.favorites.concat(studio.state.recents)))
                                        .filter(color => ["#66CCFF", "#F09FC8", "#AE99EF", "#F3D987", "#82DDB8", "#FE8977", "#FFFFFF"].indexOf(color) < 0)
                                        .slice(0, 10)
                            delegate: Swatch {
                                required property string modelData
                                swatch: modelData; current: page.lightColor
                                width: 26; height: 26
                                onSelected: color => page.choose(color, true)
                            }
                        }
                    }
                }
            }
        }
    }
    readonly property var effects: board ? ["常亮", "呼吸", "双闪", "彩虹", "心跳", "慢闪", "快闪", "渐隐", "彩虹呼吸", "星闪", "SOS", "爆闪"] : ["常亮", "呼吸", "彩虹", "打歌", "爆闪"]
    function applyTarget() {
        studio.setTarget(targetMode.currentIndex, targetValue.text, hold.value, motor.value)
        if (!studio.state.targetInvalid)
            appliedTargetMode = targetMode.currentIndex
    }
    UiDialog {
        id: hexDialog; title: "更多颜色"; modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        acceptEnabled: /^#?[0-9a-fA-F]{6}$/.test(entry.text)
        onAccepted: page.choose(entry.text, true)
        width: 380
        ColumnLayout {
            width: hexDialog.availableWidth
            spacing: 12
            ColorPicker {
                Layout.fillWidth: true; Layout.preferredHeight: 105
                current: /^#?[0-9a-fA-F]{6}$/.test(entry.text) ? "#" + entry.text.replace(/^#/, "") : page.lightColor
                onChosen: (color, final) => entry.text = color
            }
            UiField { id: entry; Layout.fillWidth: true; placeholderText: "#66CCFF"; maximumLength: 7; onAccepted: if (hexDialog.acceptEnabled) hexDialog.accept() }
        }
    }
    UiDialog {
        id: targetDialog; title: "发射选项"; modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: page.applyTarget()
        GridLayout {
            columns: 2
            Label { text: "持续时间（ms）" }
            UiSpin { id: hold; from: 0; to: 65535; editable: true }
            Label { text: "振动强度（0 为关闭）" }
            UiSpin { id: motor; from: 0; to: 15; editable: true }
        }
    }
    UiDialog {
        id: sceneDialog; title: page.effects[studio.state.effect] + "色点"; modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Close
        ColumnLayout {
            UiSelect {
                model: studio.state.effect === 2 || studio.state.effect === 3 ? ["第一色", "第二色", "第三色", "第四色"] : ["第一色"]
                onActivated: studio.selectColorPoint(currentIndex)
            }
            ColorPicker {
                Layout.preferredWidth: 285
                Layout.preferredHeight: 90
                current: page.lightColor
                onChosen: (color, final) => page.choose(color, final)
            }
            Label { text: "色点保存后，灯效从头计算相位。"; color: page.muted }
        }
    }
    UiDialog {
        id: rainbowDialog; title: "转换为自定义彩虹"; modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: studio.chooseColor(page.pendingColor, true, true)
        Label { text: "保留周期和方向，用四色表替换原生色轮。"; color: page.muted }
    }
    UiDialog {
        id: allDialog; title: "确认全员发射"; modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: studio.operate("power", 1)
        Label { text: "开启后，范围内启用场控的荧光棒可能响应。"; color: page.muted }
    }
    UiDialog {
        id: flashDialog; title: "确认爆闪"; modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: studio.operate("effect", page.pendingEffect)
        Label { text: "此灯效会快速闪烁。"; color: page.muted }
    }
}
