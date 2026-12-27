import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

ApplicationWindow {
    id: win
    visible: true
    width: 1366
    height: 768
    minimumWidth: 900
    minimumHeight: 620
    title: "LumaWindows"
    readonly property color ink: studio.dark ? "#e8eff7" : "#1d2a39"
    readonly property color muted: studio.dark ? "#a6b6c8" : "#53697f"
    readonly property color surface: studio.dark ? "#17212d" : "#ffffff"
    readonly property color edge: studio.dark ? "#334458" : "#dae5ef"
    readonly property color accent: studio.dark ? "#66ccff" : "#087aa8"
    property int sidebarMode: -1
    readonly property bool collapsed: sidebarMode < 0 ? width < 1120 : sidebarMode === 1
    property int page: 0
    property bool activeRendering: visible && visibility !== Window.Minimized
    color: studio.dark ? "#101821" : "#f7f9fc"
    palette.text: ink
    palette.windowText: ink
    palette.base: surface
    palette.window: color
    palette.buttonText: ink
    palette.highlight: "#66ccff"
    palette.highlightedText: "#102b3b"
    palette.placeholderText: muted

    Shortcut { sequence: "Ctrl+Shift+T"; onActivated: debugPanel.visible ? debugPanel.close() : debugPanel.show() }
    Shortcut { sequence: "Ctrl+1"; onActivated: win.page = 0 }
    Shortcut { sequence: "Ctrl+2"; onActivated: win.page = 1 }
    Shortcut { sequence: "Ctrl+3"; onActivated: win.page = 2 }

    DebugWindow { id: debugPanel; objectName: "serialDebug"; palette: win.palette }

    RowLayout {
        anchors.fill: parent
        spacing: 0
        Rectangle {
            objectName: "appSidebar"
            Layout.fillHeight: true
            Layout.preferredWidth: win.collapsed ? 70 : 156
            color: studio.dark ? "#141f2a" : "#edf3f8"
            Behavior on Layout.preferredWidth {
                enabled: !studio.reduceMotion
                NumberAnimation { duration: 230; easing.type: Easing.OutCubic }
            }
            Rectangle {
                width: 1
                anchors { top: parent.top; bottom: parent.bottom; right: parent.right }
                color: win.edge
            }
            ColumnLayout {
                anchors { top: parent.top; left: parent.left; right: parent.right; margins: 12 }
                spacing: 9
                UiButton {
                    objectName: "sidebarToggle"
                    text: "LumaWindows"
                    symbol: "menu"
                    showLabel: !win.collapsed
                    alignStart: !win.collapsed
                    font.pixelSize: 12
                    leftPadding: 6
                    rightPadding: 6
                    quiet: true
                    Layout.fillWidth: true
                    Accessible.name: "切换侧栏"
                    onClicked: win.sidebarMode = win.collapsed ? 0 : 1
                }
                Item { Layout.preferredHeight: 3 }
                Repeater {
                    model: ["控制", "灯谱", "设置"]
                    UiButton {
                        required property int index
                        required property string modelData
                        Layout.fillWidth: true
                        Layout.preferredHeight: 44
                        objectName: ["navControls", "navScore", "navSettings"][index]
                        text: modelData
                        symbol: ["controls", "score", "settings"][index]
                        showLabel: !win.collapsed
                        alignStart: !win.collapsed
                        quiet: true
                        selected: win.page === index
                        Accessible.name: modelData
                        ToolTip.visible: win.collapsed && hovered
                        ToolTip.text: modelData
                        onClicked: win.page = index
                    }
                }
            }
        }
        ColumnLayout {
            Layout.fillWidth: true
            Layout.fillHeight: true
            Layout.margins: win.width < 1120 ? 18 : 27
            spacing: 12
            RowLayout {
                Layout.fillWidth: true
                ColumnLayout {
                    spacing: 3
                    Label {
                        text: win.page === 0 ? studio.state.name : win.page === 1 ? "灯谱" : "设置"
                        font.pixelSize: win.width < 1120 ? 22 : 24
                        font.weight: Font.DemiBold
                        color: win.ink
                    }
                    Label {
                        visible: win.page === 0
                        text: studio.state.status + (studio.state.rssi === undefined || studio.state.rssi === null ? "" : " · " + studio.state.rssi + " dBm")
                              + (studio.state.battery === undefined || studio.state.battery === null ? "" : " · 电量 " + studio.state.battery + "%")
                        color: win.muted
                        font.pixelSize: 13
                    }
                }
                Item { Layout.fillWidth: true }
                BusyIndicator {
                    Layout.preferredWidth: 30; Layout.preferredHeight: 30
                    running: win.activeRendering && !studio.state.connected &&
                             /连接蓝牙|GATT|订阅|验证荧光棒|首次同步|COM 口|挑战/.test(studio.state.status)
                    visible: running
                }
                UiButton {
                    text: studio.state.connected ? "切换设备" : "连接设备"
                    primary: !studio.state.connected
                    onClicked: { deviceDialog.open(); studio.scan() }
                }
                UiButton { symbol: "more"; Accessible.name: "设备菜单"; onClicked: deviceMenu.open()
                    Menu {
                        id: deviceMenu
                        MenuItem { text: "COM 口调试助手"; onTriggered: debugPanel.show() }
                        MenuItem { text: "断开"; enabled: studio.state.connected; onTriggered: studio.disconnect() }
                    }
                }
            }
            Item {
                Layout.fillWidth: true
                Layout.fillHeight: true
                ControlPage {
                    objectName: "controlPage"
                    anchors.fill: parent
                    visible: opacity > .001
                    enabled: win.page === 0
                    opacity: enabled ? 1 : 0
                    activeRendering: win.activeRendering
                    onConnectRequested: { deviceDialog.open(); studio.scan() }
                    Behavior on opacity { enabled: !studio.reduceMotion; NumberAnimation { duration: 230 } }
                }
                ScorePage {
                    objectName: "scorePage"
                    anchors.fill: parent
                    visible: opacity > .001
                    enabled: win.page === 1
                    opacity: enabled ? 1 : 0
                    activeRendering: win.activeRendering
                    globalPopupOpen: deviceDialog.visible || wifiDialog.visible || deviceMenu.visible
                    Behavior on opacity { enabled: !studio.reduceMotion; NumberAnimation { duration: 230 } }
                }
                SettingsPage {
                    objectName: "settingsPage"
                    anchors.fill: parent
                    visible: opacity > .001
                    enabled: win.page === 2
                    opacity: enabled ? 1 : 0
                    onConnectRequested: { deviceDialog.open(); studio.scan() }
                    Behavior on opacity { enabled: !studio.reduceMotion; NumberAnimation { duration: 230 } }
                }
            }
            Label {
                Layout.fillWidth: true
                Layout.preferredHeight: 17
                text: studio.state.message
                font.pixelSize: 12
                color: win.muted
                elide: Text.ElideRight
            }
        }
    }
    UiDialog {
        id: deviceDialog
        title: "连接 11C3"
        modal: true
        anchors.centerIn: parent
        width: Math.min(win.width - 80, 575)
        padding: 18
        ColumnLayout {
            width: parent.width
            spacing: 10
            RowLayout {
                Layout.fillWidth: true
                Label { text: studio.state.scan; color: win.muted; Layout.fillWidth: true }
                BusyIndicator {
                    running: win.activeRendering && (studio.state.scan === "正在搜索蓝牙" || studio.state.scan === "枚举端口")
                    visible: running
                    Layout.preferredWidth: 30
                    Layout.preferredHeight: 30
                }
                UiButton { text: "刷新"; onClicked: studio.scan() }
            }
            ListView {
                id: deviceList
                Layout.fillWidth: true
                Layout.preferredHeight: 238
                clip: true
                spacing: 4
                model: studio.deviceRows
                ScrollBar.vertical: ScrollBar {}
                delegate: ItemDelegate {
                    required property var modelData
                    required property int index
                    width: ListView.view.width
                    height: 42
                    text: modelData.name + " · " + modelData.kind + (modelData.detail ? " · " + modelData.detail : "")
                          + (modelData.selected ? "　上次" : "")
                    highlighted: ListView.isCurrentItem
                    onClicked: deviceList.currentIndex = index
                    onDoubleClicked: {
                        deviceList.currentIndex = index
                        if (modelData.role) attachDevice.clicked()
                    }
                }
            }
            Label {
                Layout.fillWidth: true
                wrapMode: Text.WordWrap
                visible: deviceList.currentIndex >= 0 && studio.deviceRows[deviceList.currentIndex].kind === "USB"
                text: "只打开你选定且已确认的 11C3 端口。驱动打开串口时可能改变 DTR/RTS 电平。"
                color: win.muted
            }
            RowLayout {
                Layout.fillWidth: true
                UiSelect {
                    id: roleChoice
                    visible: deviceList.currentIndex >= 0 && !studio.deviceRows[deviceList.currentIndex].role
                    model: ["荧光棒", "发射板"]
                }
                Item { Layout.fillWidth: true }
                UiButton { text: "Wi-Fi"; onClicked: { deviceDialog.close(); wifiDialog.open() } }
                UiButton { text: "取消"; onClicked: deviceDialog.close() }
                UiButton {
                    id: attachDevice
                    text: "连接"
                    primary: true
                    enabled: deviceList.currentIndex >= 0
                    onClicked: {
                        studio.connectDevice(deviceList.currentIndex, roleChoice.currentIndex === 0 ? "stick" : "transmitter")
                        deviceDialog.close()
                    }
                }
            }
        }
    }
    UiDialog {
        id: wifiDialog
        title: "连接发射板 Wi-Fi"
        modal: true
        anchors.centerIn: parent
        width: 400
        onClosed: wifiCode.clear()
        ColumnLayout {
            width: parent.width
            UiField { id: address; placeholderText: "发射板 IPv4 地址"; Layout.fillWidth: true }
            UiField { id: wifiCode; placeholderText: "连接码"; echoMode: TextInput.Password; Layout.fillWidth: true }
            RowLayout {
                Item { Layout.fillWidth: true }
                UiButton { text: "取消"; onClicked: wifiDialog.close() }
                UiButton {
                    primary: true
                    text: "连接"
                    enabled: address.text.length > 0 && wifiCode.length >= 12
                    onClicked: { studio.connectWifi(address.text, wifiCode.text); wifiDialog.close() }
                }
            }
        }
    }
}
