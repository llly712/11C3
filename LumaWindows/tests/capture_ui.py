"""Exercise both simulated devices and capture the native Qt UI."""

import argparse
import asyncio
from collections import deque
import json
from pathlib import Path
import statistics
from tempfile import TemporaryDirectory
import time
import wave
from array import array
from math import sin, tau

from PySide6.QtCore import QCoreApplication, QEvent, QEventLoop, QPoint, Qt, QUrl
from PySide6.QtCore import QMetaObject, QObject
from PySide6.QtGui import QFont
from PySide6.QtQml import QQmlApplicationEngine
from PySide6.QtQuick import QQuickItem
from PySide6.QtQuickControls2 import QQuickStyle
from PySide6.QtTest import QTest
from PySide6.QtWidgets import QApplication

from lumawindows.app import BASE, Controller
from lumawindows.channels import SerialChannel
from lumawindows.engine import Device
from lumawindows.score import write_csv


def fixture(path):
    rate = 22050
    samples = array("h", (round(10500 * sin(tau * 120 * i / rate))
                          if i % (rate // 2) < rate // 15 else 0 for i in range(rate * 6)))
    with wave.open(str(path), "wb") as output:
        output.setparams((1, 2, rate, 0, "NONE", "not compressed"))
        output.writeframes(samples.tobytes())


def exercise(out, frames=None, fps=30):
    app = QApplication(["LumaWindows UI check"])
    app.setFont(QFont("Microsoft YaHei UI", 10))
    QQuickStyle.setStyle("Basic")
    run = TemporaryDirectory(prefix="lumawindows-ui-")
    directory = Path(run.name)
    controller = Controller(directory)
    engine = QQmlApplicationEngine()
    engine.rootContext().setContextProperty("studio", controller)
    engine.load(QUrl.fromLocalFile(str(BASE / "qml" / "Main.qml")))
    assert engine.rootObjects(), "QML main window did not load"
    window = engine.rootObjects()[0]
    frame_times = deque(maxlen=1000)
    drag_delays = []
    frame_index = 0
    frame_interval = round(1000 / fps)
    window.frameSwapped.connect(lambda: frame_times.append(time.perf_counter()))

    def step(delay=450, source=None):
        nonlocal frame_index
        for _ in range(max(1, round(delay / frame_interval))):
            QTest.qWait(frame_interval)
            if frames is not None:
                frame_index += 1
                image = (source or window).grabWindow()
                if not image.isNull():
                    image.save(str(frames / f"{frame_index:05}.jpg"), "JPEG", 83)

    def wait(verify, reason, maximum=6):
        deadline = time.monotonic() + maximum
        while not verify() and time.monotonic() < deadline:
            step(125)
        assert verify(), reason

    def screenshot(name, source=None):
        image = (source or window).grabWindow()
        assert not image.isNull() and image.save(str(out / name)), name

    def obj(name):
        waiting = [window.contentItem()]
        while waiting:
            item = waiting.pop()
            if item.objectName() == name:
                return item
            waiting.extend(item.childItems())
        raise AssertionError(name)

    def at(item, fx, fy):
        return item.mapToScene(QPoint(round(item.width() * fx), round(item.height() * fy))).toPoint()

    try:
        controller.appearance("light", "on")
        controller.connectDevice(0, "stick")
        wait(lambda: controller.v["connected"], "stick did not connect")
        power = obj("powerButton")
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(power, .5, .5))
        wait(lambda: controller.v["on"], "stick did not turn on")
        step(400)
        screenshot("控制-浅色.png")
        model = obj("deviceModel")
        QTest.mousePress(window, Qt.MouseButton.LeftButton, pos=at(model, .46, .5))
        for i in range(18):
            start = time.perf_counter()
            angle = model.property("angle")
            QTest.mouseMove(window, at(model, .46 + (i + 1) * .014, .5))
            for _ in range(3):
                if angle != model.property("angle"):
                    drag_delays.append((time.perf_counter() - start) * 1000)
                    break
                app.processEvents(QEventLoop.ProcessEventsFlag.AllEvents, 5)
            step(frame_interval)
        QTest.mouseRelease(window, Qt.MouseButton.LeftButton, pos=at(model, .71, .5))
        step(520)
        wait(lambda: abs(model.property("angle")) < 1, "device did not spring back", maximum=3)
        picker = obj("mainColorPicker")
        QTest.mousePress(window, Qt.MouseButton.LeftButton, pos=at(picker, .18, .25))
        for i in range(10):
            QTest.mouseMove(window, at(picker, .18 + (i + 1) * .04, .25))
            QTest.qWait(22)
        QTest.mouseRelease(window, Qt.MouseButton.LeftButton, pos=at(picker, .58, .25))
        step(450)
        assert controller.v["color"].upper() != "#66CCFF"
        controller.appearance("dark", "on")
        controller.connectDevice(1, "transmitter")
        wait(lambda: controller.v["connected"] and controller.v["role"] == "transmitter", "board did not connect")
        assert not controller.v["on"]
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(power, .5, .5))
        wait(lambda: controller.v["on"], "board did not turn on")
        step(350)
        screenshot("发射板-深色.png")
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(power, .5, .5))
        wait(lambda: not controller.v["on"], "board did not turn off")
        step(350)
        assert model.property("light") < .001
        screenshot("发射板-关灯.png")

        window.setProperty("page", 1)
        score_page = obj("scorePage")
        step(300)
        timeline = obj("timeline")
        before = controller.cue(0)["length"]
        px = timeline.property("pad") + before * timeline.property("tableWidth") / timeline.property("visibleMs")
        y = timeline.property("trackTop") + 10
        edge = timeline.mapToScene(QPoint(round(px), round(y))).toPoint()
        QTest.mousePress(window, Qt.MouseButton.LeftButton, pos=edge)
        QTest.mouseMove(window, edge + QPoint(32, 0))
        QTest.mouseRelease(window, Qt.MouseButton.LeftButton, pos=edge + QPoint(32, 0))
        assert controller.cue(0)["length"] > before, "simple timeline edge drag did not change duration"
        controller.undo(False)
        QTest.keyClick(window, Qt.Key.Key_Space)
        wait(lambda: controller.v["playing"], "space did not start playback")
        async def frames_sent():
            return sum(packet.startswith(b"\xeb\x90") for packet in controller.engine.channel.calls)
        step(400)
        assert controller.submit(frames_sent()).result(3) > 2, "space did not send to the connected simulator"
        controller.stop(True)
        step(300)
        audition = obj("scoreAudition")
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(audition, .5, .5))
        assert score_page.property("audition")
        controller.selectCue(2, False)
        step(500)
        outgoing = controller.submit(frames_sent()).result(3)
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(audition, .5, .5))
        assert not score_page.property("audition")
        controller.selectCue(3, False)
        step(350)
        assert controller.submit(frames_sent()).result(3) == outgoing, "preview continued after disarming"
        motor = obj("cueMotor")
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(motor, .5, .5))
        step(300)
        obj("cueMotorStrength").setProperty("value", 9)
        screenshot("灯谱-片段振动.png")
        QTest.keyClick(window, Qt.Key.Key_Escape)
        step(220)
        score_page.setProperty("advanced", True)
        wav = directory / "节拍样例.wav"
        fixture(wav)
        generator = window.findChild(QObject, "audioGenerator")
        generator.setProperty("file", str(wav))
        QMetaObject.invokeMethod(generator, "open")
        step(500)
        screenshot("灯谱-生成选项.png")
        from PIL import Image
        reference = directory / "提色样例.png"
        art = Image.new("RGB", (96, 48), "#66CCFF")
        for index, color in enumerate(("#527C76", "#BA95D2", "#EAB591", "#5C8DBA", "#DF86AF")):
            art.paste(color, (index * 16, 0, index * 16 + 16, 48))
        art.save(reference)
        generator.setProperty("image", str(reference))
        obj("imagePaletteStyle").setProperty("currentIndex", 1)
        assert QMetaObject.invokeMethod(generator, "refreshPalette")
        step(250)
        assert len(controller.imagePalette(str(reference), True)) >= 4
        screenshot("灯谱-莫奈取色.png")
        QTest.keyClick(window, Qt.Key.Key_Space)
        step(170)
        assert not controller.v["playing"], "space sent a score while an editor dialog was open"
        options = {"file": str(wav), "mode": "A", "theme": "", "intensity": 100, "gentle": True,
                   "step": 100, "tracks": 10, "beats": 1, "low": 0, "high": 100, "offset": 0, "fade": False}
        controller.generate(options)
        wait(lambda: not controller.v["working"], "generation timed out", maximum=20)
        assert controller.v["analysis"] == "已生成", controller.v["analysis"]
        assert controller.current.track_count == 10
        controller.selectCue(5, False)
        controller.editCue("#66CCFF", 200, True)
        assert controller.cue(5)["length"] == 200
        step(350)
        controller.editAction("move", 5, 7)
        assert controller.score["selected"] == 7
        step(350)
        controller.undo(False)
        assert controller.score["selected"] == 5
        controller.selectCue(5, False)
        color_input = obj("scoreColorInput")
        preview = obj("scoreDevicePreview")
        original = controller.cue(5)["color"]
        color_input.setProperty("text", "#FF7032")
        step(500)
        assert preview.property("lampColor").name() == "#ff7032"
        assert controller.cue(5)["color"] == original, "preview changed the project before apply"
        screenshot("灯谱-待应用实时预览.png")
        color_input.forceActiveFocus()
        controller.selectCue(6, False)
        assert color_input.property("text") == controller.cue(6)["color"], "draft carried over to another cue"
        controller.selectCue(5, False)
        brightness = obj("cueBrightness")
        brightness.setProperty("value", 50)
        step(170)
        assert preview.property("lampColor").name() != controller.cue(5)["color"].lower()
        assert controller.cue(5)["brightness"] == 100
        controller.editCue("#FF7032", 200, True, 50)
        step(250)
        assert controller.cue(5)["color"] == "#FF7032"
        assert controller.cue(5)["brightness"] == 50
        step(500)
        screenshot("灯谱-进阶.png")
        csv = directory / "回导.csv"
        write_csv(csv, controller.current, "original")
        controller.importPath(str(csv))
        controller.seek(0)
        controller.play(1., False, False, 100, 0., 0.)
        wait(lambda: controller.v["playing"] and controller.position > 400, "round-trip preview did not play")
        step(500)
        controller.stop(True)
        step(200)
        controller.connectDevice(0, "stick")
        wait(lambda: controller.v["connected"] and controller.v["role"] == "stick", "settings stick did not connect")
        nav = obj("navSettings")
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(nav, .5, .5))
        step(350)
        screenshot("设置-深色.png")
        models = obj("modelSettingsEntry")
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(models, .5, .5))
        step(320)
        screenshot("设置-大模型.png")
        QTest.keyClick(window, Qt.Key.Key_Escape)
        step(250)
        toggle = obj("sidebarToggle")
        sidebar = obj("appSidebar")
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(toggle, .5, .5))
        step(450)
        assert not nav.property("showLabel") and nav.property("symbol") == "settings"
        assert round(sidebar.width()) == 70
        screenshot("设置-收起侧栏.png")
        theme = obj("themeSelect")
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(theme, .5, .5))
        step(300)
        assert theme.property("expanded")
        screenshot("设置-圆角菜单.png")
        QTest.keyClick(window, Qt.Key.Key_Escape)
        group = obj("settingsEntry-灯光")
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(group, .5, .5))
        wait(lambda: controller.v["settingRows"], "light settings did not load")
        step(350)
        screenshot("设置-灯光.png")
        white_button = obj("settingColor-57")
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(white_button, .5, .5))
        step(350)
        hex_input = obj("calibrationHex")
        hex_input.setProperty("text", "FF8888")
        step(300)
        assert next(row["value"] for row in controller.v["settingRows"] if row["key"] == 0x39) == "A9FF47"
        screenshot("白平衡-实时预览.png")
        hex_input.forceActiveFocus()
        QTest.keyClick(window, Qt.Key.Key_Escape)
        step(240)
        for group, filename in (("电池", "设置-省电档位.png"), ("近场", "设置-近场.png"), ("无线", "设置-无线.png")):
            tab = obj("settingsTab-" + group)
            QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(tab, .5, .5))
            wait(lambda: obj("settingsPage").property("section") == group and controller.v["settingRows"], group)
            step(250)
            screenshot(filename)
        entry = obj("bssidEntry")
        QTest.mouseClick(window, Qt.MouseButton.LeftButton, pos=at(entry, .5, .5))
        wait(lambda: len(controller.v.get("bssid", {}).get("rows", [])) == 2, "BSSID rows did not arrive")
        step(300)
        screenshot("无线-BSSID.png")
        QTest.keyClick(window, Qt.Key.Key_Escape)
        step(240)
        QTest.keyClick(window, Qt.Key.Key_Left, Qt.KeyboardModifier.AltModifier)
        step(300)
        assert obj("settingsPage").property("section") == ""
        controller.appearance("light", "on")
        step(350)
        screenshot("设置-浅色.png")
        debug = window.findChild(type(window), "serialDebug")
        if debug is None:
            debug = window.findChild(QObject, "serialDebug")
        assert debug is not None
        controller.devices.append(Device("serial", "", "虚拟回环", "loop://", "loop://"))
        controller.catalogChanged.emit()
        debug.setProperty("visible", True)

        async def debug_pair():
            controller.debug_channel = await SerialChannel.open("loop://", lambda: None)
            controller.transfer.emit("debugState", "测试回环 · loop://")
        controller.submit(debug_pair()).result(3)
        controller.debugSend("回环测试", False, "utf-8", "LF", 0)
        controller.debugSend("D9 00 00 00", True, "utf-8", "", 0)
        def echoed_text():
            return "".join(row["text"] for row in controller.debug_rows if row["direction"] == "RX")

        deadline = time.monotonic() + 5
        while "回环测试" not in echoed_text() and time.monotonic() < deadline:
            step(125, debug)
        assert "回环测试" in echoed_text()
        step(550, debug)
        screenshot("串口-回环.png", debug)
        debug.setProperty("visible", False)
        window.setWidth(1024)
        window.setHeight(680)
        window.setProperty("page", 0)
        controller.appearance("light", "on")
        step(500)
        assert window.width() == 1024 and window.height() == 680
        screenshot("1024x680.png")
        window.setWidth(1366)
        window.setHeight(768)
        controller.operate("power", 1)
        wait(lambda: controller.v["on"], "stick did not turn on for animation")
        controller.operate("effect", 2)
        wait(lambda: controller.v["effect"] == 2, "rainbow preview did not start")
        step(500)
        start_color = model.property("lampColor").name()
        frame_mark = time.perf_counter()
        QTest.qWait(1500)
        final_color = model.property("lampColor").name()
        assert start_color != final_color, "rainbow preview did not advance"
        animation_frames = [stamp for stamp in frame_times if stamp >= frame_mark]
        active_gaps = [(b - a) * 1000 for a, b in zip(animation_frames, animation_frames[1:])]
        assert len(active_gaps) > 2, "too few frames to measure the preset animation"
        step(650)
        controller.appearance("light", "off")
        QTest.qWait(100)
        still = model.property("lampColor").name()
        QTest.qWait(300)
        assert still == model.property("lampColor").name(), "reduced motion did not stop preset animation"
        gaps = [(b - a) * 1000 for a, b in zip(frame_times, list(frame_times)[1:]) if 0 < b - a < .055]
        result = {
            "Qt": "Qt Quick window.frameSwapped",
            "frame_gap_samples_under_55ms": len(gaps),
            "frame_gap_median_ms": statistics.median(gaps) if gaps else None,
            "frame_gap_p95_ms": statistics.quantiles(gaps, n=100)[94] if len(gaps) > 20 else None,
            "rainbow_active_frame_gaps": len(active_gaps),
            "rainbow_active_median_ms": statistics.median(active_gaps),
            "rainbow_active_p95_ms": statistics.quantiles(active_gaps, n=100)[94],
            "drag_slot_samples": len(drag_delays),
            "drag_qtest_dispatch_to_angle_median_ms": statistics.median(drag_delays) if drag_delays else None,
            "physical_input_to_photon_measured": False,
            "ui_checks": ["stick simulation", "board simulation", "power-off LED", "drag and spring",
                          "audio generation", "move and undo", "CSV draft model preview", "CSV reimport preview",
                          "collapsed SVG navigation", "settings menu and detail", "serial loopback", "1024x680",
                          "active rainbow animation", "reduced motion", "simple timeline resize", "Space device playback",
                          "audition arming and disarming", "clip brightness", "white balance draft", "standby and proximity tabs",
                          "BSSID address and RSSI", "per-cue motor dialog", "generation protocol and AI settings",
                          "local reference image and Monet palette"],
        }
        (out / "UI-自动化.json").write_text(json.dumps(result, indent=2, ensure_ascii=False), encoding="utf-8")
        print(json.dumps(result, ensure_ascii=False))
    finally:
        controller.shutdown()
        window.close()
        window.deleteLater()
        QCoreApplication.sendPostedEvents(None, QEvent.Type.DeferredDelete)
        run.cleanup()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("out", type=Path)
    parser.add_argument("--frames", type=Path)
    parser.add_argument("--fps", type=int, default=30)
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    if args.frames:
        args.frames.mkdir(parents=True, exist_ok=True)
    exercise(args.out, args.frames, args.fps)
