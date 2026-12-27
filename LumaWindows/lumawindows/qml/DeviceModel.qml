import QtQuick
import QtQuick.Effects
import QtQuick.Shapes

// Geometry, gradients and LED position are ported from LumaMobile Wand.kt and Board.kt.
Item {
    id: root
    property bool board: false
    property bool on: false
    property bool connected: false
    property bool running: visible
    property bool animateColor: true
    property color lampColor: "#66CCFF"
    property real brightness: .72
    property real effectLevel: 1
    property real angle: 0
    readonly property real peak: Math.max(displayColor.r, displayColor.g, displayColor.b)
    readonly property color tint: peak ? Qt.rgba(displayColor.r / peak, displayColor.g / peak, displayColor.b / peak, 1) : "#ffffff"
    property real beam: on ? 1 : 0
    property real gain: Math.max(0, Math.min(1, brightness))
    property real boardLed: board && on && connected ? 1 : 0
    readonly property real light: board ? boardLed : Math.sqrt(peak * gain * effectLevel) * beam
    property color displayColor: lampColor
    readonly property bool motion: running && !studio.reduceMotion
    Behavior on beam { enabled: root.motion; NumberAnimation { duration: 320; easing.type: Easing.OutCubic } }
    Behavior on gain { enabled: root.motion; NumberAnimation { duration: 110 } }
    Behavior on boardLed { enabled: root.motion; NumberAnimation { duration: 150 } }
    Behavior on displayColor { enabled: root.motion && root.animateColor; ColorAnimation { duration: 110 } }

    component ModelImage: Image {
        property string file
        source: Qt.resolvedUrl("../assets/models/" + file + ".svg")
        sourceSize: Qt.size(Math.max(1, width * 3), Math.max(1, height * 3))
        mipmap: true
        smooth: true
    }
    component Bloom: Item {
        property color color: "#ffffff"
        ModelImage { id: blur; anchors.fill: parent; file: "glow"; sourceSize: Qt.size(256, 256); visible: false }
        MultiEffect { anchors.fill: parent; source: blur; colorization: 1; colorizationColor: parent.color }
    }

    Item {
        id: wand
        width: 270; height: 230
        anchors.centerIn: parent
        scale: Math.min(root.width / 275, root.height / 230)
        opacity: root.board ? 0 : 1
        visible: opacity > 0
        Behavior on opacity { enabled: root.motion; NumberAnimation { duration: 235; easing.type: Easing.InOutCubic } }
        ModelImage { file: "spark"; x: 96; y: 57; width: 9; height: 9; opacity: .64 }
        ModelImage { file: "spark"; x: 191; y: 111; width: 7; height: 7; opacity: .64 }
        UiIcon { name: "score"; x: 171; y: 131; width: 12; height: 12; tint: "#79bce0"; rotation: 12 }
        UiIcon { name: "score"; x: 64; y: 83; width: 12; height: 12; tint: "#79bce0"; rotation: -13 }
        Bloom { x: 27; y: 200; width: 152; height: 16; color: "#283e59"; opacity: studio.dark ? .38 : .23 }
        Bloom { x: 56; y: 200; width: 54; height: 9; color: "#283e59"; opacity: studio.dark ? .35 : .3 }
        Item {
            width: 240; height: 70
            anchors.centerIn: parent
            rotation: -51 + root.angle * .53
            Bloom {
                readonly property real radius: 76 + 39 * root.beam
                x: 168 - radius; width: radius * 2
                height: 44 + 90 * root.beam; y: 35 - height / 2
                color: root.tint; opacity: .32 * root.light
            }
            Bloom { x: 95; y: 14; width: 146; height: 42; color: root.tint; opacity: .46 * root.light }
            ModelImage { file: "wand"; anchors.fill: parent }
            Shape {
                anchors.fill: parent
                opacity: root.light
                visible: opacity > .001
                ShapePath {
                    strokeWidth: .55
                    strokeColor: "#9affffff"
                    fillGradient: LinearGradient {
                        x1: 0; y1: 24; x2: 0; y2: 46
                        GradientStop { position: 0; color: Qt.darker(root.tint, 1.18) }
                        GradientStop { position: .12; color: root.tint }
                        GradientStop { position: .29; color: Qt.tint(root.tint, "#57ffffff") }
                        GradientStop { position: .57; color: Qt.tint(root.tint, "#32ffffff") }
                        GradientStop { position: .86; color: root.tint }
                        GradientStop { position: 1; color: Qt.darker(root.tint, 1.18) }
                    }
                    PathSvg { path: "M105 24 L226 24.3 C234 24.3 234 45.7 226 45.7 L105 46 Z" }
                }
            }
            Rectangle {
                x: 135; y: 26.2; width: 89; height: .7; radius: .35
                color: "#80ffffff"; opacity: root.light
            }
            Rectangle {
                x: 79; y: 31 + 10 * Math.sin(root.angle * .041)
                width: 17; height: 8; radius: 4
                border.color: "#98a3b0"; border.width: .7
                transform: Scale {
                    origin.y: 4
                    yScale: Math.max(.34, Math.cos(root.angle * .041))
                }
                gradient: Gradient {
                    GradientStop { position: 0; color: "#fafbff" }
                    GradientStop { position: .57; color: "#e8ebf0" }
                    GradientStop { position: 1; color: "#ced3da" }
                }
            }
        }
    }
    Item {
        id: transmitter
        width: 346; height: 230
        anchors.centerIn: parent
        rotation: -6 + root.angle * .6
        scale: Math.min(root.width / 365, root.height / 253)
        opacity: root.board ? 1 : 0
        visible: opacity > 0
        Behavior on opacity { enabled: root.motion; NumberAnimation { duration: 235; easing.type: Easing.InOutCubic } }
        Bloom { x: 23; y: 99; width: 161; height: 102; color: root.tint; opacity: .22 * root.boardLed }
        ModelImage { file: "board"; anchors.fill: parent }
        Bloom { x: 147; y: 122; width: 58; height: 58; color: "#169eff"; opacity: root.boardLed }
        Rectangle { x: 171.5; y: 146.5; width: 9; height: 9; radius: 4.5; color: "#d7faff"; opacity: root.boardLed }
    }
    MouseArea {
        id: drag
        anchors.fill: parent
        hoverEnabled: true
        cursorShape: pressed ? Qt.ClosedHandCursor : Qt.OpenHandCursor
        property real lastX
        onPressed: mouse => { spring.stop(); lastX = mouse.x }
        onPositionChanged: mouse => {
            if (!pressed)
                return
            root.angle = Math.max(-25, Math.min(25, root.angle + (mouse.x - lastX) * 62 / Math.max(1, width)))
            lastX = mouse.x
        }
        onReleased: root.recenter()
        onCanceled: root.recenter()
    }
    function recenter() {
        if (motion)
            spring.restart()
        else
            angle = 0
    }
    SpringAnimation {
        id: spring
        target: root; property: "angle"; to: 0
        spring: 4.1; damping: .31; epsilon: .06
    }
}
