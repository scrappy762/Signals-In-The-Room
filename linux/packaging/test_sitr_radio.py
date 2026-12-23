"""Tests for the parts of the radio helper that need no radio. Run: python3 packaging/test_sitr_radio.py"""
import importlib.util
import os
import struct
import sys
import unittest
from importlib.machinery import SourceFileLoader

sys.dont_write_bytecode = True
PATH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "sitr-radio")
LOADER = SourceFileLoader("sitr_radio", PATH)
radio = importlib.util.module_from_spec(importlib.util.spec_from_loader("sitr_radio", LOADER))
LOADER.exec_module(radio)

RADIOTAP = bytes([0, 0, 8, 0, 0, 0, 0, 0])
PHY = """
	Supported interface modes:
		 * managed
		 * monitor
	Band 1:
		Frequencies:
			* 2412 MHz [1] (20.0 dBm)
			* 2467.0 MHz [12] (disabled)
	Band 2:
			* 5180.0 MHz [36] (22.0 dBm)
			* 5260.0 MHz [52] (22.0 dBm) (no IR, radar detection)
	Band 4:
			* 5955.0 MHz [1] (12.0 dBm) (no IR)
			* 5975.0 MHz [5] (12.0 dBm) (no IR)
			* 6055.0 MHz [21] (12.0 dBm) (no IR)
"""


class Payloads(unittest.TestCase):
    def test_data_frames_lose_their_content(self):
        for flags, header in ((1, 24), (2, 24), (3, 30)):
            frame = RADIOTAP + bytes([0x88, flags]) + bytes(28) + b"SECRET" * 50
            kept = frame[:radio.data_cut(frame)]
            self.assertEqual(len(kept), 8 + header)
            self.assertNotIn(b"SECRET", kept)

    def test_management_frames_stay_whole(self):
        frame = RADIOTAP + bytes([0x80, 0]) + bytes(200)
        self.assertEqual(radio.data_cut(frame), len(frame))

    def test_everything_else_is_dropped(self):
        self.assertEqual(radio.data_cut(RADIOTAP + bytes([0xD4, 0]) + bytes(20)), 0)
        self.assertEqual(radio.data_cut(b""), 0)
        self.assertEqual(radio.data_cut(b"\0\0\xff\xff" + bytes(20)), 0)


class Channels(unittest.TestCase):
    def test_disabled_channels_are_skipped_and_listen_only_ones_kept(self):
        self.assertEqual(radio.usable_frequencies(PHY), [2412, 5180, 5260, 5975, 6055])


class Bluetooth(unittest.TestCase):
    ADDRESS = bytes([6, 5, 4, 3, 2, 1])
    DATA = b"\x03\x03\xed\xfe"

    def test_old_and_new_reports_give_the_same_layout(self):
        old = bytes([4, 0x3E, 0, 2, 1, 0, 1]) + self.ADDRESS + bytes([4]) + self.DATA + struct.pack("<b", -60)
        new = (bytes([4, 0x3E, 0, 0x0D, 1]) + struct.pack("<HB", 0x13, 1) + self.ADDRESS +
               struct.pack("<BBBbb", 1, 0, 0xFF, 127, -60) + bytes(9) + bytes([4]) + self.DATA)
        self.assertEqual(radio.adverts(old), radio.adverts(new))
        body = radio.adverts(old)[0]
        self.assertEqual(body[3:9], self.ADDRESS)
        self.assertEqual(struct.unpack("b", body[12:13])[0], -60)
        self.assertEqual(body[13:], self.DATA)

    def test_cut_off_events_do_not_crash(self):
        event = bytes([4, 0x3E, 0, 2, 3, 0, 1]) + self.ADDRESS + bytes([31]) + self.DATA
        for n in range(len(event)):
            radio.adverts(event[:n])


class ReceiveOnly(unittest.TestCase):
    def test_the_wifi_socket_is_never_written_to(self):
        with open(PATH) as f:
            source = f.read()
        # The one send() is Bluetooth's command channel to the adapter itself.
        self.assertEqual(source.count(".send("), 1)
        self.assertNotIn("sendto", source)


if __name__ == "__main__":
    unittest.main()
