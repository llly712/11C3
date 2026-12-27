import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

Item {
    id: page
    readonly property color ink: studio.dark ? "#e8eff7" : "#1d2a39"
    readonly property color muted: studio.dark ? "#a5b9ce" : "#536d85"
    readonly property color surface: studio.dark ? "#1b2838" : "#ffffff"
    readonly property color edge: studio.dark ? "#2e4359" : "#dce8f2"
    readonly property color accent: studio.dark ? "#a5dcff" : "#14648a"
    readonly property bool stick: studio.state.connected && studio.state.role === "stick"
    readonly property bool board: studio.state.connected && studio.state.role === "transmitter"
    property bool advanced: false
    property string section: ""
    property bool reading: false
    readonly property bool detail: section !== ""
    signal connectRequested()
    readonly property var tabs: [{title:"", label:"外观", icon:"settings"}, {title:"信息", label:"设备信息", icon:"info"},
        {title:"灯光", label:"灯光", icon:"light"}, {title:"电池", label:"电池", icon:"battery"},
        {title:"无线", label:"无线", icon:"radio"}, {title:"近场", label:"近场", icon:"radio"},
        {title:"马达", label:"振动", icon:"motor"}]

    function read() {
        if (stick && section === "信息")
            studio.stickInformation("read")
        else if (stick && section.length) {
            reading = true
            studio.readSettings(section)
        }
    }
    function openSection(group) {
        detailView.contentItem.contentY = 0
        advanced = false
        reading = false
        section = group
        read()
    }
    onStickChanged: if (!stick && section !== "") openSection("")
    Connections {
        target: studio
        function onChanged() {
            if (page.reading && studio.state.settingRows.length)
                page.reading = false
        }
    }
    Timer {
        interval: 3500
        running: page.reading
        onTriggered: page.reading = false
    }
    Shortcut { sequence: "Alt+Left"; enabled: page.enabled && page.detail; onActivated: page.openSection("") }

    component Group: Rectangle {
        default property alias entries: groupContent.data
        Layout.fillWidth: true
        implicitHeight: groupContent.implicitHeight + 18
        color: page.surface
        border.color: page.edge
        radius: 18
        ColumnLayout {
            id: groupContent
            anchors { fill: parent; margins: 9 }
            spacing: 1
        }
    }
    component Heading: Label {
        Layout.fillWidth: true
        leftPadding: 4
        bottomPadding: 2
        color: page.accent
        font.pixelSize: 13
        font.weight: Font.DemiBold
    }
    component Separator: Rectangle {
        Layout.fillWidth: true
        Layout.leftMargin: 13
        Layout.rightMargin: 13
        implicitHeight: 1
        color: page.edge
    }
    component ValueRow: RowLayout {
        property string title
        property string value
        Layout.fillWidth: true
        implicitHeight: 48
        Label { Layout.fillWidth: true; leftPadding: 14; text: parent.title; color: page.ink; font.pixelSize: 14 }
        Label {
            Layout.maximumWidth: 410
            rightPadding: 15
            text: parent.value
            elide: Text.ElideRight
            color: page.muted
            font.pixelSize: 13
        }
    }
    Flow {
        id: sections
        anchors { top: parent.top; left: parent.left; right: parent.right }
        spacing: 6
        visible: page.stick
        Repeater {
            model: page.tabs
            UiButton {
                required property var modelData
                objectName: "settingsTab-" + modelData.title
                text: modelData.label
                symbol: modelData.icon
                selected: page.section === modelData.title
                quiet: true
                onClicked: page.openSection(modelData.title)
            }
        }
    }
    Item {
        anchors { top: sections.visible ? sections.bottom : parent.top; topMargin: sections.visible ? 9 : 0;
                  left: parent.left; right: parent.right; bottom: parent.bottom }
        clip: true
        ScrollView {
            id: overview
            objectName: "settingsOverview"
            width: parent.width; height: parent.height
            x: page.detail ? -38 : 0
            opacity: page.detail ? 0 : 1
            visible: opacity > .001
            enabled: !page.detail
            contentWidth: availableWidth
            Behavior on opacity { enabled: !studio.reduceMotion; NumberAnimation { duration: 200 } }
            Behavior on x { enabled: !studio.reduceMotion; NumberAnimation { duration: 245; easing.type: Easing.OutCubic } }
            ColumnLayout {
                x: Math.max(0, (overview.availableWidth - width) * .5)
                width: Math.min(overview.availableWidth - 5, 1000)
                spacing: 13
                Group {
                    SettingEntry {
                        Layout.fillWidth: true
                        objectName: "settingsDevice"
                        featured: true
                        symbol: "device"
                        title: studio.state.connected ? studio.state.name : "连接设备"
                        detail: studio.state.connected
                            ? (studio.state.kind === "simulation" ? "模拟设备" : "已连接") +
                              (studio.state.battery == null ? "" : "  ·  电量 " + studio.state.battery + "%")
                            : "选择荧光棒或发射板"
                        onClicked: page.connectRequested()
                    }
                }
                RowLayout {
                    Layout.fillWidth: true
                    spacing: 17
                    ColumnLayout {
                        Layout.fillWidth: true
                        Layout.fillHeight: true
                        Layout.preferredWidth: 590
                        spacing: 7
                        Heading { text: "设备设置" }
                        Group {
                            Repeater {
                                model: [{title:"信息", icon:"info", label:"设备信息", tip:"电量、电压和时钟"},
                                        {title:"灯光", icon:"light", label:"灯光", tip:"亮度和白平衡"},
                                        {title:"马达", icon:"motor", label:"振动", tip:"马达开关和强度"},
                                        {title:"电池", icon:"battery", label:"电池与省电", tip:"休眠及电源配置"},
                                        {title:"无线", icon:"radio", label:"无线", tip:"接收、场控与 BSSID"},
                                        {title:"近场", icon:"radio", label:"近场", tip:"互动、碰一碰与震动"}]
                                SettingEntry {
                                    required property var modelData
                                    objectName: "settingsEntry-" + modelData.title
                                    Layout.fillWidth: true
                                    visible: !page.board
                                    title: modelData.label
                                    detail: modelData.tip
                                    symbol: modelData.icon
                                    onClicked: page.stick ? page.openSection(modelData.title) : page.connectRequested()
                                }
                            }
                            SettingEntry { visible: page.board; Layout.fillWidth: true; title: "发射板网络"; symbol: "radio"; enabled: studio.state.kind !== "wifi"; onClicked: { netDialog.open(); studio.configureNetwork(-1, "", "", "") } }
                            SettingEntry { visible: page.board; Layout.fillWidth: true; title: "板载状态"; symbol: "info"; enabled: studio.state.kind !== "wifi"; onClicked: studio.boardCommand("STATUS") }
                            SettingEntry { visible: page.board; Layout.fillWidth: true; title: "板载节目"; symbol: "score"; enabled: studio.state.kind !== "wifi"; onClicked: studio.boardCommand("LIST") }
                            SettingEntry { visible: page.board; Layout.fillWidth: true; title: "读取发射板配置"; symbol: "controls"; enabled: studio.state.kind !== "wifi"; onClicked: studio.boardCommand("GETCFG") }
                            Label {
                                Layout.fillWidth: true; Layout.margins: 12
                                visible: page.board && studio.state.board.length > 0
                                text: studio.state.board; wrapMode: Text.Wrap; color: page.muted
                            }
                        }
                        Item { Layout.fillHeight: true }
                    }
                    ColumnLayout {
                        Layout.preferredWidth: 310
                        Layout.minimumWidth: 248
                        Layout.fillHeight: true
                        spacing: 7
                        Heading { text: "外观" }
                        SettingEntry {
                            Layout.fillWidth: true
                            title: "大模型配置"
                            symbol: "settings"
                            objectName: "modelSettingsEntry"
                            onClicked: modelDialog.open()
                        }
                        Group {
                            RowLayout {
                                Layout.fillWidth: true; Layout.margins: 9
                                UiIcon { name: "moon" }
                                Label { text: "主题"; Layout.fillWidth: true; color: page.ink }
                                UiSelect {
                                    objectName: "themeSelect"
                                    model: ["跟随系统", "浅色", "深色"]
                                    currentIndex: ["system", "light", "dark"].indexOf(studio.state.theme)
                                    onActivated: studio.appearance(["system", "light", "dark"][currentIndex], studio.state.motion)
                                }
                            }
                            Separator {}
                            RowLayout {
                                Layout.fillWidth: true; Layout.margins: 9
                                UiIcon { name: "motion" }
                                Label { text: "动画"; Layout.fillWidth: true; color: page.ink }
                                UiSelect {
                                    model: ["跟随系统", "开启", "减少动画"]
                                    currentIndex: ["system", "on", "off"].indexOf(studio.state.motion)
                                    onActivated: studio.appearance(studio.state.theme, ["system", "on", "off"][currentIndex])
                                }
                            }
                        }
                        Item { Layout.fillHeight: true }
                    }
                }
            }
        }
        ScrollView {
            id: detailView
            objectName: "settingsDetail"
            width: parent.width; height: parent.height
            x: page.detail ? 0 : 42
            opacity: page.detail ? 1 : 0
            visible: opacity > .001
            enabled: page.detail
            contentWidth: availableWidth
            Behavior on opacity { enabled: !studio.reduceMotion; NumberAnimation { duration: 200 } }
            Behavior on x { enabled: !studio.reduceMotion; NumberAnimation { duration: 245; easing.type: Easing.OutCubic } }
            ColumnLayout {
                x: Math.max(0, (detailView.availableWidth - width) * .5)
                width: Math.min(detailView.availableWidth - 5, 880)
                spacing: 10
                RowLayout {
                    Layout.fillWidth: true
                    Label {
                        text: ({信息:"设备信息", 马达:"振动", 电池:"电池与省电"})[page.section] || page.section
                        color: page.ink; font.pixelSize: 21; font.weight: Font.DemiBold
                    }
                    Item { Layout.fillWidth: true }
                    UiButton { symbol: "refresh"; text: "刷新"; quiet: true; onClicked: page.read() }
                }
                Group {
                    visible: page.section === "信息"
                    ValueRow { title: "名称"; value: studio.state.name }
                    Separator {}
                    ValueRow { title: "协议版本"; value: studio.state.version || "未上报" }
                    Separator {}
                    ValueRow { title: "电量"; value: studio.state.info.battery === undefined ? "未上报" : studio.state.info.battery + "%" }
                    Separator {}
                    ValueRow { title: "电压"; value: studio.state.info.voltage === undefined ? "未上报" : (studio.state.info.voltage / 1000).toFixed(3) + " V" }
                    Separator {}
                    ValueRow {
                        title: "充电状态"
                        value: ["放电 · 设备估算", "充电 · 设备估算", "已满 · 设备估算"][studio.state.info.charge] || "未上报"
                    }
                    Separator {}
                    ValueRow {
                        title: "设备时间"
                        value: studio.state.info.time === undefined ? "未上报" : studio.state.info.time
                            ? new Date(studio.state.info.time * 1000).toLocaleString(Qt.locale("zh_CN")) : "未设置"
                    }
                }
                RowLayout {
                    visible: page.section === "信息"
                    UiButton { text: "校时"; onClicked: studio.stickInformation("clock") }
                    UiButton { text: "查找荧光棒"; onClicked: findDialog.open() }
                    UiButton { text: "停止查找"; quiet: true; onClicked: studio.stickInformation("find-stop") }
                }
                Group {
                    visible: page.section === "无线"
                    SettingEntry {
                        Layout.fillWidth: true
                        title: "BSSID 扫描记录"; detail: "查看荧光棒最近保存的 Wi-Fi 接入点"
                        objectName: "bssidEntry"
                        symbol: "radio"
                        onClicked: { bssidDialog.open(); studio.stickWireless("bssid") }
                    }
                }
                Group {
                    visible: page.section === "近场"
                    SettingEntry {
                        Layout.fillWidth: true
                        title: "碰一碰记录"; detail: "查看本次蓝牙连接收到的记录"
                        symbol: "info"
                        visible: studio.state.kind === "ble" || studio.state.kind === "simulation"
                        onClicked: { bumpDialog.open(); studio.stickWireless("bumps") }
                    }
                    Label {
                        Layout.margins: 12
                        visible: studio.state.kind === "serial"
                        text: "USB 可读取近场设置并调整振动强度。切换到蓝牙可修改近场开关、颜色和信号参数。"
                        color: page.muted
                        wrapMode: Text.WordWrap
                        Layout.fillWidth: true
                    }
                }
                Group {
                    visible: page.section !== "" && page.section !== "信息"
                    RowLayout {
                        visible: page.section === "马达"
                        Layout.fillWidth: true; Layout.margins: 12
                        Label { Layout.fillWidth: true; text: "马达总开关"; color: page.ink }
                        UiToggle { checked: !!studio.state.motor; onClicked: studio.motor(checked) }
                    }
                    Label {
                        visible: studio.state.settingRows.length === 0
                        Layout.fillWidth: true; Layout.margins: 14
                        color: page.muted
                        text: page.reading ? "正在读取设备参数" : "设备未返回可调整的参数"
                    }
                    Repeater {
                        model: page.section !== "" && page.section !== "信息" ? studio.state.settingRows : []
                        delegate: ColumnLayout {
                            id: row
                            required property var modelData
                            Layout.fillWidth: true
                            readonly property bool pick: modelData.choices.length > 0
                            readonly property bool slide: !pick && modelData.kind === "numeric" && (
                                modelData.unit === "%" || modelData.key === 0x34 ||
                                [0x07, 0x2E, 0x2F, 0x30, 0x1F, 0x31].includes(modelData.key))
                            visible: page.advanced || page.section === "马达" || page.section === "近场" ||
                                [1, 0x0D, 0x0B, 0x34, 0x36, 0x37, 0x39, 0x33, 0x35, 0x38, 0x19, 7, 0x28].includes(modelData.key)
                            Separator {}
                            RowLayout {
                                Layout.fillWidth: true; Layout.margins: 12
                                ColumnLayout {
                                    Layout.fillWidth: true
                                    Label { Layout.fillWidth: true; text: row.modelData.title; color: page.ink; elide: Text.ElideRight }
                                    Label {
                                        visible: text !== ""
                                        text: row.modelData.key === 0x33 ? "控制待机时允许使用的最低级别" :
                                              row.slide ? Math.round(knob.value) + " " + row.modelData.unit : ""
                                        color: page.muted; font.pixelSize: 12
                                    }
                                }
                                UiToggle {
                                    visible: row.modelData.kind === "switch"
                                    checked: row.modelData.value === "1"
                                    enabled: row.modelData.writable
                                    onClicked: studio.saveSetting(row.modelData.key, checked ? "1" : "0", row.modelData.value)
                                }
                                UiField {
                                    id: draft
                                    Layout.preferredWidth: row.modelData.kind === "policy" ? 205 : 112
                                    visible: row.modelData.kind === "numeric" && !row.pick && !row.slide
                                    enabled: row.modelData.writable
                                    text: row.modelData.value
                                    onAccepted: if (text !== row.modelData.value) studio.saveSetting(row.modelData.key, text, row.modelData.value)
                                }
                                UiButton {
                                    text: "应用"
                                    visible: draft.visible && row.modelData.writable
                                    enabled: draft.text !== row.modelData.value
                                    onClicked: studio.saveSetting(row.modelData.key, draft.text, row.modelData.value)
                                }
                                UiSlider {
                                    id: knob
                                    visible: row.slide
                                    enabled: row.modelData.writable
                                    Layout.preferredWidth: Math.min(255, page.width * .28)
                                    from: row.modelData.minimum
                                    to: row.modelData.maximum
                                    stepSize: row.modelData.key === 0x34 ? 50 : 1
                                    value: Number(row.modelData.value)
                                    onPressedChanged: if (!pressed && Math.round(value).toString() !== row.modelData.value)
                                        studio.saveSetting(row.modelData.key, Math.round(value).toString(), row.modelData.value)
                                }
                                UiSelect {
                                    visible: row.pick
                                    enabled: row.modelData.writable
                                    model: row.modelData.choices
                                    textRole: "label"; valueRole: "value"
                                    currentIndex: model.findIndex(item => item.value === row.modelData.value)
                                    onActivated: studio.saveSetting(row.modelData.key, currentValue, row.modelData.value)
                                }
                                Rectangle {
                                    visible: row.modelData.kind === "color" && row.modelData.key !== 0x39
                                    Layout.preferredWidth: 26; Layout.preferredHeight: 26
                                    radius: 8; border.color: page.edge
                                    color: visible ? "#" + row.modelData.value : "transparent"
                                }
                                UiButton {
                                    visible: row.modelData.kind === "color"
                                    objectName: "settingColor-" + row.modelData.key
                                    text: row.modelData.key === 0x39 ? "校色预览" : "选色"
                                    enabled: row.modelData.writable
                                    onClicked: colorEditor.start(row.modelData)
                                }
                                UiButton {
                                    visible: row.modelData.kind === "policy"
                                    text: "调整休眠和容量"
                                    enabled: row.modelData.writable
                                    onClicked: {
                                        let parts = row.modelData.value.split("/").map(Number)
                                        sleepMinutes.value = parts[0]; capacity.value = parts[1]
                                        reserve.value = parts[2]; scanMinutes.value = parts[3]
                                        policyDialog.original = row.modelData.value
                                        policyDialog.open()
                                    }
                                }
                            }
                        }
                    }
                }
                UiButton {
                    text: page.advanced ? "收起高级参数" : "展开高级参数"
                    symbol: page.advanced ? "up" : "down"
                    quiet: true
                    visible: page.section !== "信息" || studio.state.kind === "serial"
                    onClicked: page.advanced = !page.advanced
                }
                RowLayout {
                    visible: page.advanced && studio.state.kind === "serial"
                    Repeater {
                        model: ["LUMA RGB?", "LUMA RF?", "LUMA PM?"]
                        UiButton { required property string modelData; text: modelData; onClicked: studio.diagnostic(modelData) }
                    }
                }
                Label {
                    Layout.fillWidth: true
                    visible: page.advanced && studio.state.board.length > 0
                    text: studio.state.board; wrapMode: Text.Wrap; color: page.muted
                }
            }
        }
    }
    ColorSettingDialog { id: colorEditor }
    UiDialog {
        id: policyDialog
        title: "休眠和电池"
        property string original: ""
        modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: studio.saveSetting(0x38, [sleepMinutes.value, capacity.value, reserve.value, scanMinutes.value].join(" / "), original)
        GridLayout {
            width: policyDialog.availableWidth
            columns: 2
            Label { text: "闲置多久休眠 · 分钟" }
            UiSpin { id: sleepMinutes; from: 0; to: 43200; stepSize: 30; editable: true }
            Label { text: "电池容量 · mAh" }
            UiSpin { id: capacity; from: 1; to: 10000; stepSize: 100; editable: true }
            Label { text: "保留容量 · mAh" }
            UiSpin { id: reserve; from: 0; to: capacity.value; stepSize: 10; editable: true }
            Label { text: "Wi-Fi 扫描间隔 · 分钟" }
            UiSpin { id: scanMinutes; from: 0; to: 1440; stepSize: 15; editable: true }
            Label { Layout.columnSpan: 2; text: "休眠或扫描时间设为 0 可关闭对应功能。" }
        }
    }
    UiDialog {
        id: modelDialog
        title: "大模型配置"
        width: 478
        modal: true; anchors.centerIn: parent
        onOpened: {
            const config = studio.modelSettings()
            apiUrl.text = config.url
            apiModel.text = config.model
            apiKey.clear()
            apiKey.placeholderText = config.hasKey ? "已保存，留空则保留" : "按服务商要求填写"
            clearKey.checked = false
        }
        onClosed: apiKey.clear()
        ColumnLayout {
            width: modelDialog.availableWidth
            Label { text: "OpenAI 兼容接口地址" }
            UiField { id: apiUrl; Layout.fillWidth: true; placeholderText: "https://服务商地址/v1" }
            Label { text: "模型名称" }
            UiField { id: apiModel; Layout.fillWidth: true; placeholderText: "输入服务商提供的模型 ID" }
            Label { text: "API Key" }
            UiField { id: apiKey; Layout.fillWidth: true; echoMode: TextInput.Password; enabled: !clearKey.checked }
            UiCheck { id: clearKey; text: "清除已保存的 API Key"; onToggled: if (checked) apiKey.clear() }
            Label {
                Layout.fillWidth: true; wrapMode: Text.WordWrap; color: page.muted
                text: "Key 由当前 Windows 用户加密保管。更改接口地址时，请为新地址重新填写 Key。"
            }
            RowLayout {
                Layout.alignment: Qt.AlignRight
                UiButton { text: "取消"; onClicked: modelDialog.close() }
                UiButton {
                    text: "保存"; primary: true
                    onClicked: if (studio.saveModelSettings(apiUrl.text, apiModel.text, apiKey.text, clearKey.checked))
                        modelDialog.close()
                }
            }
        }
    }
    UiDialog {
        id: bssidDialog
        title: "BSSID 扫描记录"
        width: 465
        modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Close
        readonly property var record: studio.state.bssid || ({})
        ColumnLayout {
            width: bssidDialog.availableWidth
            Label {
                text: bssidDialog.record.count ? "最近保存 " + bssidDialog.record.count + " 个接入点" : "暂无已保存的扫描记录"
                color: page.ink
            }
            Label {
                Layout.fillWidth: true; wrapMode: Text.WordWrap; color: page.muted
                text: studio.state.kind === "serial" || studio.state.kind === "simulation"
                    ? (bssidDialog.record.summaryOnly
                        ? "当前固件只通过 USB 返回摘要。可连接同一支荧光棒的蓝牙查看完整记录，或升级荧光棒固件。"
                        : "扫描完成后自动读取地址和信号强度。")
                    : "这里显示荧光棒离线保存的记录。蓝牙连接期间不会启动 Wi-Fi 扫描。"
            }
            Label {
                visible: !!bssidDialog.record.count
                text: bssidDialog.record.time ? new Date(bssidDialog.record.time * 1000).toLocaleString(Qt.locale("zh_CN")) : "扫描时未校时"
            }
            ValueRow {
                visible: !!(bssidDialog.record.rows || []).length
                title: "BSSID 地址"; value: "信号强度"
            }
            Repeater {
                model: bssidDialog.record.rows || []
                ValueRow { required property var modelData; title: modelData.address; value: modelData.rssi + " dBm" }
            }
            RowLayout {
                UiButton { text: "刷新记录"; symbol: "refresh"; onClicked: studio.stickWireless("bssid") }
                UiButton { visible: studio.state.kind === "serial" || studio.state.kind === "simulation"; text: "扫描一次"; onClicked: studio.stickWireless("scan") }
            }
            Label {
                visible: text.length > 0
                Layout.fillWidth: true; wrapMode: Text.WordWrap; color: page.muted
                text: /BSSID|扫描/.test(studio.state.message) ? studio.state.message : ""
            }
        }
    }
    UiDialog {
        id: bumpDialog
        title: "碰一碰记录"
        width: 420
        modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Close
        ColumnLayout {
            width: bumpDialog.availableWidth
            Label { visible: !(studio.state.bumps || []).length; text: "本次连接还没有收到碰一碰记录" }
            Repeater {
                model: (studio.state.bumps || []).slice(0, 8)
                ValueRow { required property var modelData; title: modelData.address; value: modelData.rssi + " dBm" }
            }
            RowLayout {
                UiButton { text: "刷新"; symbol: "refresh"; onClicked: studio.stickWireless("bumps") }
                UiButton { visible: studio.state.kind === "ble"; text: "搜索附近棒子"; onClicked: studio.stickWireless("near") }
            }
        }
    }
    UiDialog {
        id: findDialog
        title: "查找荧光棒"
        modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: studio.stickInformation("find")
        Label { text: "查找会让荧光棒闪烁并振动。"; color: page.muted }
    }
    UiDialog {
        id: netDialog
        title: "发射板网络配置"
        modal: true; anchors.centerIn: parent
        width: 420
        onClosed: { secret.clear(); code.clear() }
        ColumnLayout {
            width: parent.width
            Label { text: studio.state.network || "等待设备返回网络状态"; color: page.muted }
            UiSelect { id: mode; model: ["热点", "2.4 GHz 路由器"] }
            UiField { id: ssid; Layout.fillWidth: true; placeholderText: "SSID" }
            UiField { id: secret; Layout.fillWidth: true; placeholderText: "Wi-Fi 密码"; echoMode: TextInput.Password }
            UiField { id: code; Layout.fillWidth: true; placeholderText: "单独设置连接码"; echoMode: TextInput.Password }
            RowLayout {
                UiButton { text: "关闭 Wi-Fi 并清除配网"; onClicked: netOff.open() }
                Item { Layout.fillWidth: true }
                UiButton {
                    text: "保存"; primary: true
                    onClicked: {
                        studio.configureNetwork(mode.currentIndex + 1, ssid.text, secret.text, code.text)
                        secret.clear()
                        code.clear()
                    }
                }
            }
        }
    }
    UiDialog {
        id: netOff
        title: "确认清除配网"
        modal: true; anchors.centerIn: parent
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: studio.configureNetwork(0, "", "", "")
        Label { text: "关闭 Wi-Fi 后，设备将清除已保存的网络记录。"; color: page.muted }
    }
}
