import QtQuick
import QtQuick.Controls

Rectangle {
    id: root
    property bool advanced: false
    property bool running: true
    property real zoom: 1
    property real offset: 0
    property real snap: 0
    property int solo: -1
    property var locked: []
    property real selectionA: -1
    property real selectionB: -1
    property int activeTrack: studio.score.track
    property int dragIndex: -1
    property int overIndex: -1
    property real dragX: 0
    property real dragLength: 0
    property var rows: []
    property var waveform: []
    property real visibleMs: Math.max(1000, studio.score.duration * 1.08) / zoom
    property color ink: studio.dark ? "#dbeafa" : "#223e54"
    property color muted: studio.dark ? "#a6b6c8" : "#53697f"
    property color edge: studio.dark ? "#334458" : "#dae5ef"
    property real pad: advanced ? 38 : 12
    property real tableWidth: Math.max(1, width - pad - 12)
    property real trackTop: advanced && waveform.length ? 68 : 28
    property int tracks: advanced && solo < 0 ? studio.score.tracks : 1
    property real trackHeight: Math.max(14, Math.min(42, (height - trackTop - 15) / tracks))
    property real shownPosition: studio.playhead
    property int draftIndex: -1
    property color draftColor: "#ffffff"
    radius: 13
    color: studio.dark ? "#17212d" : "#f2f7fb"
    border.color: edge
    clip: true

    function xAt(time) { return pad + (time - offset) * tableWidth / visibleMs }
    function timeAt(px) { return offset + (px - pad) * visibleMs / tableWidth }
    function clampTime(time) { return Math.min(studio.score.duration, Math.max(0, time)) }
    function snapTime(time, disabled) { return clampTime(snap > 0 && !disabled ? Math.round(time / snap) * snap : time) }
    function lane(index) { return advanced && solo < 0 ? index : solo >= 0 ? solo : studio.score.track }
    function trackAt(py) { return lane(Math.max(0, Math.min(tracks - 1, Math.floor((py - trackTop) / trackHeight)))) }
    function limitOffset(at) { return Math.min(Math.max(0, studio.score.duration - visibleMs), Math.max(0, at)) }
    function refresh() {
        if (!running)
            return
        let result = []
        for (let i = 0; i < tracks; ++i)
            result.push(studio.samplesIn(offset, offset + visibleMs, Math.max(12, Math.floor(tableWidth / 3)), lane(i)))
        rows = result
        trackCanvas.requestPaint()
    }
    function hit(x, y) {
        let index = advanced && solo < 0 ? trackAt(y) : 0
        if (index >= rows.length)
            return null
        let at = timeAt(x)
        let laneRows = rows[index]
        for (let i = 0; i < laneRows.length; ++i) {
            let item = laneRows[i]
            if (item.at <= at && item.at + item.length > at)
                return item
        }
        return null
    }
    function resizeEdge(x, y) {
        if (y < trackTop || y >= trackTop + trackHeight * tracks)
            return null
        let laneIndex = advanced && solo < 0 ? trackAt(y) : 0
        for (let item of rows[laneIndex] || []) {
            const end = xAt(item.at + item.length)
            if (!item.aggregate && end - xAt(item.at) > 13 && Math.abs(x - end) <= 6)
                return item
        }
        return null
    }
    onWidthChanged: refresh()
    onHeightChanged: refresh()
    onOffsetChanged: refresh()
    onVisibleMsChanged: refresh()
    onTracksChanged: refresh()
    onAdvancedChanged: refresh()
    onSoloChanged: refresh()
    onRunningChanged: refresh()
    onDraftIndexChanged: if (running) trackCanvas.requestPaint()
    onDraftColorChanged: if (running && draftIndex >= 0) trackCanvas.requestPaint()
    Behavior on shownPosition {
        enabled: root.running && studio.state.playing && !studio.reduceMotion
        NumberAnimation { duration: 30; easing.type: Easing.Linear }
    }
    onShownPositionChanged: {
        if (running && zoom > 1 && studio.state.playing) {
            if (shownPosition < offset || shownPosition > offset + visibleMs * .90)
                offset = limitOffset(shownPosition - visibleMs * .35)
        }
    }
    Connections {
        target: studio
        function onTimelineChanged() { root.offset = root.limitOffset(root.offset); root.refresh() }
        function onChanged() {
            if (root.waveform.length !== studio.state.waveform.length) {
                root.waveform = studio.state.waveform
                root.refresh()
            }
        }
        function onAppearanceChanged() { root.refresh() }
    }
    Component.onCompleted: refresh()
    Canvas {
        id: trackCanvas
        anchors.fill: parent
        onPaint: {
            let ctx = getContext("2d")
            ctx.reset()
            ctx.clearRect(0, 0, width, height)
            let unit = [100, 250, 500, 1000, 2000, 5000, 10000, 30000, 60000, 300000, 900000, 3600000]
                .find(v => v > root.visibleMs / 10) || 7200000
            ctx.font = "11px sans-serif"
            ctx.textAlign = "left"
            for (let t = Math.ceil(root.offset / unit) * unit; t <= root.offset + root.visibleMs; t += unit) {
                let x = root.xAt(t)
                ctx.fillStyle = root.muted
                ctx.fillText((t / 1000).toFixed(unit < 1000 ? 1 : 0) + "s", x + 3, 16)
                ctx.fillStyle = root.edge
                ctx.fillRect(x, 20, 1, height - 26)
            }
            if (root.advanced && root.waveform.length) {
                ctx.fillStyle = studio.dark ? "#497295" : "#a1ccdf"
                let audioDuration = Math.max(1, studio.score.duration)
                let start = Math.max(0, Math.floor(root.offset * root.waveform.length / audioDuration))
                let end = Math.min(root.waveform.length, Math.ceil((root.offset + root.visibleMs) * root.waveform.length / audioDuration))
                for (let j = start; j < end; ++j) {
                    let x = root.xAt(j * audioDuration / root.waveform.length + studio.score.offset)
                    let amplitude = Math.min(1, root.waveform[j]) * 18
                    ctx.fillRect(x, 45 - amplitude, Math.max(1, audioDuration / root.visibleMs * root.tableWidth / root.waveform.length),
                                 1 + 2 * amplitude)
                }
            }
            for (let lane = 0; lane < root.rows.length; ++lane) {
                let y = root.trackTop + lane * root.trackHeight
                if (root.advanced) {
                    ctx.fillStyle = root.muted
                    ctx.fillText((root.lane(lane) + 1).toString(), 13, y + 13)
                }
                for (let item of root.rows[lane]) {
                    let x = Math.max(root.pad, root.xAt(item.at))
                    let right = Math.min(width - 12, root.xAt(item.at + item.length))
                    if (right <= x)
                        continue
                    ctx.fillStyle = item.index === root.draftIndex && root.lane(lane) === root.activeTrack
                                  ? root.draftColor.toString() : item.color
                    ctx.fillRect(x + .5, y + 1, Math.max(1, right - x - 1), root.trackHeight - 4)
                    if (item.active) {
                        ctx.lineWidth = 2
                        ctx.strokeStyle = root.ink
                        ctx.strokeRect(x + 1, y + 1, Math.max(1, right - x - 2), root.trackHeight - 4)
                    }
                    if (item.fade && right > x + 18) {
                        ctx.fillStyle = "#aaffffff"
                        ctx.strokeStyle = "#aaffffff"
                        ctx.lineWidth = 1
                        ctx.beginPath()
                        ctx.moveTo(right - 13, y + 13)
                        ctx.lineTo(right - 6, y + 6)
                        ctx.stroke()
                    }
                }
            }
            if (root.advanced) {
                for (let marker of studio.score.markers) {
                    let x = root.xAt(marker.at)
                    if (x >= root.pad && x <= width - 12) {
                        ctx.fillStyle = "#569bc4"
                        ctx.fillRect(x, 19, 2, height - 22)
                        ctx.fillText(marker.name, x + 3, 27)
                    }
                }
            }
        }
    }
    Rectangle {
        x: Math.min(root.xAt(root.selectionA), root.xAt(root.selectionB))
        width: Math.abs(root.xAt(root.selectionB) - root.xAt(root.selectionA))
        height: parent.height - 18
        y: 16
        visible: root.selectionA >= 0 && root.selectionB >= 0
        color: "#2266ccff"; border.color: "#6690b7"
    }
    Rectangle {
        x: root.xAt(root.shownPosition)
        width: 2
        y: 20
        height: parent.height - 23
        color: root.ink
        visible: x >= root.pad && x <= root.width - 11
    }
    Rectangle {
        x: root.dragX
        width: 2; height: parent.height - root.trackTop
        y: root.trackTop
        color: "#087aa8"; visible: root.dragIndex >= 0
    }
    Rectangle {
        visible: root.dragIndex >= 0 && input.action === "resize" && input.item !== null
        x: visible ? root.xAt(input.item.at) : 0
        width: Math.max(0, root.dragX - x)
        y: root.trackTop + (root.advanced && root.solo < 0 ? input.initialTrack * root.trackHeight : 0) + 1
        height: root.trackHeight - 4
        color: "#4466ccff"
        border.color: "#a166ccff"
        radius: 3
    }
    Label {
        visible: root.dragIndex >= 0 && input.action === "resize"
        x: Math.min(root.width - width - 8, root.dragX + 8)
        y: root.trackTop + 3
        text: (root.dragLength / 1000).toFixed(2) + " 秒"
        padding: 5
        color: root.ink
        background: Rectangle { radius: 7; color: studio.dark ? "#283e56" : "#e1f1fc" }
    }
    MouseArea {
        id: input
        anchors.fill: parent
        acceptedButtons: Qt.LeftButton | Qt.RightButton | Qt.MiddleButton
        hoverEnabled: true
        property real initialX: 0
        property real initialOffset: 0
        property int initialTrack: 0
        property string action: ""
        property bool moved: false
        property var item: null
        cursorShape: action === "resize" || !pressed && root.resizeEdge(mouseX, mouseY) ? Qt.SizeHorCursor :
                     pressed ? Qt.ClosedHandCursor : Qt.PointingHandCursor
        onPressed: event => {
            initialX = event.x
            initialOffset = root.offset
            initialTrack = root.trackAt(event.y)
            let edge = root.resizeEdge(event.x, event.y)
            item = edge || root.hit(event.x, event.y)
            moved = false
            if (event.button === Qt.RightButton) {
                context.popup()
                return
            }
            if (event.button === Qt.MiddleButton) {
                action = "pan"
                return
            }
            if (root.advanced && (event.modifiers & Qt.ShiftModifier)) {
                action = "box"
                root.selectionA = root.selectionB = root.clampTime(root.timeAt(event.x))
                return
            }
            if (event.y >= root.trackTop && item !== null && root.locked.indexOf(initialTrack) < 0) {
                action = edge ? "resize" : "move"
                studio.selectTrack(initialTrack)
                studio.selectCue(item.index, !!(event.modifiers & Qt.ControlModifier))
            } else {
                action = "seek"
                studio.dragging(true)
                studio.seek(root.snapTime(root.timeAt(event.x), event.modifiers & Qt.AltModifier))
            }
        }
        onPositionChanged: event => {
            if (!pressed)
                return
            if (Math.abs(event.x - initialX) > 4)
                moved = true
            if (action === "seek")
                studio.seek(root.snapTime(root.timeAt(event.x), event.modifiers & Qt.AltModifier))
            else if (action === "box")
                root.selectionB = root.clampTime(root.timeAt(event.x))
            else if (action === "pan")
                root.offset = root.limitOffset(initialOffset - (event.x - initialX) * root.visibleMs / root.tableWidth)
            else if (moved && (action === "resize" || action === "move") && item) {
                root.dragIndex = item.index
                if (action === "resize") {
                    let end = item.at + item.length + (event.x - initialX) * root.visibleMs / root.tableWidth
                    if (root.snap > 0 && !(event.modifiers & Qt.AltModifier))
                        end = Math.round(end / root.snap) * root.snap
                    root.dragLength = Math.max(1, Math.round(end - item.at))
                    root.dragX = root.xAt(item.at + root.dragLength)
                } else root.dragX = root.xAt(root.snapTime(root.timeAt(event.x), event.modifiers & Qt.AltModifier))
            }
        }
        onReleased: event => {
            if (action === "seek")
                studio.dragging(false)
            if (action === "box")
                studio.selectRange(Math.min(root.selectionA, root.selectionB), Math.max(root.selectionA, root.selectionB))
            if (moved && item !== null && root.dragIndex >= 0) {
                if (action === "resize")
                    studio.editAction("resize", item.index, root.dragLength)
                else {
                    let destination = root.hit(event.x, event.y)
                    if (destination)
                        studio.editAction("move", item.index, destination.index)
                }
            }
            root.dragIndex = -1
            action = ""
        }
        onCanceled: { if (action === "seek") studio.dragging(false); root.dragIndex = -1; action = "" }
        onWheel: event => {
            let at = root.timeAt(event.x)
            if (event.modifiers & Qt.ControlModifier) {
                let ratio = (event.x - root.pad) / root.tableWidth
                root.zoom = Math.max(1, Math.min(128, root.zoom * Math.pow(1.16, event.angleDelta.y / 120)))
                root.offset = root.limitOffset(at - ratio * root.visibleMs)
            } else if (root.zoom > 1) {
                root.offset = root.limitOffset(root.offset - event.angleDelta.y * root.visibleMs / 950)
            } else {
                event.accepted = false
            }
        }
        Menu {
            id: context
            MenuItem { text: "插入片段"; onTriggered: studio.editAction("insert", studio.score.selected, 0) }
            MenuItem { text: "切分"; onTriggered: studio.editAction("split", studio.score.selected, studio.playhead) }
            MenuItem { text: "合并所选"; onTriggered: studio.editAction("merge", studio.score.selected, 0) }
            MenuItem { text: "复制"; onTriggered: studio.editAction("copy", studio.score.selected, 0) }
            MenuItem { text: "粘贴"; onTriggered: studio.editAction("paste", studio.score.selected, 0) }
            MenuItem { text: "删除"; onTriggered: studio.editAction("delete", studio.score.selected, 0) }
        }
    }
}
