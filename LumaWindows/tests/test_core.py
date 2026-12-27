from dataclasses import replace
import asyncio
import hmac
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from lumawindows import debug, radio
from lumawindows.channels import Lines, SerialChannel
from lumawindows.engine import Device, Engine, PlaybackClock
from lumawindows.network import WifiChannel, setup_lines, valid_d9_tlv
from lumawindows.protocol import Target, bssid_record, parse_status, rgb_diagnostics, scene_color
from lumawindows.score import Cue, Score, builtin_scores, load_project, read_csv, save_project, write_csv


class Codecs(unittest.TestCase):
    def test_d9_reference(self):
        data = radio.encode_d9("66CCFF", effect=1, brightness=30, duration=3000, tlv_frame=True)
        self.assertEqual(data.hex(" ").upper(), "EB 90 0B D9 04 00 00 66 CC FF 1E 00 B8 0B FA ED")
        self.assertTrue(valid_d9_tlv(data))
        self.assertFalse(valid_d9_tlv(data[:-2] + b"\x11\xed"))

    def test_scene_patch_preserves_untouched_bytes(self):
        old = bytes.fromhex("FA000402 FF0000 00FF00 0000FF FFFF00")
        changed = scene_color(0x3C, old, bytes.fromhex("66CCFF"), 2)
        self.assertEqual(changed, bytes.fromhex("FA000402 FF0000 00FF00 66CCFF FFFF00"))
        with self.assertRaisesRegex(ValueError, "自定义"):
            scene_color(0x3B, bytes.fromhex("00080000") + bytes(12), b"\1\2\3")

    def test_status_and_rgb(self):
        self.assertEqual(parse_status(b"STATUS:st=paused;cur=Test;n=1;bright=72")["boardState"], "paused")
        self.assertEqual(rgb_diagnostics(b"LUMA RGB scaled=3D7A99 pwm=20/84/256")["pwm"], (20, 84, 256))
        with self.assertRaises(ValueError):
            rgb_diagnostics(b"LUMA RGB scaled=3D7A99 pwm=20/84/257")

    def test_bssid_notification_is_exact_length(self):
        raw = bytes.fromhex("23 78563412 01 02AABBCCDDEE B6")
        self.assertEqual(bssid_record(raw), {"time": 0x12345678, "count": 1,
                         "rows": [{"address": "02:AA:BB:CC:DD:EE", "rssi": -74}]})
        with self.assertRaises(ValueError):
            bssid_record(raw[:-1])

    def test_split_coalesced_and_oversize(self):
        lines = Lines(limit=12)
        text = ("你好" + "\r\n").encode("gbk")
        self.assertEqual(lines.feed(text[:1]), [])
        self.assertEqual(lines.feed(text[1:] + b"OK\nPART"), [text[:-2], b"OK"])
        self.assertEqual(lines.feed(b"IAL\n"), [b"PARTIAL"])
        self.assertEqual(lines.feed(b"X" * 30), [])
        self.assertEqual(lines.feed(b"\nvalid\n"), [b"valid"])
        self.assertEqual(lines.errors, 1)

    def test_debug_byte_rules(self):
        self.assertEqual(debug.encode("00 A5\nFF", True, "gbk", "LF"), b"\0\xa5\xff")
        self.assertEqual(debug.encode("你好", False, "gbk", "CRLF"), "你好\r\n".encode("gbk"))
        for invalid in ("1", "00 xy"):
            with self.assertRaises(ValueError):
                debug.encode(invalid, True)
        self.assertFalse(debug.timed_allowed(b"D9:00\n", "transmitter"))

    def test_setup(self):
        lines = setup_lines(2, "中文网络", "fixturePass", "TestCode123456")
        self.assertEqual((lines[0], lines[-1]), ("NETBEGIN", "NETSAVE"))
        self.assertIn("中文网络".encode().hex().upper(), "".join(line[4:] for line in lines[1:-1]))
        self.assertTrue(all(len(line) <= 20 for line in lines[1:-1]))


class Shows(unittest.TestCase):
    def test_brightness_roundtrips_and_legacy_bakes_color(self):
        score = Score("亮度", (Cue(0, 1000, ((0, 204, 136, 68),), brightness=50),))
        self.assertEqual(score.sample(0), bytes((102, 68, 34)))
        with TemporaryDirectory() as folder:
            path = Path(folder) / "test.csv"
            write_csv(path, score)
            self.assertEqual(read_csv(path).cues[0], score.cues[0])
            write_csv(path, score, "42")
            self.assertEqual(read_csv(path).sample(0), score.sample(0))
            project = path.with_suffix(".luma")
            save_project(project, score)
            self.assertEqual(load_project(project).cues[0].brightness, 50)

    def test_clock_has_no_cumulative_send_delay(self):
        now = [0.]
        clock = PlaybackClock(lambda: now[0])
        clock.play(1.25)
        for value in (0.05, .2, .19, 1., 3600.):
            now[0] = value
            self.assertAlmostEqual(clock.position(), value * 1250)
        clock.pause()
        now[0] = 7200
        self.assertAlmostEqual(clock.position(), 4500000)
        clock.seek(800)
        clock.play(.5)
        now[0] += .1
        self.assertAlmostEqual(clock.position(), 850)

    def test_csv_projects_roundtrip_and_fade(self):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            original = builtin_scores()[0]
            for mode, expected_tracks in (("rgb", 1), ("42", 10), ("47", 10)):
                path = root / f"中文 {mode}.csv"
                write_csv(path, original, mode)
                imported = read_csv(path)
                self.assertAlmostEqual(original.duration, imported.duration)
                self.assertEqual(imported.track_count, expected_tracks)
                self.assertEqual(imported.cues[0].channels[0], (0, 102, 204, 255))
                if mode == "rgb":
                    self.assertEqual(imported.sample(600), original.sample(600))
                project = root / "工程.luma"
                save_project(project, imported)
                self.assertEqual(imported, load_project(project))

    def test_metadata_and_function_roundtrip(self):
        cues = (Cue(0, 100, ((3, 17, 34, 51),) * 10, extra=(("marker", "BEGIN"), ("checksum", "CCFF"))),
                Cue(100, 100, ((10, 85, 102, 237),) * 10))
        with TemporaryDirectory() as folder:
            path = Path(folder) / "场景.csv"
            from lumawindows.score import STANDARD
            original = Score("原文件", cues, STANDARD)
            write_csv(path, original, "original")
            again = read_csv(path)
            self.assertEqual(again.cues[0].channels[5][0], 3)
            self.assertEqual(again.cues[1].channels[0][0], 10)
            self.assertEqual(dict(again.cues[0].extra)["checksum"], "CCFF")
            self.assertEqual(dict(again.cues[0].extra)["marker"], "BEGIN")


class Channels(unittest.IsolatedAsyncioTestCase):
    async def test_bssid_rows_and_d9_motor_per_cue(self):
        events = []
        engine = Engine(lambda *event: events.append(event))
        await engine.connect(Device("simulation", "stick", "棒"))
        try:
            await engine.stick_wireless("bssid")
            wifi = [value for name, value in events if name == "bssid"][-1]
            self.assertEqual(wifi["rows"][1], {"address": "02:00:00:00:00:02", "rssi": -65})
        finally:
            await engine.disconnect()
        await engine.connect(Device("simulation", "transmitter", "板"))
        try:
            channels = ((0, 12, 34, 56),)
            score = Score("振动", (Cue(0, 260, channels, motor=7), Cue(260, 380, channels, motor=11, motor_hold=True)))
            await engine.play(score, 0, 1, 0, False, True, Target(0), 100)
            await asyncio.wait_for(engine.player, 2)
            commands = [call for call in engine.channel.calls if call.startswith(b"\xeb\x90\x0b\xd9")]
            self.assertEqual(sum(frame[11] == 0x70 for frame in commands), 1)
            self.assertTrue(any(frame[11] == 0xB1 for frame in commands))
        finally:
            await engine.disconnect()

    async def test_live_audition_requires_arming(self):
        engine = Engine(lambda *_: None)
        await engine.connect(Device("simulation", "stick", "棒"))
        try:
            await engine.output("power", 1, "#66CCFF", 0, Target(0), 0, 0)
            channel = engine.channel
            before = len(channel.calls)
            await engine.queue_audition(b"\x64\x00\x00", Target(0), 50)
            self.assertEqual(len(channel.calls), before)
            await engine.set_audition(True)
            await engine.queue_audition(b"\x64\x00\x00", Target(0), 50)
            await engine.audition_task
            self.assertEqual(channel.calls[-1], b"\x01\x03\x32\x00\x00")
        finally:
            await engine.disconnect()

    async def test_wlan_fragmentation_and_bad_proof(self):
        code = "FixtureCode123"
        first, second = bytes(range(16)), bytes(range(16, 32))
        observed = []

        async def server(reader, writer):
            writer.write(first[:7])
            await writer.drain()
            await asyncio.sleep(.002)
            writer.write(first[7:])
            await writer.drain()
            for challenge, valid in ((first, True), (second, False)):
                req = await reader.readexactly(32)
                observed.append(req[:16])
                self.assertEqual(req[16:], hmac.digest(code.encode(), challenge + req[:16], "sha256")[:16])
                body = b"\x00" + second
                digest = hmac.digest(code.encode(), challenge + body, "sha256")[:16]
                if not valid:
                    digest = bytes(value ^ 1 for value in digest)
                packet = body + digest
                writer.write(packet[:10])
                await writer.drain()
                await asyncio.sleep(.002)
                writer.write(packet[10:])
                await writer.drain()
            writer.close()
            await writer.wait_closed()

        service = await asyncio.start_server(server, "127.0.0.1", 0)
        async with service:
            reader, writer = await asyncio.open_connection("127.0.0.1", service.sockets[0].getsockname()[1])
            link = WifiChannel(reader, writer, code, await reader.readexactly(16))
            self.assertEqual(await link.status(), "idle")
            self.assertEqual(link.challenge, second)
            with self.assertRaisesRegex(ConnectionError, "身份"):
                await link.status()
        self.assertEqual(observed, [bytes(16), bytes(16)])

    async def test_serial_echo(self):
        port = await SerialChannel.open("loop://", lambda: None)
        try:
            data = "你好".encode("gbk") + b"\0\xff\n"
            await port.raw_write(data)
            await asyncio.sleep(.25)
            self.assertEqual(b"".join(entry.data for entry in port.traffic if entry.direction == "RX"), data)
        finally:
            await port.close()

    async def test_stick_connect_only_reads_and_update_is_verified(self):
        engine = Engine(lambda *args: None)
        await engine.connect(Device("simulation", "stick", "棒"))
        try:
            self.assertEqual([call[0] for call in engine.channel.calls], [8, 0x25, 0x27])
            old = await engine.adapter.get(0x39)
            await engine.adapter.put(0x39, bytes.fromhex("C0FF47"), old)
            with self.assertRaisesRegex(ValueError, "改变"):
                await engine.adapter.put(0x39, bytes.fromhex("BFFF45"), old)
            await engine.output("effect", 1, "#66CCFF", 1, Target(0), 0, 0)
            await engine.output("color", 0, "#123456", 1, Target(0), 0, 0)
            self.assertEqual(engine.channel.config[0x3A], bytes.fromhex("123456 D007 15"))
            self.assertNotIn(1, [call[0] for call in engine.channel.calls])
        finally:
            await engine.disconnect()

    async def test_board_connect_no_frame_and_disconnect_stops(self):
        events = []
        engine = Engine(lambda *args: events.append(args))
        await engine.connect(Device("simulation", "transmitter", "板"))
        channel = engine.channel
        self.assertEqual(channel.calls, [b"STATUS"])
        await engine.output("power", 1, "#66CCFF", 1, Target(2, 0x1234), 0, 0)
        await engine.output("power", 0, "#66CCFF", 1, Target(2, 0x1234), 0, 0)
        self.assertEqual(channel.calls[-1][4:11], bytes.fromhex("80123400000001"))
        await engine.play(builtin_scores()[0], 0, 1, 0, True, True, Target(2, 0x1234), 100)
        await asyncio.sleep(.14)
        await engine.disconnect()
        seen = len(channel.calls)
        await asyncio.sleep(.16)
        self.assertEqual(len(channel.calls), seen)
        self.assertFalse(engine.clock.running)
        self.assertIn(("playing", False), events)


if __name__ == "__main__":
    unittest.main()
