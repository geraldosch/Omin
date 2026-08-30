import pathlib
import socket
import sys
import unittest


WINDOWS_DIR = pathlib.Path(__file__).parents[2] / "packages" / "android-usb-mirror" / "windows"
sys.path.insert(0, str(WINDOWS_DIR))

from protocol import (  # noqa: E402
    FRAME_HEADER,
    HEADER,
    MAGIC,
    ProtocolError,
    iter_frames,
    read_header,
)


class AndroidUsbMirrorProtocolTest(unittest.TestCase):
    def test_reads_header_and_frame_from_fragmented_socket(self):
        left, right = socket.socketpair()
        try:
            header = HEADER.pack(MAGIC, 1, 1280, 720, 60, 4_000_000)
            payload = b"\x00\x00\x00\x01\x65demo"
            frame = FRAME_HEADER.pack(len(payload), 1234, 1) + payload
            right.sendall(header[:5])
            right.sendall(header[5:] + frame[:7])
            right.sendall(frame[7:])
            parsed = read_header(left)
            self.assertEqual((parsed.width, parsed.height, parsed.frame_rate), (1280, 720, 60))
            self.assertEqual(next(iter_frames(left))[2], payload)
        finally:
            left.close()
            right.close()

    def test_rejects_bad_magic(self):
        left, right = socket.socketpair()
        try:
            right.sendall(HEADER.pack(b"NOPE", 1, 1280, 720, 60, 4_000_000))
            with self.assertRaises(ProtocolError):
                read_header(left)
        finally:
            left.close()
            right.close()

    def test_rejects_oversized_frame(self):
        left, right = socket.socketpair()
        try:
            right.sendall(HEADER.pack(MAGIC, 1, 1280, 720, 60, 4_000_000))
            right.sendall(FRAME_HEADER.pack(40 * 1024 * 1024, 0, 0))
            read_header(left)
            with self.assertRaises(ProtocolError):
                next(iter_frames(left))
        finally:
            left.close()
            right.close()


if __name__ == "__main__":
    unittest.main()
