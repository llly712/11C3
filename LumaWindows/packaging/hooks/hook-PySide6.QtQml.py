"""Limit Qt QML plugin collection to this application's native module roots."""

from pathlib import PurePath

from PyInstaller.utils.hooks.qt import add_qt6_dependencies, pyside6_library_info


def selected(files):
    roots = {"QtQuick", "QtQml", "QtCore", "QtNetwork"}
    for source, destination in files:
        parts = PurePath(destination).parts
        if "qml" in parts:
            index = parts.index("qml") + 1
            if index == len(parts) or parts[index] in roots:
                yield source, destination


hiddenimports, binaries, datas = add_qt6_dependencies(__file__)
qml_binaries, qml_datas = pyside6_library_info.collect_qtqml_files()
binaries.extend(selected(qml_binaries))
datas.extend(selected(qml_datas))
