import QtQuick
import QtQuick.Effects

Item {
    id: glyph
    property string name: ""
    property color tint: studio.dark ? "#c4d7e9" : "#3b5770"
    implicitWidth: 20
    implicitHeight: 20

    Image {
        id: artwork
        anchors.fill: parent
        visible: false
        source: glyph.name ? Qt.resolvedUrl("../assets/icons/" + glyph.name + ".svg") : ""
        sourceSize: Qt.size(Math.max(1, width * 2), Math.max(1, height * 2))
    }
    MultiEffect {
        anchors.fill: parent
        source: artwork
        colorization: 1
        colorizationColor: glyph.tint
        visible: artwork.status === Image.Ready
    }
}
