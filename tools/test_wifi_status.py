import hmac
import unittest
from unittest.mock import Mock

from wifi_status import status


class StatusTests(unittest.TestCase):
    def setUp(self):
        self.sock = Mock()
        self.code = "ExampleCode123"
        nonce = bytes(range(16))
        self.body = bytes([1]) + bytes(range(16, 32))
        key = self.code.encode()
        self.query = bytes(16) + hmac.digest(key, nonce + bytes(16), "sha256")[:16]
        self.tag = hmac.digest(key, nonce + self.body, "sha256")[:16]
        self.start = [nonce[:7], nonce[7:], self.body]

    def test_fragmented(self):
        self.sock.recv.side_effect = self.start + [self.tag]
        self.assertEqual(status(self.sock, self.code), 1)
        self.sock.sendall.assert_called_once_with(self.query)

    def test_incomplete(self):
        self.sock.recv.side_effect = self.start + [b""]
        with self.assertRaises(ConnectionError):
            status(self.sock, self.code)

    def test_unverified(self):
        self.sock.recv.side_effect = self.start + [bytes(16)]
        with self.assertRaises(ValueError):
            status(self.sock, self.code)
