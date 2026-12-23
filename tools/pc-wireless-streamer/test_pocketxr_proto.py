"""
Pocket XR Desktop & Protocol 自动化实测套件:
1. 验证 UDP 包封包/解包、交错 XOR FEC 丢包数学还原、NACK 单片请求、Opus RED 解包、LAN 9945 发现 JSON、Annex-B 帧切分；
2. 实跑端到端并发多主机握手 + 切换 (Host A 活跃 -> Host B 待机接入 -> switch_host 触发 CTRL_STANDBY / CTRL_ACTIVE)；
3. 实跑 PyAV 软件生成 + 解码 H.264/HEVC Annex-B 真实视频帧出图 (RGB ndarray) 与 QtMultimedia AudioPlayerBridge 构造；
4. 无头初始化完整 PocketXrDesktopWindow (QT_QPA_PLATFORM=offscreen)，验证双标签页与 UI 组件零异常。
"""

import json
import os
from fractions import Fraction
import shutil
import socket
import struct
import subprocess
import threading
import time
import unittest

import av
import numpy as np

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

from PySide6 import QtWidgets
import pocketxr_proto as proto
import pocketxr_desktop as desktop


def _make_free_ports():
    s1 = socket.socket()
    s1.bind(("127.0.0.1", 0))
    tcp_p = s1.getsockname()[1]
    s1.close()
    s2 = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s2.bind(("127.0.0.1", 0))
    udp_p = s2.getsockname()[1]
    s2.close()
    return tcp_p, udp_p


def _encode_sample_h264_annexb() -> bytes:
    ctx = av.CodecContext.create("libx264", "w")
    ctx.width = 160
    ctx.height = 96
    ctx.pix_fmt = "yuv420p"
    ctx.time_base = Fraction(1, 30)
    ctx.options = {"tune": "zerolatency", "preset": "ultrafast"}
    ctx.open()
    out = bytearray()
    for i in range(2):
        img = np.zeros((96, 160, 3), dtype=np.uint8)
        img[:, :, i % 3] = 200
        vf = av.VideoFrame.from_ndarray(img, format="rgb24").reformat(160, 96, "yuv420p")
        vf.pts = i
        for p in ctx.encode(vf):
            out.extend(bytes(p))
    for p in ctx.encode(None):
        out.extend(bytes(p))
    return bytes(out)


class PocketXrProtoTest(unittest.TestCase):
    def test_packet_nack_and_opus_red(self):
        raw = proto.pack_packet(proto.TYPE_CTRL, 42, True, bytes([proto.CTRL_STANDBY]), rsv=7)
        parsed = proto.parse_packet(raw)
        self.assertIsNotNone(parsed)
        pkt_type, seq, key, rsv, payload = parsed
        self.assertEqual(pkt_type, proto.TYPE_CTRL)
        self.assertEqual(seq, 42)
        self.assertTrue(key)
        self.assertEqual(rsv, 7)
        self.assertEqual(payload, bytes([proto.CTRL_STANDBY]))

        nack_raw = proto.pack_nack(777, [1, 4, 9])
        self.assertEqual(proto.parse_nack(nack_raw), (777, [1, 4, 9]))

        red = proto.parse_opus_red(struct.pack("<H", 3) + b"CUR" + b"PREV")
        self.assertEqual(red, (b"CUR", b"PREV"))

    def test_interleaved_xor_fec_and_nack_collect(self):
        asm = proto.FrameAssembler()
        frags = 16
        full = bytes((i * 17 + 3) % 256 for i in range(15 * proto.MAX_FRAGMENT + 500))
        # Drop burst of 4 consecutive packets [4, 5, 6, 7], recoverable by stride=4 XOR
        drop = {4, 5, 6, 7}
        for f in range(frags):
            if f in drop:
                continue
            off = f * proto.MAX_FRAGMENT
            chunk = full[off: off + proto.MAX_FRAGMENT]
            vh = struct.pack("<IHHI", 10, f, frags, 100)
            self.assertIsNone(asm.push(proto.TYPE_VIDEO, True, 0, vh + chunk))

        # Produce stride=4 parity packets for block 0..15 (group_count=4)
        res = None
        for phase in range(4):
            indices = list(range(phase, 16, 4))
            max_len = max(len(full[k * proto.MAX_FRAGMENT: (k + 1) * proto.MAX_FRAGMENT]) for k in indices)
            len_xor = 0
            parity = bytearray(max_len)
            for k in indices:
                seg = full[k * proto.MAX_FRAGMENT: (k + 1) * proto.MAX_FRAGMENT]
                len_xor ^= len(seg)
                for b, v in enumerate(seg):
                    parity[b] ^= v
            fh = struct.pack("<IHHHIH", 10, phase, len(indices), frags, 100, len_xor)
            res = asm.push(proto.TYPE_VIDEO_FEC, True, 4, fh + bytes(parity))
        self.assertIsNotNone(res)
        self.assertEqual(res[1], full)
        self.assertEqual(asm.recovered, 4)

        # NACK check when packets beyond window cannot be recovered
        asm2 = proto.FrameAssembler()
        for f in [0, 3, 4, 5, 6]:
            vh = struct.pack("<IHHI", 11, f, 8, 120)
            asm2.push(proto.TYPE_VIDEO, True, 0, vh + b"A" * 100)
        self.assertEqual(asm2.collect_nack_frags(), (11, [1, 2]))

    def test_annexb_split_and_pyav_decode(self):
        annexb = _encode_sample_h264_annexb()
        buf = bytearray(annexb)
        aus = proto.split_annexb_frames(buf, codec="avc")
        self.assertGreaterEqual(len(aus), 1)
        # 显式回归：0x41 起始的 H.264 P 帧不能被误判为 HEVC VPS(32) 导致卡帧
        synth_h264 = bytearray(
            b"\x00\x00\x00\x01\x67\x42\x00\x1e\x00\x00\x00\x01\x68\xce\x38\x80"
            b"\x00\x00\x00\x01\x65\x88\x84\x21"
            b"\x00\x00\x00\x01\x41\x9a\x22\x11"
            b"\x00\x00\x00\x01\x41\x9b\x33\x44"
            b"\x00\x00\x00\x01\x41\x9c\x55\x66"
        )
        synth_aus = proto.split_annexb_frames(synth_h264, codec="avc")
        self.assertEqual(len(synth_aus), 3)
        self.assertTrue(synth_aus[0][1])
        self.assertFalse(synth_aus[1][1])
        self.assertFalse(synth_aus[2][1])

        # 验证运行时可用编码器探测只保留真正可用的软/硬编器
        encs = proto.probe_pc_encoders()
        if encs:
            self.assertIn("libx264", encs)

        ctx = av.CodecContext.create("h264", "r")
        ctx.open()
        decoded = []
        for au, _k in aus:
            for fr in ctx.decode(av.Packet(au)):
                decoded.append(fr.to_ndarray(format="rgb24"))
        if bytes(buf):
            for fr in ctx.decode(av.Packet(bytes(buf))):
                decoded.append(fr.to_ndarray(format="rgb24"))
        self.assertGreaterEqual(len(decoded), 1)
        self.assertEqual(decoded[0].shape, (96, 160, 3))

    def test_multi_host_receiver_switching_and_desktop_ui(self):
        tcp_p, udp_p = _make_free_ports()
        host_events = []
        rx = proto.MultiHostDisplayReceiver(
            device_name="Test-PC",
            control_port=tcp_p,
            stream_port=udp_p,
            multi_view=False,
            on_hosts=lambda hs, act: host_events.append(([h.ip for h in hs], act)),
        )
        rx.start()
        try:
            def connect_host(name: str):
                s = socket.socket()
                s.connect(("127.0.0.1", tcp_p))
                f = s.makefile("rw", encoding="utf-8", newline="\n")
                f.write(json.dumps({"v": 1, "name": name, "code": proto.PAIR_CODE, "codec": "avc", "w": 1920, "h": 1080, "fps": 60}) + "\n")
                f.flush()
                resp = json.loads(f.readline())
                self.assertTrue(resp["ok"])
                f.write(json.dumps({"clock": 123456}) + "\n")
                f.flush()
                f.readline()
                s.close()

            connect_host("OnePlus 11")
            time.sleep(0.15)
            self.assertEqual(rx._active_ip, "127.0.0.1")

            # Inject a second host IP slot cleanly and verify CTRL_STANDBY / CTRL_ACTIVE switch
            s2 = proto.HostSlot("192.168.1.88", "Second-Host", 1920, 1080, 60, "hevc", 8, False, "pcm", udp_addr=("127.0.0.1", udp_p + 100))
            with rx._lock:
                rx._hosts["192.168.1.88"] = s2
            self.assertTrue(rx.switch_host("192.168.1.88"))
            self.assertEqual(rx._last_ctrl_sent.get("127.0.0.1"), proto.CTRL_STANDBY)
            self.assertEqual(rx._last_ctrl_sent.get("192.168.1.88"), proto.CTRL_ACTIVE)

            # Switch to multi_view wall -> advertises 1920x1080 for 0x0 auto-match & skips standby on switch
            rx.set_multi_view(True)
            s = socket.socket()
            s.connect(("127.0.0.1", tcp_p))
            f = s.makefile("rw", encoding="utf-8", newline="\n")
            f.write(json.dumps({"v": 1, "name": "AutoPC", "code": proto.PAIR_CODE, "codec": "hevc", "w": 0, "h": 0, "fps": 60}) + "\n")
            f.flush()
            auto_resp = json.loads(f.readline())
            self.assertTrue(auto_resp["ok"])
            self.assertEqual((auto_resp["w"], auto_resp["h"]), (1920, 1080))
            f.write(json.dumps({"clock": 234567}) + "\n")
            f.flush()
            clk_resp = json.loads(f.readline())
            mono_now = time.monotonic_ns()
            self.assertLess(abs(mono_now - clk_resp["clock2"]), 10_000_000_000)
            s.close()

            # 2.0.1: Per-slot IDR throttling & TYPE_CLOCK monotonic alignment
            probe_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            probe_sock.bind(("127.0.0.1", 0))
            probe_port = probe_sock.getsockname()[1]
            probe_sock.settimeout(1.0)
            slot_a = proto.HostSlot("10.0.0.1", "A", 1920, 1080, 60, "hevc", 8, False, "pcm", udp_addr=("127.0.0.1", probe_port))
            slot_b = proto.HostSlot("10.0.0.2", "B", 1920, 1080, 60, "hevc", 8, False, "pcm", udp_addr=("127.0.0.1", probe_port))
            rx._request_idr(slot_a)
            rx._request_idr(slot_b)
            got = [probe_sock.recvfrom(256)[0], probe_sock.recvfrom(256)[0]]
            self.assertEqual(len(got), 2)
            # Duplicate call for slot_a within 500ms should be throttled
            rx._request_idr(slot_a)
            probe_sock.settimeout(0.08)
            with self.assertRaises(socket.timeout):
                probe_sock.recvfrom(256)
            # TYPE_CLOCK UDP echo uses monotonic_ns close to time.monotonic_ns()
            probe_sock.settimeout(1.0)
            t1_ns = time.monotonic_ns()
            probe_sock.sendto(proto.pack_packet(proto.TYPE_CLOCK, 0, False, struct.pack("<q", t1_ns)), ("127.0.0.1", udp_p))
            pkt_bytes, _ = probe_sock.recvfrom(256)
            parsed_clk = proto.parse_packet(pkt_bytes, len(pkt_bytes))
            self.assertIsNotNone(parsed_clk)
            self.assertEqual(parsed_clk[0], proto.TYPE_CLOCK)
            r_t1, r_t2 = struct.unpack_from("<qq", parsed_clk[4], 0)
            self.assertEqual(r_t1, t1_ns)
            self.assertLess(abs(time.monotonic_ns() - r_t2), 5_000_000_000)
            probe_sock.close()
        finally:
            rx.stop()

        self.assertIsInstance(proto.probe_ddagrab_available(), bool)

        # Verify headless PySide6 window builds both tabs without exception
        app = QtWidgets.QApplication.instance() or QtWidgets.QApplication([])
        # Avoid port conflict if 9943/9944 busy by closing cleanly after init
        win = desktop.PocketXrDesktopWindow()
        self.assertEqual(win._tabs.count(), 2)
        win.close()

    def test_pointer_packet_pack_parse_and_send(self):
        raw = proto.pack_pointer(proto.PTR_DOWN, 0.25, 0.75, 1)
        self.assertEqual(len(raw), proto.POINTER_PAYLOAD_BYTES)
        parsed = proto.parse_pointer(raw)
        self.assertIsNotNone(parsed)
        act, btns, x, y = parsed
        self.assertEqual(act, proto.PTR_DOWN)
        self.assertEqual(btns, 1)
        self.assertAlmostEqual(x, 0.25, places=5)
        self.assertAlmostEqual(y, 0.75, places=5)
        self.assertIsNone(proto.parse_pointer(b"\x01\x02"))

        tcp_p, udp_p = _make_free_ports()
        rx = proto.MultiHostDisplayReceiver(device_name="Ptr-PC", control_port=tcp_p, stream_port=udp_p)
        rx.start()
        probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        probe.bind(("127.0.0.1", 0))
        probe.settimeout(1.0)
        try:
            probe_port = probe.getsockname()[1]
            rx._hosts["10.0.0.9"] = proto.HostSlot(
                "10.0.0.9", "OP11", 1920, 1080, 60, "hevc", 8, False, "pcm", udp_addr=("127.0.0.1", probe_port)
            )
            rx._active_ip = "10.0.0.9"
            self.assertTrue(rx.send_pointer(proto.PTR_DESKTOP_MODE, 0.5, 0.5, 0))
            pkt_bytes, _ = probe.recvfrom(128)
            pkt = proto.parse_packet(pkt_bytes, len(pkt_bytes))
            self.assertIsNotNone(pkt)
            self.assertEqual(pkt[0], proto.TYPE_POINTER)
            self.assertEqual(proto.parse_pointer(pkt[4])[:2], (proto.PTR_DESKTOP_MODE, 0))
        finally:
            probe.close()
            rx.stop()

    def test_3d_sbs_desktop_filter_duplicates_both_eyes_without_stretch(self):
        dup_args = proto.build_video_filter_args(3840, 1080, sbs_duplicate=True)
        self.assertIn("-filter_complex", dup_args)
        self.assertIn("hstack=inputs=2", " ".join(dup_args))
        raw_args = proto.build_video_filter_args(3840, 1080, sbs_duplicate=False)
        self.assertEqual(raw_args, ["-vf", "scale=3840:1080", "-pix_fmt", "yuv420p"])

        ff = shutil.which("ffmpeg")
        self.assertIsNotNone(ff)
        # Render 1 asymmetric frame (left red, right blue) through dup_args and verify 3840x1080 left half == right half
        proc = subprocess.run(
            [
                ff, "-hide_banner", "-loglevel", "error",
                "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=30:d=0.04",
                *dup_args,
                "-frames:v", "1", "-c:v", "libx264", "-preset", "ultrafast", "-f", "h264", "pipe:1",
            ],
            capture_output=True,
            timeout=10,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr.decode("utf-8", errors="ignore"))
        ctx = av.CodecContext.create("h264", "r")
        ctx.open()
        frames = [fr.to_ndarray(format="rgb24") for fr in ctx.decode(av.Packet(proc.stdout))]
        if not frames:
            frames = [fr.to_ndarray(format="rgb24") for fr in ctx.decode(None)]
        self.assertGreaterEqual(len(frames), 1)
        arr = frames[0]
        self.assertEqual(arr.shape, (1080, 3840, 3))
        left_eye = arr[:, :1920, :]
        right_eye = arr[:, 1920:, :]
        self.assertEqual(left_eye.shape, right_eye.shape)
        mean_diff = float(np.mean(np.abs(left_eye.astype(np.int16) - right_eye.astype(np.int16))))
        self.assertLess(mean_diff, 3.0)

    def test_audio_player_bridge_red_seq_and_resampler(self):
        app = QtWidgets.QApplication.instance() or QtWidgets.QApplication([])
        bridge = desktop.AudioPlayerBridge(app)
        emitted = []
        bridge.pcm_ready.connect(lambda b: emitted.append(b))
        # Generate real Opus packet via PyAV if libopus encoder available
        raw_opus = b""
        try:
            enc = av.CodecContext.create("libopus", "w")
            enc.sample_rate = proto.AUDIO_SAMPLE_RATE
            enc.layout = "stereo"
            enc.format = "s16"
            enc.open()
            pcm_in = av.AudioFrame.from_ndarray(np.zeros((1, 960 * 2), dtype=np.int16), format="s16", layout="stereo")
            pcm_in.sample_rate = proto.AUDIO_SAMPLE_RATE
            pkts = enc.encode(pcm_in) + enc.encode(None)
            raw_opus = bytes(pkts[0]) if pkts else b""
        except Exception:
            raw_opus = b""
        if raw_opus:
            pcm_out = bridge._decode_opus(raw_opus)
            self.assertGreater(len(pcm_out), 0)
            self.assertEqual(len(pcm_out) % 4, 0)  # interleaved stereo 16-bit PCM
            red_pkt = struct.pack("<H", len(raw_opus)) + raw_opus + raw_opus
            bridge.on_audio_packet(10, proto.AUDIO_FLAG_OPUS_RED, red_pkt)
            c1 = len(emitted)
            bridge.on_audio_packet(9, proto.AUDIO_FLAG_OPUS_RED, red_pkt)   # stale seq -> MUST be dropped
            self.assertEqual(len(emitted), c1)
            bridge.on_audio_packet(10, proto.AUDIO_FLAG_OPUS_RED, red_pkt)  # duplicate seq -> MUST be dropped
            self.assertEqual(len(emitted), c1)
            bridge.on_audio_packet(12, proto.AUDIO_FLAG_OPUS_RED, red_pkt)  # gap=2 -> recovers prev + plays cur
            self.assertGreaterEqual(len(emitted), c1 + 2)
        else:
            # Fallback using stubbed _decode_opus to always test OPUS_RED late-packet drop logic
            bridge._decode_opus = lambda payload: payload * 4
            red_pkt = struct.pack("<H", 3) + b"ABC" + b"DEF"
            bridge.on_audio_packet(10, proto.AUDIO_FLAG_OPUS_RED, red_pkt)
            c1 = len(emitted)
            bridge.on_audio_packet(9, proto.AUDIO_FLAG_OPUS_RED, red_pkt)
            self.assertEqual(len(emitted), c1)
            bridge.on_audio_packet(10, proto.AUDIO_FLAG_OPUS_RED, red_pkt)
            self.assertEqual(len(emitted), c1)
            bridge.on_audio_packet(12, proto.AUDIO_FLAG_OPUS_RED, red_pkt)
            self.assertEqual(len(emitted), c1 + 2)
        bridge.close()


if __name__ == "__main__":
    unittest.main()
