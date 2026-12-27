import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

ApplicationWindow {
    id: debug
    title: "COM 口调试助手"
    width: 870; height: 620
    minimumWidth: 680; minimumHeight: 480
    visible: false
    color: studio.dark ? "#17212d" : "#f7f9fc"
    property bool advanced: false
    property var ports: studio.deviceRows.filter(row => row.kind === "USB")
    property var presets: studio.state.role === "transmitter" ? ["STATUS", "LIST", "GETCFG", "NET?"] :
                           ["LUMA RGB?", "LUMA RF?", "LUMA PM?"]
    onVisibleChanged: {
        studio.debugVisible(visible)
        if (visible && !ports.length) studio.scan()
    }
    ColumnLayout {
        anchors.fill: parent
        anchors.margins: 14
        spacing: 8
        RowLayout {
            Layout.fillWidth: true
            UiSelect {
                id: port
                Layout.fillWidth: true
                model: debug.ports.map(row => row.detail + " · " + row.name)
            }
            UiButton { text: "刷新"; onClicked: studio.scan() }
            UiButton {
                text: "打开通用串口"
                primary: true
                enabled: port.currentIndex >= 0
                onClicked: openDialog.open()
            }
            UiButton { text: "关闭端口"; onClicked: studio.debugClose() }
            UiButton { text: "串口参数"; quiet: true; onClicked: debug.advanced = !debug.advanced }
        }
        Flow {
            Layout.fillWidth: true
            Layout.preferredHeight: childrenRect.height
            visible: debug.advanced
            spacing: 5
            UiSelect { id: baud; model: [9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600]; currentIndex: 4 }
            UiSelect { id: bits; model: [5, 6, 7, 8]; currentIndex: 3 }
            UiSelect { id: parity; model: ["N", "E", "O", "M", "S"] }
            UiSelect { id: stop; model: [1, 1.5, 2] }
            UiSelect { id: flow; model: ["无流控", "RTS/CTS", "XON/XOFF", "DSR/DTR"] }
            UiCheck { id: dtr; text: "DTR"; checked: true }
            UiCheck { id: rts; text: "RTS" }
        }
        RowLayout {
            Layout.fillWidth: true
            Label { Layout.fillWidth: true; text: studio.state.debugState || "可监听控制页已连接的 USB 设备"; elide: Text.ElideRight }
            UiButton {
                visible: studio.state.connected && studio.state.kind === "serial"
                text: studio.state.debugState === "独占调试" ? "退出独占" : "独占调试"
                onClicked: studio.state.debugState === "独占调试" ? studio.debugExclusive(false) : exclusiveDialog.open()
            }
        }
        RowLayout {
            Layout.fillWidth: true
            UiField { id: search; placeholderText: "搜索 / 过滤"; Layout.fillWidth: true }
            UiSelect { id: direction; model: ["全部", "TX", "RX"] }
            UiSelect { id: display; model: ["文本", "HEX"] }
            UiSelect { id: decode; model: ["UTF-8", "GBK", "ASCII"] }
            UiCheck { id: pause; text: "暂停滚动"; onToggled: studio.pauseLog(checked) }
            UiButton { text: "清屏"; onClicked: studio.clearLog() }
        }
        TextArea {
            id: details
            readOnly: true
            selectByMouse: true
            Layout.fillWidth: true
            Layout.preferredHeight: 35
            text: studio.state.board
            visible: text.length > 0
        }
        Rectangle {
            Layout.fillWidth: true
            Layout.fillHeight: true
            color: palette.base
            border.color: studio.dark ? "#334458" : "#dae5ef"
            radius: 8
            ScrollView {
                id: monitor
                anchors.fill: parent
                anchors.margins: 7
                clip: true
                TextArea {
                    id: output
                    readOnly: true
                    selectByMouse: true
                    font.family: "Consolas"
                    wrapMode: Text.WrapAnywhere
                    text: {
                        const field = display.currentIndex === 1 ? "hex" : ["text", "gbk", "ascii"][decode.currentIndex]
                        const needle = search.text.toLowerCase()
                        return studio.traffic.filter(row => (direction.currentIndex === 0 || row.direction === direction.currentText)
                            && row[field].toLowerCase().indexOf(needle) >= 0)
                            .map(row => row.time + "  " + row.direction + "  " + row.bytes + " B   " + row[field]).join("\n")
                    }
                    onTextChanged: { if (!pause.checked) cursorPosition = length }
                }
            }
        }
        RowLayout {
            Layout.fillWidth: true
            Label { Layout.fillWidth: true; text: studio.trafficSummary; elide: Text.ElideRight }
            UiButton { text: "复制"; onClicked: { output.selectAll(); output.copy(); output.deselect() } }
            UiButton { text: "导出日志"; onClicked: studio.exportLog(false) }
            UiButton { text: "导出 RX 二进制"; onClicked: studio.exportLog(true) }
        }
        Flow {
            Layout.fillWidth: true
            Layout.preferredHeight: childrenRect.height
            spacing: 5
            Repeater {
                model: debug.presets.concat(studio.state.debugFavorites)
                UiButton {
                    required property string modelData
                    text: modelData
                    onClicked: { sendText.text = modelData; eol.currentIndex = 1; sendMode.currentIndex = 0 }
                }
            }
            UiSelect { model: ["发送历史"].concat(studio.state.history); onActivated: if (currentIndex > 0) sendText.text = currentText }
        }
        TextArea {
            id: sendText
            Layout.fillWidth: true
            Layout.preferredHeight: 57
            placeholderText: "文本或 HEX 字节"
            selectByMouse: true
            background: Rectangle { color: debug.palette.base; radius: 7; border.color: studio.dark ? "#334458" : "#dae5ef" }
        }
        RowLayout {
            Layout.fillWidth: true
            UiSelect { id: sendMode; model: ["文本", "HEX"] }
            UiSelect { id: encoding; model: ["UTF-8", "GBK", "ASCII"]; enabled: sendMode.currentIndex === 0 }
            UiSelect { id: eol; model: ["无结尾", "LF", "CR", "CRLF"]; enabled: sendMode.currentIndex === 0 }
            UiButton { text: "收藏"; onClicked: studio.debugFavorite(sendText.text) }
            UiButton { text: "组帧预览"; onClicked: { studio.previewBytes(sendText.text, sendMode.currentIndex === 1, encoding.currentText.toLowerCase(), eol.currentIndex ? eol.currentText : ""); preview.open() } }
            Item { Layout.fillWidth: true }
            UiCheck { id: timed; text: "定时" }
            UiSpin { id: interval; visible: timed.checked; from: 50; to: 60000; value: 1000; editable: true }
            UiButton {
                text: "发送"
                primary: true
                enabled: sendText.length > 0
                onClicked: studio.debugSend(sendText.text, sendMode.currentIndex === 1, encoding.currentText.toLowerCase(),
                                            eol.currentIndex ? eol.currentText : "", timed.checked ? interval.value : 0)
            }
            UiButton { text: "停止"; enabled: timed.checked; onClicked: studio.debugStop() }
        }
        Label { Layout.fillWidth: true; text: studio.state.message; color: studio.dark ? "#a6b6c8" : "#53697f"; elide: Text.ElideRight }
    }
    UiDialog {
        id: openDialog; modal: true; anchors.centerIn: parent
        title: "打开已选择的串口"
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: studio.debugOpen(port.currentText.split(" · ")[0],
                                     {baudrate: +baud.currentText, bytesize: +bits.currentText,
                                      parity: parity.currentText, stopbits: +stop.currentText,
                                      rtscts: flow.currentIndex === 1, xonxoff: flow.currentIndex === 2,
                                      dsrdtr: flow.currentIndex === 3, dtr: dtr.checked, rts: rts.checked})
        Label { text: "串口驱动打开设备时可能改变 DTR/RTS 电平。" }
    }
    UiDialog {
        id: exclusiveDialog; modal: true; anchors.centerIn: parent
        title: "切换到独占串口调试"
        standardButtons: Dialog.Ok | Dialog.Cancel
        onAccepted: studio.debugExclusive(true)
        Label { text: "将暂停电脑灯谱和自动查询，退出后重新同步设备。" }
    }
    UiDialog {
        id: preview; modal: true; anchors.centerIn: parent
        title: "发送字节预览"
        standardButtons: Dialog.Close
        TextArea { width: 380; readOnly: true; selectByMouse: true; wrapMode: Text.WrapAnywhere; text: studio.state.issue }
    }
}
