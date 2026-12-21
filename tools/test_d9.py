"""Reference frames from the 11C3 receiver protocol manual."""
import unittest
from d9 import encode


class EffectTests(unittest.TestCase):
    def test_examples(self):
        cases = [
            ("FF0000", dict(duration=3000), "D9 00 00 00 FF 00 00 64 00 B8 0B 95"),
            ("00FF00", dict(duration=2000), "D9 00 00 00 00 FF 00 64 00 D0 07 A9"),
            ("FFFFFF", dict(effect=11, duration=3000), "D9 2C 00 00 FF FF FF 64 00 B8 0B BF"),
            ("0000FF", dict(zone=3, effect=1, motor=15), "D9 44 00 03 00 00 FF 64 F0 00 00 09"),
            ("FF0000", dict(stick=0xeeff, effect=2, brightness=80, duration=1000),
             "D9 88 EE FF FF 00 00 50 00 E8 03 1E"),
        ]
        for rgb, opts, raw in cases:
            self.assertEqual(encode(rgb, **opts), ("D9:" + raw + "\n").encode())
            packet = encode(rgb, **opts, tlv=True)
            self.assertEqual(packet[:3], bytes.fromhex("EB 90 0B"))
            self.assertEqual(packet[3:-2], bytes.fromhex(raw)[:-1])
            self.assertEqual(packet[-2:], bytes([sum(packet[2:-2]) & 255, 0xed]))

    def test_reject_invalid(self):
        for opts in [dict(zone=1, stick=2), dict(effect=12), dict(zone=-1), dict(motor=16),
                     dict(duration=65536), dict(brightness=101)]:
            with self.assertRaises(ValueError):
                encode("ABCDEF", **opts)


if __name__ == "__main__":
    unittest.main()
