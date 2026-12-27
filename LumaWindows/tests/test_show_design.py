import csv
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread
import unittest

from lumawindows import ai_design
from lumawindows.score import Cue, Score, load_project, read_csv, save_project, write_csv


class ShowDesign(unittest.TestCase):
    def test_image_palette_and_monet_keep_color_choices(self):
        from PIL import Image
        from lumawindows.lightdemo_local import monet_palette, palette_from_image

        with TemporaryDirectory() as directory:
            path = Path(directory) / "配色参考.png"
            image = Image.new("RGB", (90, 20), (10, 90, 205))
            image.paste((211, 45, 90), (45, 0, 90, 20))
            image.save(path)
            source = palette_from_image(path)
        self.assertEqual(set(source), {(10, 90, 205), (211, 45, 90)})
        softened = monet_palette(source)
        self.assertEqual(len(softened), 2)
        self.assertNotEqual(tuple(source), softened)
        self.assertTrue(all(max(color) - min(color) < 195 for color in softened))

    def test_light_protocol_csv_and_project(self):
        cue = Cue(0, 250, ((0, 51, 102, 255),), brightness=0, motor=15, motor_hold=True)
        score = Score("鼓点", (cue,))
        with TemporaryDirectory() as directory:
            path = Path(directory) / "灯谱.csv"
            project = path.with_suffix(".luma")
            save_project(project, score)
            self.assertEqual(load_project(project), score)
            for protocol, size in (("d9", 12), ("d8", 21), ("rgb", None)):
                write_csv(path, score, protocol)
                self.assertEqual(read_csv(path).cues[0].motor, 0 if protocol == "d8" else 15)
                if size:
                    with path.open(encoding="utf-8") as stream:
                        frame = bytes.fromhex(next(csv.DictReader(stream))["frame_hex"])
                    self.assertEqual(len(frame), size)
                    self.assertEqual(frame[-1], (sum(frame[:-1]) + 0x96) & 255)
                    if protocol == "d9":
                        self.assertEqual(frame[4:7], bytes(3))
                        self.assertEqual(frame[8:11], b"\xF1\xFA\x00")

    def test_model_api_transfers_only_design_inputs(self):
        requests = []

        class Model(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_POST(self):
                data = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                requests.append((self.path, self.headers["Authorization"], data))
                design = {"sections": [{"i": 0, "mode": "blackout", "bright": 2, "emotion": "前奏"}]}
                result = {"choices": [{"message": {"content": json.dumps(design)}}]}
                self.send_response(200)
                self.end_headers()
                self.wfile.write(json.dumps(result).encode())

        with ThreadingHTTPServer(("127.0.0.1", 0), Model) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                result = ai_design.design(f"http://127.0.0.1:{server.server_port}/v1", "test-model", "fixture-key",
                                          [{"i": 0, "energy": .4}], {"blue": [[0, 0, 255]]},
                                          [{"i": 0, "mode": "color", "bright": .7}], {0: "用户歌词"}, lambda: None)
            finally:
                server.shutdown()
                thread.join()
        self.assertEqual((result[0]["mode"], result[0]["bright"], result[0]["emotion"]), ("blackout", 1, "前奏"))
        path, key, data = requests[0]
        self.assertEqual((path, key, data["model"]), ("/v1/chat/completions", "Bearer fixture-key", "test-model"))
        self.assertEqual(json.loads(data["messages"][1]["content"])["segments"],
                         [{"i": 0, "energy": .4, "lyrics": "用户歌词"}])

    def test_dpapi_roundtrip(self):
        import sys
        if sys.platform != "win32":
            self.skipTest("Windows DPAPI")
        ciphertext = ai_design.seal("local-test-key")
        self.assertNotIn("local-test-key", ciphertext)
        self.assertEqual(ai_design.unseal(ciphertext), "local-test-key")
