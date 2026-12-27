from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import numpy as np
import soundfile

from lumawindows.audio import Cancelled, analyse, generate
from lumawindows.score import read_csv, write_csv


class Audio(unittest.TestCase):
    def test_silence_all_modes_and_roundtrip(self):
        with TemporaryDirectory() as root:
            audio = Path(root) / "静音.wav"
            soundfile.write(audio, np.zeros(32000), 16000)
            analysis = analyse(audio)
            for mode in "ABCD":
                with self.subTest(mode=mode):
                    score = generate(analysis, mode=mode)
                    self.assertAlmostEqual(score.duration, 2000.)
                    self.assertTrue(all(channel == (0, 0, 0, 0) for cue in score.cues for channel in cue.channels))
                    output = Path(root) / f"静音-{mode}.csv"
                    write_csv(output, score, "original")
                    restored = read_csv(output)
                    self.assertEqual(len(restored.cues), 20)
                    self.assertEqual(restored.track_count, 10)

    def test_local_decode_formats_stereo_beats_and_short_clip(self):
        with TemporaryDirectory() as root:
            for extension, sample_rate, seconds, tracks in (("wav", 8000, .045, 1), ("flac", 48000, 8, 2),
                                                            ("mp3", 44100, 4, 2)):
                with self.subTest(extension=extension):
                    location = Path(root) / f"测试音频.{extension}"
                    ticks = np.arange(int(sample_rate * seconds)) / sample_rate
                    test_tone = np.sin(2 * np.pi * 120 * ticks) * .3 * (ticks % .5 < .07)
                    soundfile.write(location, np.column_stack((test_tone, test_tone * .5)) if tracks == 2 else test_tone,
                                    sample_rate)
                    analysis = analyse(location)
                    score = generate(analysis, "A")
                    self.assertGreater(score.duration, 0)
                    self.assertTrue(all(c.channels[0][0] == 0 for c in score.cues))
                    if extension == "flac":
                        with_motor = generate(analysis, "A", motor=8, output_format="d9")
                        self.assertEqual(dict(with_motor.generation)["format"], "d9")
                        self.assertEqual({cue.motor for cue in with_motor.cues}, {0, 8})
                        with self.assertRaises(ValueError):
                            generate(analysis, "A", motor=8, output_format="d8")

    def test_cancel_and_bad_input(self):
        with TemporaryDirectory() as root:
            file = Path(root) / "中断.wav"
            soundfile.write(file, np.zeros(400000), 22050)
            with self.assertRaises(Cancelled):
                analyse(file, lambda: True)
            file.write_bytes(b"bad audio")
            with self.assertRaises(soundfile.LibsndfileError):
                analyse(file)
