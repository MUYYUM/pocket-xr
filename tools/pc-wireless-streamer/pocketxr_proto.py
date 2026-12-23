"""
Pocket XR 1.8.0 协议核心库（Windows PC 与 Android 双向互通，兼容 Wire / LinkSession / LanDiscovery）：
- 完整支持 MAGIC=0x5847 11 字节小端头，VIDEO / IMU / FEEDBACK / IDR / CLOCK / AUDIO / VIDEO_FEC / CTRL / NACK；
- 接收侧：FrameAssembler（交错 XOR FEC 恢复 + 选择性 NACK 单片请求）、RFC 2198 Opus RED 解包、MultiHostDisplayReceiver（多主机待机接入 + 一键切源 CTRL_STANDBY/CTRL_ACTIVE）；
- 发送侧：PcHostStreamer（FFmpeg gdigrab 桌面硬编/软编推流至 GOOVIS D4 Lite 或手机，带交错 XOR FEC、4 帧 NACK 历史环、待机低功耗暂停、IDR 与时钟同步）；
- 局域网 9945 端口双向发现广播与扫描。
"""

from __future__ import annotations

import json
import math
import queue
import shutil
import socket
import struct
import subprocess
import threading
import time
from dataclasses import dataclass, field
from typing import Callable, Optional


MAGIC = 0x5847
HEADER_SIZE = 11
MAX_FRAGMENT = 1200
MAX_FRAME = 2 << 20
FEC_GROUP = 8
FEC_INTERLEAVE_STRIDE = 4
NACK_MAX_FRAGS = 16

TYPE_VIDEO = 1
TYPE_IMU = 2
TYPE_FEEDBACK = 3
TYPE_IDR = 4
TYPE_CLOCK = 5
TYPE_AUDIO = 6
TYPE_VIDEO_FEC = 7
TYPE_CTRL = 8
TYPE_POSE = 9
TYPE_VIDEO_RS = 10
TYPE_NACK = 11
TYPE_POINTER = 12

CTRL_RECENTER = 1
CTRL_RENEGOTIATE = 2
CTRL_STANDBY = 3
CTRL_ACTIVE = 4

POINTER_PAYLOAD_BYTES = 10
PTR_MOVE_ABS = 1
PTR_MOVE_REL = 2
PTR_DOWN = 3
PTR_UP = 4
PTR_RIGHT_CLICK = 5
PTR_SCROLL = 6
PTR_BACK = 7
PTR_DOCK = 8
PTR_HOME = 9
PTR_DESKTOP_MODE = 10

AUDIO_FLAG_OPUS = 1
AUDIO_FLAG_OPUS_RED = 2
AUDIO_SAMPLE_RATE = 48000
AUDIO_CHANNELS = 2
AUDIO_OPUS_SAMPLES = 480

VIDEO_TAIL = 12
FEC_TAIL = 16
AUDIO_TAIL = 4

PORT_CONTROL = 9943
PORT_STREAM = 9944
PORT_DISCOVERY = 9945
PAIR_CODE = "PXRLINK"


def _disable_udp_connreset(sock: socket.socket) -> None:
    """Windows Winsock sends WSAECONNRESET(10054) on UDP recvfrom after ICMP Port Unreachable; suppress it."""
    if hasattr(socket, "SIO_UDP_CONNRESET"):
        try:
            sock.ioctl(socket.SIO_UDP_CONNRESET, False)
        except OSError:
            pass


def get_local_ipv4s() -> list[str]:
    ips: list[str] = []
    try:
        hostname = socket.gethostname()
        for info in socket.getaddrinfo(hostname, None, socket.AF_INET):
            ip = info[4][0]
            if ip and not ip.startswith("127.") and ip not in ips:
                ips.append(ip)
    except OSError:
        pass
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("192.168.1.1", 80))
            ip = s.getsockname()[0]
            if ip and not ip.startswith("127.") and ip not in ips:
                ips.insert(0, ip)
    except OSError:
        pass
    return ips


def pack_packet(pkt_type: int, seq: int, keyframe: bool, payload: bytes, rsv: int = 0) -> bytes:
    header = struct.pack(
        "<HBIHBB",
        MAGIC & 0xFFFF,
        pkt_type & 0xFF,
        seq & 0xFFFFFFFF,
        len(payload) & 0xFFFF,
        1 if keyframe else 0,
        rsv & 0xFF,
    )
    return header + payload


def parse_packet(buf: bytes | memoryview, size: Optional[int] = None):
    n = len(buf) if size is None else size
    if n < HEADER_SIZE or n > len(buf):
        return None
    magic, pkt_type, seq, payload_len, flags, rsv = struct.unpack_from("<HBIHBB", buf, 0)
    if magic != (MAGIC & 0xFFFF):
        return None
    if HEADER_SIZE + payload_len > n:
        return None
    payload = bytes(buf[HEADER_SIZE: HEADER_SIZE + payload_len])
    return pkt_type, seq, (flags != 0), rsv, payload


def pack_nack(frame_id: int, frags: list[int]) -> bytes:
    capped = frags[:NACK_MAX_FRAGS]
    parts = [struct.pack("<IH", frame_id & 0xFFFFFFFF, len(capped))]
    for f in capped:
        parts.append(struct.pack("<H", f & 0xFFFF))
    return b"".join(parts)


def parse_nack(payload: bytes) -> Optional[tuple[int, list[int]]]:
    if len(payload) < 6:
        return None
    fid, count = struct.unpack_from("<IH", payload, 0)
    if count <= 0 or count > NACK_MAX_FRAGS or 6 + count * 2 > len(payload):
        return None
    frags = [struct.unpack_from("<H", payload, 6 + i * 2)[0] for i in range(count)]
    return fid, frags


def pack_pointer(action: int, x: float = 0.0, y: float = 0.0, buttons: int = 0) -> bytes:
    return struct.pack("<BBff", action & 0xFF, buttons & 0xFF, float(x), float(y))


def parse_pointer(payload: bytes) -> Optional[tuple[int, int, float, float]]:
    if len(payload) < POINTER_PAYLOAD_BYTES:
        return None
    action, buttons, x, y = struct.unpack_from("<BBff", payload, 0)
    if not (math.isfinite(x) and math.isfinite(y)):
        return None
    return action, buttons, x, y


def parse_opus_red(payload: bytes) -> Optional[tuple[bytes, bytes]]:
    if len(payload) < 3:
        return None
    cur_len = struct.unpack_from("<H", payload, 0)[0]
    if cur_len <= 0 or 2 + cur_len > len(payload):
        return None
    return payload[2: 2 + cur_len], payload[2 + cur_len:]


def split_annexb_frames(stream_buf: bytearray, codec: str = "hevc") -> list[tuple[bytes, bool]]:
    """从 H.264 / HEVC Annex-B 连续字节流中切出完整的 Access Unit，返回 (au_bytes, is_keyframe)。"""
    is_avc = codec.lower() in ("avc", "h264", "h.264")
    starts: list[tuple[int, int]] = []
    i = 0
    n = len(stream_buf)
    while i + 3 < n:
        if stream_buf[i] == 0 and stream_buf[i + 1] == 0:
            if stream_buf[i + 2] == 1:
                starts.append((i, 3))
                i += 3
                continue
            if i + 4 < n and stream_buf[i + 2] == 0 and stream_buf[i + 3] == 1:
                starts.append((i, 4))
                i += 4
                continue
        i += 1
    if len(starts) < 2:
        return []

    # 按编解码器各自的 NAL 类型界定 Access Unit 边界，防止 H.264 0x41 P帧被误判为 HEVC VPS(32)
    aus: list[tuple[bytes, bool]] = []
    au_start = starts[0][0]
    saw_vcl = False
    has_key = False
    last_complete_end = 0

    for idx, (pos, sc_len) in enumerate(starts):
        if pos + sc_len >= n:
            break
        b0 = stream_buf[pos + sc_len]
        if is_avc:
            h264_t = b0 & 0x1F
            is_param_or_aud = h264_t in (6, 7, 8, 9)
            is_vcl = 1 <= h264_t <= 5
            is_idr_vcl = h264_t == 5
            is_key_hdr = h264_t == 7
        else:
            hevc_t = (b0 >> 1) & 0x3F
            is_param_or_aud = hevc_t in (32, 33, 34, 35, 39)
            is_vcl = hevc_t <= 21
            is_idr_vcl = hevc_t in (19, 20, 21)
            is_key_hdr = hevc_t in (32, 33)

        if idx > 0 and saw_vcl and (is_param_or_aud or is_vcl):
            chunk = bytes(stream_buf[au_start:pos])
            if chunk:
                aus.append((chunk, has_key))
            au_start = pos
            last_complete_end = pos
            saw_vcl = False
            has_key = False

        if is_vcl:
            saw_vcl = True
            if is_idr_vcl:
                has_key = True
        elif is_key_hdr:
            has_key = True

    if last_complete_end > 0:
        del stream_buf[:last_complete_end]
    elif au_start > 0:
        del stream_buf[:au_start]
    return aus


@dataclass
class FecGroup:
    group_start: int
    group_count: int
    stride: int
    len_xor: int
    data: bytes


class FrameAssembler:
    """支持交错 XOR FEC 恢复 + 选择性 NACK 收集的视频帧重组器（与 Android 端对称）。"""

    def __init__(self) -> None:
        self.reset()

    def reset(self) -> None:
        self.cur_id = -1
        self.cur_frags = 0
        self.cur_got = 0
        self.cur_max_frag = -1
        self.cur_data = bytearray()
        self.cur_seen: list[bool] = []
        self.cur_nacked: list[bool] = []
        self.cur_lens: list[int] = []
        self.cur_end = 0
        self.cur_key = False
        self.cur_pts = 0
        self.fec_groups: list[FecGroup] = []
        self.last_id = -1
        self.lost_frags = 0
        self.recovered = 0

    def _start_frame(self, fid: int, frags: int, pts: int, key: bool) -> None:
        self.cur_id = fid
        self.cur_frags = frags
        self.cur_got = 0
        self.cur_max_frag = -1
        self.cur_end = 0
        self.cur_key = key
        self.cur_pts = pts
        self.fec_groups.clear()
        need = frags * MAX_FRAGMENT
        if len(self.cur_data) < need:
            self.cur_data = bytearray(need)
        self.cur_seen = [False] * frags
        self.cur_nacked = [False] * frags
        self.cur_lens = [0] * frags

    def _ensure_active(self, fid: int, frags: int, pts: int, key: bool) -> bool:
        if self.cur_id == -1:
            if self.last_id >= 0 and fid <= self.last_id and self.last_id - fid < 10_000:
                return False
            if self.last_id >= 0 and fid > self.last_id + 1:
                self.lost_frags += fid - self.last_id - 1
            self._start_frame(fid, frags, pts, key)
        elif fid != self.cur_id:
            if fid < self.cur_id and self.cur_id - fid < 10_000:
                return False
            if 0 < self.cur_got < self.cur_frags:
                self.lost_frags += self.cur_frags - self.cur_got
            if fid > self.cur_id + 1:
                self.lost_frags += fid - self.cur_id - 1
            self._start_frame(fid, frags, pts, key)
        return True

    def push(self, pkt_type: int, key: bool, rsv: int, payload: bytes):
        if pkt_type == TYPE_VIDEO:
            return self._push_video(key, payload)
        if pkt_type == TYPE_VIDEO_FEC:
            return self._push_fec(key, rsv, payload)
        return None

    def _push_video(self, key: bool, payload: bytes):
        if len(payload) < VIDEO_TAIL:
            return None
        fid, frag, frags, pts = struct.unpack_from("<IHHI", payload, 0)
        data = payload[VIDEO_TAIL:]
        dlen = len(data)
        if frags <= 0 or frag >= frags or dlen <= 0 or dlen > MAX_FRAGMENT:
            self.lost_frags += 1
            return None
        if not self._ensure_active(fid, frags, pts, key):
            return None
        if frags != self.cur_frags:
            return None
        if not self.cur_seen[frag]:
            off = frag * MAX_FRAGMENT
            self.cur_data[off: off + dlen] = data
            self.cur_seen[frag] = True
            self.cur_lens[frag] = dlen
            self.cur_got += 1
            if frag > self.cur_max_frag:
                self.cur_max_frag = frag
            if off + dlen > self.cur_end:
                self.cur_end = off + dlen
        if key:
            self.cur_key = True
        self._try_recover_fec()
        return self._maybe_finish()

    def _push_fec(self, key: bool, rsv: int, payload: bytes):
        if len(payload) < FEC_TAIL:
            return None
        fid, g_start, g_count, frags, pts, len_xor = struct.unpack_from("<IHHHIH", payload, 0)
        stride = rsv if 1 <= rsv <= 8 else 1
        parity = payload[FEC_TAIL:]
        if frags <= 0 or g_count < 2 or g_start + (g_count - 1) * stride >= frags or not parity:
            return None
        if not self._ensure_active(fid, frags, pts, key):
            return None
        if frags != self.cur_frags:
            return None
        if not any(g.group_start == g_start and g.stride == stride for g in self.fec_groups):
            self.fec_groups.append(FecGroup(g_start, g_count, stride, len_xor, parity))
        if key:
            self.cur_key = True
        self._try_recover_fec()
        return self._maybe_finish()

    def _try_recover_fec(self) -> None:
        if not self.fec_groups or self.cur_got >= self.cur_frags:
            return
        progressed = True
        while progressed and self.cur_got < self.cur_frags:
            progressed = False
            for g in self.fec_groups:
                if g.group_start + (g.group_count - 1) * g.stride >= self.cur_frags:
                    continue
                missing = -1
                m_cnt = 0
                len_xor = 0
                for j in range(g.group_count):
                    k = g.group_start + j * g.stride
                    if not self.cur_seen[k]:
                        missing = k
                        m_cnt += 1
                        if m_cnt > 1:
                            break
                    else:
                        len_xor ^= self.cur_lens[k]
                if m_cnt == 1 and missing >= 0:
                    rec_len = g.len_xor ^ len_xor
                    if rec_len <= 0 or rec_len > len(g.data) or rec_len > MAX_FRAGMENT:
                        continue
                    off = missing * MAX_FRAGMENT
                    rec_bytes = bytearray(g.data[:rec_len])
                    for j in range(g.group_count):
                        k = g.group_start + j * g.stride
                        if k != missing:
                            kl = min(rec_len, self.cur_lens[k])
                            koff = k * MAX_FRAGMENT
                            for b in range(kl):
                                rec_bytes[b] ^= self.cur_data[koff + b]
                    self.cur_data[off: off + rec_len] = rec_bytes
                    self.cur_seen[missing] = True
                    self.cur_lens[missing] = rec_len
                    self.cur_got += 1
                    if off + rec_len > self.cur_end:
                        self.cur_end = off + rec_len
                    self.recovered += 1
                    progressed = True

    def collect_nack_frags(self) -> Optional[tuple[int, list[int]]]:
        if self.cur_id < 0 or self.cur_got >= self.cur_frags or self.cur_frags <= 1:
            return None
        border = self.cur_max_frag - 4
        if border < 0:
            return None
        lim = min(border, self.cur_frags - 1)
        out: list[int] = []
        for i in range(lim + 1):
            if not self.cur_seen[i] and not self.cur_nacked[i]:
                self.cur_nacked[i] = True
                out.append(i)
                if len(out) >= NACK_MAX_FRAGS:
                    break
        return (self.cur_id, out) if out else None

    def _maybe_finish(self):
        if self.cur_got < self.cur_frags or self.cur_frags <= 0:
            return None
        frame = (self.cur_id, bytes(self.cur_data[: self.cur_end]), self.cur_pts, self.cur_key)
        self.last_id = self.cur_id
        self.cur_id = -1
        self.cur_got = 0
        self.cur_frags = 0
        self.cur_max_frag = -1
        self.fec_groups.clear()
        return frame


@dataclass
class DiscoveredPeer:
    ip: str
    name: str
    width: int
    height: int
    glasses: bool
    port: int
    last_seen: float


class LanDiscoveryBroadcaster:
    """在 UDP 9945 广播本 PC 显示端，让一加 11「无线串流主机」一键发现并直连。"""

    def __init__(self, name_fn: Callable[[], tuple[str, int, int, bool]]) -> None:
        self._provider = name_fn
        self._stop = threading.Event()
        self._thread: Optional[threading.Thread] = None

    def start(self) -> None:
        if self._thread is not None:
            return
        self._thread = threading.Thread(target=self._run, name="pc-lan-bcast", daemon=True)
        self._thread.start()

    def _run(self) -> None:
        while not self._stop.is_set():
            try:
                name, w, h, glasses = self._provider()
                payload = json.dumps({
                    "app": "pocketxr",
                    "v": 1,
                    "name": name,
                    "w": w,
                    "h": h,
                    "glasses": glasses,
                    "port": PORT_CONTROL,
                }).encode("utf-8")
                with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
                    sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
                    try:
                        sock.sendto(payload, ("255.255.255.255", PORT_DISCOVERY))
                    except OSError:
                        pass
                # 多网卡 Windows 下逐一从各活动网卡发送定向子网广播，确保 Wi-Fi 上的手机/D4 Lite 能稳定发现
                for local_ip in get_local_ipv4s():
                    parts = local_ip.split(".")
                    if len(parts) != 4:
                        continue
                    bcast_ip = f"{parts[0]}.{parts[1]}.{parts[2]}.255"
                    try:
                        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s2:
                            s2.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
                            s2.bind((local_ip, 0))
                            s2.sendto(payload, (bcast_ip, PORT_DISCOVERY))
                            s2.sendto(payload, ("255.255.255.255", PORT_DISCOVERY))
                    except OSError:
                        pass
            except OSError:
                pass
            self._stop.wait(1.5)

    def stop(self) -> None:
        self._stop.set()


class LanDiscoveryScanner:
    """监听 UDP 9945 发现局域网内打开了「无线串流显示」的 GOOVIS D4 Lite / 手机。"""

    def __init__(self, on_peers: Callable[[list[DiscoveredPeer]], None]) -> None:
        self._on_peers = on_peers
        self._stop = threading.Event()
        self._peers: dict[str, DiscoveredPeer] = {}
        self._thread: Optional[threading.Thread] = None

    def start(self) -> None:
        if self._thread is not None:
            return
        self._thread = threading.Thread(target=self._run, name="pc-lan-scan", daemon=True)
        self._thread.start()

    def _run(self) -> None:
        local_ips = set(get_local_ipv4s())
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        sock.settimeout(1.0)
        try:
            sock.bind(("0.0.0.0", PORT_DISCOVERY))
        except OSError:
            sock.close()
            return
        last_sig = None
        while not self._stop.is_set():
            try:
                data, addr = sock.recvfrom(1024)
                ip = addr[0]
                if ip not in local_ips and not ip.startswith("127."):
                    j = json.loads(data.decode("utf-8"))
                    if j.get("app") == "pocketxr" and j.get("v") == 1:
                        self._peers[ip] = DiscoveredPeer(
                            ip=ip,
                            name=str(j.get("name", ip))[:48],
                            width=int(j.get("w", 1920)),
                            height=int(j.get("h", 1080)),
                            glasses=bool(j.get("glasses", False)),
                            port=int(j.get("port", PORT_CONTROL)),
                            last_seen=time.monotonic(),
                        )
            except (socket.timeout, ValueError, OSError):
                pass
            now = time.monotonic()
            for dead in [k for k, v in self._peers.items() if now - v.last_seen > 6.0]:
                self._peers.pop(dead, None)
            ordered = sorted(self._peers.values(), key=lambda p: p.ip)
            sig = [(p.ip, p.name, p.width, p.height, p.glasses) for p in ordered]
            if sig != last_sig:
                last_sig = sig
                self._on_peers(ordered)
        sock.close()

    def stop(self) -> None:
        self._stop.set()


@dataclass
class HostSlot:
    ip: str
    name: str
    width: int
    height: int
    fps: int
    codec: str
    bit_depth: int
    audio_on: bool
    audio_codec: str
    udp_addr: Optional[tuple[str, int]] = None
    last_seen: float = field(default_factory=time.monotonic)
    last_standby_sent: float = 0.0
    assembler: FrameAssembler = field(default_factory=FrameAssembler)
    seen_key: bool = False
    wall_recentered: bool = False
    last_idr: float = 0.0
    frames_count: int = 0
    live_fps: float = 0.0


class MultiHostDisplayReceiver:
    """PC 显示端多主机接收核心（支持多机同屏并发解码与快速切源）。"""

    def __init__(
        self,
        device_name: str = "PC Desktop (Pocket XR)",
        control_port: int = PORT_CONTROL,
        stream_port: int = PORT_STREAM,
        multi_view: bool = True,
        on_frame: Optional[Callable[[bytes, str, int, int, int, bool], None]] = None,
        on_slot_frame: Optional[Callable[[str, str, str, bytes], None]] = None,
        on_audio: Optional[Callable[[int, int, bytes], None]] = None,
        on_hosts: Optional[Callable[[list[HostSlot], Optional[str]], None]] = None,
        on_stats: Optional[Callable[[dict], None]] = None,
        on_log: Optional[Callable[[str], None]] = None,
    ) -> None:
        self.device_name = device_name
        self.control_port = control_port
        self.stream_port = stream_port
        self.multi_view = multi_view
        self.on_frame = on_frame
        self.on_slot_frame = on_slot_frame
        self.on_audio = on_audio
        self.on_hosts = on_hosts
        self.on_stats = on_stats
        self.on_log = on_log

        self._stop = threading.Event()
        self._lock = threading.Lock()
        self._hosts: dict[str, HostSlot] = {}
        self._active_ip: Optional[str] = None
        self._assembler = FrameAssembler()
        self._seen_key = False
        self._last_idr = 0.0
        self._nack_sent = 0
        self._frames = 0
        self._bytes = 0
        self._udp_sock: Optional[socket.socket] = None
        self._tcp_sock: Optional[socket.socket] = None
        self._last_ctrl_sent: dict[str, int] = {}

    def start(self) -> None:
        self._udp_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self._udp_sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        _disable_udp_connreset(self._udp_sock)
        try:
            self._udp_sock.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 6 * 1024 * 1024)
        except OSError:
            pass
        self._udp_sock.bind(("0.0.0.0", self.stream_port))
        self._udp_sock.settimeout(0.5)

        self._tcp_sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self._tcp_sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self._tcp_sock.bind(("0.0.0.0", self.control_port))
        self._tcp_sock.listen(8)
        self._tcp_sock.settimeout(1.0)

        threading.Thread(target=self._tcp_loop, name="pc-rx-tcp", daemon=True).start()
        threading.Thread(target=self._udp_loop, name="pc-rx-udp", daemon=True).start()

    def _log(self, msg: str) -> None:
        if self.on_log:
            self.on_log(msg)

    def _tcp_loop(self) -> None:
        assert self._tcp_sock is not None
        while not self._stop.is_set():
            try:
                conn, addr = self._tcp_sock.accept()
            except socket.timeout:
                continue
            except ConnectionResetError:
                continue
            except OSError:
                break
            threading.Thread(target=self._handle_client_tcp, args=(conn, addr[0]), daemon=True).start()

    def _handle_client_tcp(self, conn: socket.socket, ip: str) -> None:
        try:
            conn.settimeout(10.0)
            f = conn.makefile("rw", encoding="utf-8", newline="\n")
            line = f.readline().strip()
            if not line:
                return
            j = json.loads(line)
            if j.get("code") != PAIR_CODE:
                f.write(json.dumps({"ok": False, "err": "bad code"}) + "\n")
                f.flush()
                return
            req_w = int(j.get("w", 0))
            req_h = int(j.get("h", 0))
            default_size = (1920, 1080) if self.multi_view else (3840, 1080)
            out_w, out_h = (req_w, req_h) if (640 <= req_w <= 7680 and 360 <= req_h <= 4320) else default_size
            req_fps = int(j.get("fps", 60))
            out_fps = max(30, min(120, req_fps)) if req_fps else 60
            codec = "hevc" if j.get("codec") == "hevc" else "avc"
            bit_depth = 10 if (codec == "hevc" and int(j.get("bitDepth", 8)) == 10) else 8
            want_audio = bool(j.get("audio", False))
            audio_codec = "opus" if (want_audio and j.get("audioCodec") == "opus") else "pcm"
            # PC receiver uses fast native/Python interleaved XOR + selective NACK
            resp = {
                "ok": True,
                "name": self.device_name,
                "w": out_w,
                "h": out_h,
                "fps": out_fps,
                "codec": codec,
                "audio": want_audio,
                "audioCodec": audio_codec,
                "fecMode": "xor",
                "bitDepth": bit_depth,
            }
            f.write(json.dumps(resp) + "\n")
            f.flush()
            clock_line = f.readline().strip()
            if clock_line:
                c = json.loads(clock_line)
                if "clock" in c:
                    f.write(json.dumps({"clock": c["clock"], "clock2": time.monotonic_ns()}) + "\n")
                    f.flush()

            slot = HostSlot(
                ip=ip,
                name=str(j.get("name", ip)),
                width=out_w,
                height=out_h,
                fps=out_fps,
                codec=codec,
                bit_depth=bit_depth,
                audio_on=want_audio,
                audio_codec=audio_codec,
                udp_addr=(ip, self.stream_port),
            )
            with self._lock:
                self._hosts[ip] = slot
                became_active = (self._active_ip is None or self._active_ip == ip)
                if became_active:
                    self._active_ip = ip
                    self._seen_key = False
                    self._assembler.reset()
                hosts_snap = list(self._hosts.values())
                active = self._active_ip
            if not became_active and not self.multi_view:
                self._send_ctrl(slot, CTRL_STANDBY)
                self._log(f"新主机待机接入: {slot.name} ({ip})")
            elif not became_active and self.multi_view:
                self._send_ctrl(slot, CTRL_ACTIVE)
                self._send_ctrl(slot, CTRL_RECENTER)
                self._request_idr(slot)
                self._log(f"新主机已加入同屏墙: {slot.name} ({out_w}x{out_h})")
            else:
                if self.multi_view:
                    self._send_ctrl(slot, CTRL_RECENTER)
                self._log(f"已连接主机: {slot.name} ({out_w}x{out_h}@{out_fps} {codec.upper()} {bit_depth}bit)")
            if self.on_hosts:
                self.on_hosts(hosts_snap, active)
        except Exception:
            pass
        finally:
            try:
                conn.close()
            except OSError:
                pass

    def _send_ctrl(self, slot: HostSlot, cmd: int) -> None:
        if not self._udp_sock or not slot.udp_addr:
            return
        pkt = pack_packet(TYPE_CTRL, 0, False, bytes([cmd & 0xFF]))
        try:
            self._udp_sock.sendto(pkt, slot.udp_addr)
            self._last_ctrl_sent[slot.ip] = cmd
        except OSError:
            pass

    def _request_idr(self, slot: HostSlot) -> None:
        now = time.monotonic()
        if now - slot.last_idr < 0.5 or not self._udp_sock or not slot.udp_addr:
            return
        slot.last_idr = now
        try:
            self._udp_sock.sendto(pack_packet(TYPE_IDR, 0, False, b""), slot.udp_addr)
        except OSError:
            pass

    def set_multi_view(self, enabled: bool) -> None:
        self.multi_view = enabled
        with self._lock:
            hosts_snap = list(self._hosts.values())
            active_ip = self._active_ip
        for slot in hosts_snap:
            if enabled:
                slot.seen_key = False
                slot.wall_recentered = False
                slot.assembler.reset()
                if slot.width > 1920:
                    self._send_ctrl(slot, CTRL_RENEGOTIATE)
                else:
                    self._send_ctrl(slot, CTRL_ACTIVE)
                    self._send_ctrl(slot, CTRL_RECENTER)
                    self._request_idr(slot)
            else:
                if slot.ip != active_ip:
                    self._send_ctrl(slot, CTRL_STANDBY)
                elif slot.width < 3000:
                    self._send_ctrl(slot, CTRL_RENEGOTIATE)
                else:
                    self._send_ctrl(slot, CTRL_ACTIVE)
                    self._request_idr(slot)

    def switch_host(self, ip: str) -> bool:
        with self._lock:
            target = self._hosts.get(ip)
            if target is None:
                return False
            prev_ip = self._active_ip
            prev = self._hosts.get(prev_ip) if prev_ip else None
            self._active_ip = ip
            if not self.multi_view:
                self._seen_key = False
                self._assembler.reset()
            hosts_snap = list(self._hosts.values())
        if prev is not None and prev.ip != ip and not self.multi_view:
            self._send_ctrl(prev, CTRL_STANDBY)
        self._send_ctrl(target, CTRL_ACTIVE)
        self._request_idr(target)
        if self.on_hosts:
            self.on_hosts(hosts_snap, ip)
        self._log(f"切换焦点主机: {target.name} ({ip})")
        return True

    def send_recenter(self) -> None:
        with self._lock:
            if self.multi_view:
                targets = list(self._hosts.values())
            else:
                act = self._hosts.get(self._active_ip) if self._active_ip else None
                targets = [act] if act else []
        for s in targets:
            self._send_ctrl(s, CTRL_RECENTER)

    def send_imu_turn(self, gx: float, gy: float, gz: float) -> None:
        if self.multi_view:
            return
        with self._lock:
            slot = self._hosts.get(self._active_ip) if self._active_ip else None
        if not slot or not slot.udp_addr or not self._udp_sock:
            return
        now_ns = time.monotonic_ns()
        ts_ms = (now_ns // 1_000_000) & 0xFFFFFFFF
        sub_us = (now_ns // 1_000) % 1000
        payload = struct.pack("<IffffffI", ts_ms, gx, gy, gz, 0.0, 0.0, 9.8, sub_us)
        try:
            self._udp_sock.sendto(pack_packet(TYPE_IMU, 0, False, payload), slot.udp_addr)
        except OSError:
            pass

    def send_pointer(self, action: int, x: float = 0.0, y: float = 0.0, buttons: int = 0) -> bool:
        with self._lock:
            slot = self._hosts.get(self._active_ip) if self._active_ip else None
        if not slot or not slot.udp_addr or not self._udp_sock:
            return False
        payload = pack_pointer(action, x, y, buttons)
        try:
            self._udp_sock.sendto(pack_packet(TYPE_POINTER, 0, False, payload), slot.udp_addr)
            return True
        except OSError:
            return False

    def _udp_loop(self) -> None:
        assert self._udp_sock is not None
        buf = bytearray(65536)
        last_stat = time.monotonic()
        while not self._stop.is_set():
            try:
                n, addr = self._udp_sock.recvfrom_into(buf)
            except socket.timeout:
                n = 0
                addr = None
            except ConnectionResetError:
                n = 0
                addr = None
            except OSError:
                break

            now = time.monotonic()
            if addr is not None and n > 0:
                ip = addr[0]
                parsed = parse_packet(buf, n)
                if parsed is not None:
                    pkt_type, seq, key, rsv, payload = parsed
                    with self._lock:
                        slot = self._hosts.get(ip)
                        if slot is not None:
                            slot.udp_addr = addr
                            slot.last_seen = now
                        active_ip = self._active_ip

                    if pkt_type == TYPE_CLOCK and len(payload) >= 8:
                        t1 = struct.unpack_from("<q", payload, 0)[0]
                        resp = struct.pack("<qq", t1, time.monotonic_ns())
                        try:
                            self._udp_sock.sendto(pack_packet(TYPE_CLOCK, 0, False, resp), addr)
                        except OSError:
                            pass
                    elif pkt_type in (TYPE_VIDEO, TYPE_VIDEO_FEC):
                        if slot is not None and self.multi_view:
                            frame = slot.assembler.push(pkt_type, key, rsv, payload)
                            if slot.assembler.lost_frags > 0:
                                slot.assembler.lost_frags = 0
                                slot.seen_key = False
                                self._request_idr(slot)
                            if frame is not None:
                                _fid, data, _pts, is_key = frame
                                if is_key:
                                    slot.seen_key = True
                                if slot.seen_key:
                                    if not slot.wall_recentered:
                                        slot.wall_recentered = True
                                        self._send_ctrl(slot, CTRL_RECENTER)
                                    slot.frames_count += 1
                                    if ip == active_ip:
                                        self._frames += 1
                                        self._bytes += len(data)
                                        if self.on_frame:
                                            self.on_frame(data, slot.codec, slot.width, slot.height, slot.fps, is_key)
                                    if self.on_slot_frame:
                                        self.on_slot_frame(slot.ip, slot.name, slot.codec, data)
                                else:
                                    self._request_idr(slot)
                            elif slot.seen_key or key:
                                nack = slot.assembler.collect_nack_frags()
                                if nack is not None:
                                    fid, frags = nack
                                    self._nack_sent += len(frags)
                                    try:
                                        self._udp_sock.sendto(
                                            pack_packet(TYPE_NACK, 0, False, pack_nack(fid, frags)),
                                            addr,
                                        )
                                    except OSError:
                                        pass
                        elif slot is not None and ip != active_ip:
                            if now - slot.last_standby_sent >= 2.0:
                                slot.last_standby_sent = now
                                self._send_ctrl(slot, CTRL_STANDBY)
                        elif slot is not None:
                            frame = self._assembler.push(pkt_type, key, rsv, payload)
                            if self._assembler.lost_frags > 0:
                                self._assembler.lost_frags = 0
                                self._seen_key = False
                                self._request_idr(slot)
                            if frame is not None:
                                _fid, data, _pts, is_key = frame
                                if is_key:
                                    self._seen_key = True
                                if self._seen_key and self.on_frame:
                                    self._frames += 1
                                    self._bytes += len(data)
                                    self.on_frame(data, slot.codec, slot.width, slot.height, slot.fps, is_key)
                                elif not self._seen_key:
                                    self._request_idr(slot)
                            elif self._seen_key or key:
                                nack = self._assembler.collect_nack_frags()
                                if nack is not None:
                                    fid, frags = nack
                                    self._nack_sent += len(frags)
                                    try:
                                        self._udp_sock.sendto(
                                            pack_packet(TYPE_NACK, 0, False, pack_nack(fid, frags)),
                                            addr,
                                        )
                                    except OSError:
                                        pass
                    elif pkt_type == TYPE_AUDIO and slot is not None and ip == active_ip and len(payload) > AUDIO_TAIL:
                        if self.on_audio:
                            self.on_audio(seq, rsv, payload[AUDIO_TAIL:])

            if now - last_stat >= 1.0:
                dt = now - last_stat
                last_stat = now
                with self._lock:
                    expired = [k for k, v in self._hosts.items() if now - v.last_seen > 6.5]
                    changed = False
                    active_dropped = False
                    for k in expired:
                        self._hosts.pop(k, None)
                        changed = True
                        if k == self._active_ip:
                            active_dropped = True
                    failover: Optional[HostSlot] = None
                    if active_dropped:
                        self._active_ip = None
                        self._seen_key = False
                        self._assembler.reset()
                        if self._hosts:
                            nxt = sorted(self._hosts.values(), key=lambda s: s.ip)[0]
                            self._active_ip = nxt.ip
                            failover = nxt
                    for slot in self._hosts.values():
                        slot.live_fps = slot.frames_count / max(dt, 0.001)
                        slot.frames_count = 0
                    hosts_snap = list(self._hosts.values())
                    active = self._hosts.get(self._active_ip) if self._active_ip else None

                if failover:
                    self._send_ctrl(failover, CTRL_ACTIVE)
                    self._request_idr(failover)
                    self._log(f"自动切换备用主机: {failover.name}")
                if changed and self.on_hosts:
                    self.on_hosts(hosts_snap, self._active_ip)

                fps = self._frames / max(dt, 0.001)
                mbps = (self._bytes * 8.0) / max(dt, 0.001) / 1e6
                self._frames = 0
                self._bytes = 0
                if self.on_stats:
                    self.on_stats({
                        "linked": active is not None,
                        "name": active.name if active else "",
                        "width": active.width if active else 0,
                        "height": active.height if active else 0,
                        "codec": active.codec if active else "",
                        "bit_depth": active.bit_depth if active else 8,
                        "fps": fps,
                        "mbps": mbps,
                        "fec_rec": self._assembler.recovered,
                        "nack_sent": self._nack_sent,
                        "hosts": len(hosts_snap),
                    })

    def stop(self) -> None:
        self._stop.set()
        for s in (self._udp_sock, self._tcp_sock):
            if s is not None:
                try:
                    s.close()
                except OSError:
                    pass


_VERIFIED_ENCODERS_CACHE: Optional[list[str]] = None
_ENCODER_PROBE_LOCK = threading.Lock()


_DDAGRAB_CACHE: Optional[bool] = None


def probe_ddagrab_available() -> bool:
    """探测本机 FFmpeg 是否支持 Windows Desktop Duplication (ddagrab) 零拷贝抓屏。"""
    global _DDAGRAB_CACHE
    with _ENCODER_PROBE_LOCK:
        if _DDAGRAB_CACHE is not None:
            return _DDAGRAB_CACHE
        ffmpeg = shutil.which("ffmpeg")
        if not ffmpeg:
            _DDAGRAB_CACHE = False
            return False
        creation = subprocess.CREATE_NO_WINDOW if hasattr(subprocess, "CREATE_NO_WINDOW") else 0
        try:
            res = subprocess.run(
                [ffmpeg, "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "ddagrab=framerate=30:draw_mouse=1", "-frames:v", "1", "-f", "null", "-"],
                capture_output=True,
                text=True,
                timeout=3.0,
                creationflags=creation,
            )
            _DDAGRAB_CACHE = (res.returncode == 0)
        except Exception:
            _DDAGRAB_CACHE = False
        return _DDAGRAB_CACHE


def probe_pc_encoders(force_refresh: bool = False) -> list[str]:
    """实测并缓存本机 FFmpeg 真正在当前显卡驱动下可运行的低延迟硬编/软编编码器。"""
    global _VERIFIED_ENCODERS_CACHE
    with _ENCODER_PROBE_LOCK:
        if _VERIFIED_ENCODERS_CACHE is not None and not force_refresh:
            return list(_VERIFIED_ENCODERS_CACHE)
        ffmpeg = shutil.which("ffmpeg")
        if not ffmpeg:
            return []
        try:
            out = subprocess.check_output([ffmpeg, "-hide_banner", "-encoders"], text=True, stderr=subprocess.STDOUT)
        except Exception:
            return []
        order = ["hevc_nvenc", "hevc_qsv", "hevc_amf", "libx265", "h264_nvenc", "h264_qsv", "h264_amf", "libx264"]
        listed = [enc for enc in order if enc in out]
        creation = subprocess.CREATE_NO_WINDOW if hasattr(subprocess, "CREATE_NO_WINDOW") else 0
        verified: list[str] = []
        for enc in listed:
            if enc in ("libx264", "libx265"):
                verified.append(enc)
                continue
            try:
                res = subprocess.run(
                    [
                        ffmpeg, "-hide_banner", "-loglevel", "error",
                        "-f", "lavfi", "-i", "color=c=black:s=256x256:d=0.05",
                        "-frames:v", "1", "-c:v", enc, "-f", "null", "-",
                    ],
                    capture_output=True,
                    text=True,
                    timeout=4.0,
                    creationflags=creation,
                )
                if res.returncode == 0:
                    verified.append(enc)
            except Exception:
                pass
        _VERIFIED_ENCODERS_CACHE = verified
        return list(verified)


def build_video_filter_args(w: int, h: int, sbs_duplicate: bool = True) -> list[str]:
    """为桌面推流构建 FFmpeg 滤镜参数：3840×1080 双目模式默认复制左右半屏（防桌面被拉宽劈半）。"""
    if w >= 3840 and h >= 1080 and sbs_duplicate:
        eye_w = w // 2
        return [
            "-filter_complex",
            f"[0:v]scale={eye_w}:{h}:flags=bilinear,split[l][r];[l][r]hstack=inputs=2,format=yuv420p[v]",
            "-map", "[v]",
        ]
    return ["-vf", f"scale={w}:{h}", "-pix_fmt", "yuv420p"]


class PcHostStreamer:
    """Windows 电脑端主动向 GOOVIS D4 Lite / Android 显示端推流（FFmpeg gdigrab + XOR FEC + NACK + 待机暂停）。"""

    def __init__(
        self,
        host_ip: str,
        width: int = 1920,
        height: int = 1080,
        fps: int = 60,
        bitrate_mbps: int = 20,
        prefer_hevc: bool = True,
        enable_fec: bool = True,
        sbs_duplicate: bool = True,
        auto_match_display: bool = False,
        on_log: Optional[Callable[[str], None]] = None,
        on_stats: Optional[Callable[[dict], None]] = None,
    ) -> None:
        self.host_ip = host_ip
        self.width = width
        self.height = height
        self.fps = fps
        self.bitrate_mbps = bitrate_mbps
        self.prefer_hevc = prefer_hevc
        self.enable_fec = enable_fec
        self.sbs_duplicate = sbs_duplicate
        self.auto_match_display = auto_match_display
        self.on_log = on_log
        self.on_stats = on_stats

        self._stop = threading.Event()
        self._standby = False
        self._renegotiate = False
        self._prefer_ddagrab = probe_ddagrab_available()
        self._force_idr = threading.Event()
        self._seq = 0
        self._frame_id = 0
        self._sent_frames = 0
        self._nack_resent = 0
        self._rtt_ms = 0.0
        self._history_lock = threading.Lock()
        self._history: dict[int, tuple[bytes, int, bool, int]] = {}  # fid -> (data, frags, key, pts)
        self._history_order: list[int] = []
        self._proc: Optional[subprocess.Popen] = None
        self._sock: Optional[socket.socket] = None

    def start(self) -> None:
        threading.Thread(target=self._run_loop, name="pc-tx-main", daemon=True).start()

    def _log(self, msg: str) -> None:
        if self.on_log:
            self.on_log(msg)

    def _next_seq(self) -> int:
        v = self._seq
        self._seq = (self._seq + 1) & 0xFFFFFFFF
        return v

    def _pick_encoder(self, codec: str) -> str:
        avail = probe_pc_encoders()
        if codec == "hevc":
            for c in ("hevc_nvenc", "hevc_qsv", "hevc_amf", "libx265"):
                if c in avail:
                    return c
        for c in ("h264_nvenc", "h264_qsv", "h264_amf", "libx264"):
            if c in avail:
                return c
        return "libx264"

    def _build_ffmpeg_cmd(self, encoder: str, w: int, h: int, fps: int, mbps: int, sbs_dup: Optional[bool] = None, use_ddagrab: Optional[bool] = None) -> list[str]:
        ffmpeg = shutil.which("ffmpeg") or "ffmpeg"
        dup = self.sbs_duplicate if sbs_dup is None else sbs_dup
        use_dda = self._prefer_ddagrab if use_ddagrab is None else use_ddagrab
        if use_dda:
            # DXGI Desktop Duplication outputs GPU texture; download once to bgra before scaling/stacking
            input_args = ["-f", "lavfi", "-i", f"ddagrab=framerate={fps}:draw_mouse=1,hwdownload,format=bgra"]
        else:
            input_args = ["-f", "gdigrab", "-framerate", str(fps), "-draw_mouse", "1", "-i", "desktop"]
        cmd = [
            ffmpeg, "-hide_banner", "-loglevel", "error",
            "-fflags", "nobuffer", "-flags", "low_delay",
            *input_args,
            *build_video_filter_args(w, h, dup),
        ]
        if encoder in ("h264_nvenc", "hevc_nvenc"):
            cmd += ["-c:v", encoder, "-preset", "p1", "-tune", "ull", "-zerolatency", "1", "-bf", "0", "-g", str(fps)]
        elif encoder in ("h264_qsv", "hevc_qsv"):
            cmd += ["-c:v", encoder, "-preset", "veryfast", "-bf", "0", "-g", str(fps)]
        elif encoder in ("h264_amf", "hevc_amf"):
            cmd += ["-c:v", encoder, "-usage", "ultralowlatency", "-bf", "0", "-g", str(fps)]
        elif encoder == "libx265":
            cmd += ["-c:v", "libx265", "-preset", "ultrafast", "-tune", "zerolatency", "-x265-params", f"keyint={fps}:bframes=0:repeat-headers=1"]
        else:
            cmd += ["-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency", "-bf", "0", "-g", str(fps)]
        fmt = "hevc" if "hevc" in encoder or "265" in encoder else "h264"
        cmd += ["-b:v", f"{mbps}M", "-maxrate", f"{mbps}M", "-bufsize", f"{mbps}M", "-f", fmt, "pipe:1"]
        return cmd

    def _run_loop(self) -> None:
        while not self._stop.is_set():
            try:
                self._run_session()
            except Exception as e:
                if not self._stop.is_set():
                    self._log(f"推流中断，2 秒后重连: {e}")
            self._cleanup_session()
            if self._stop.is_set():
                break
            wait_s = 0.15 if self._renegotiate else 2.0
            self._renegotiate = False
            self._stop.wait(wait_s)

    def _run_session(self) -> None:
        self._standby = False
        self._renegotiate = False
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.settimeout(5.0)
        self._log(f"正在连接显示端 {self.host_ip}:{PORT_CONTROL}...")
        s.connect((self.host_ip, PORT_CONTROL))
        f = s.makefile("rw", encoding="utf-8", newline="\n")
        want_codec = "hevc" if self.prefer_hevc else "avc"
        req_w = 0 if self.auto_match_display else self.width
        req_h = 0 if self.auto_match_display else self.height
        f.write(json.dumps({
            "v": 1,
            "name": f"{socket.gethostname()} (PC桌面)",
            "code": PAIR_CODE,
            "codec": want_codec,
            "audio": False,
            "audioCodec": "pcm",
            "fecMode": "xor",
            "w": req_w,
            "h": req_h,
            "fps": self.fps,
        }) + "\n")
        f.flush()
        resp = json.loads(f.readline())
        if not resp.get("ok"):
            s.close()
            raise RuntimeError(resp.get("err", "handshake refused"))
        t1 = time.monotonic_ns()
        f.write(json.dumps({"clock": t1}) + "\n")
        f.flush()
        f.readline()
        self._rtt_ms = (time.monotonic_ns() - t1) / 1e6
        s.close()

        out_w = int(resp.get("w", self.width)) or (self.width or 1920)
        out_h = int(resp.get("h", self.height)) or (self.height or 1080)
        out_fps = max(30, min(120, int(resp.get("fps", self.fps))))
        codec = "hevc" if resp.get("codec") == "hevc" else "avc"
        enc = self._pick_encoder(codec)
        eff_sbs_dup = (out_w >= 3840) if self.auto_match_display else self.sbs_duplicate
        eff_mbps = max(8, int(self.bitrate_mbps * 0.6)) if out_w <= 1920 else self.bitrate_mbps
        cap_tag = "DXGI(ddagrab)" if self._prefer_ddagrab else "GDI(gdigrab)"
        self._log(f"已握手 {resp.get('name', self.host_ip)}: {out_w}x{out_h}@{out_fps} {enc} [{cap_tag}], RTT={self._rtt_ms:.1f}ms")

        self._sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self._sock.settimeout(1.0)
        _disable_udp_connreset(self._sock)
        threading.Thread(target=self._rx_loop, name="pc-tx-rx", daemon=True).start()

        cmd = self._build_ffmpeg_cmd(enc, out_w, out_h, out_fps, eff_mbps, sbs_dup=eff_sbs_dup, use_ddagrab=self._prefer_ddagrab)
        creation = subprocess.CREATE_NO_WINDOW if hasattr(subprocess, "CREATE_NO_WINDOW") else 0
        self._proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, creationflags=creation)
        assert self._proc.stdout is not None

        stream_buf = bytearray()
        last_clock = 0.0
        last_stat = time.monotonic()
        t0 = time.monotonic()
        sent_any_frame = False
        while not self._stop.is_set():
            if self._proc.poll() is not None:
                if self._renegotiate:
                    return
                err_txt = self._proc.stderr.read().decode("utf-8", errors="ignore") if self._proc.stderr else ""
                if self._prefer_ddagrab and not sent_any_frame:
                    self._prefer_ddagrab = False
                    self._renegotiate = True
                    self._log("ddagrab 启动受限，已自动回退 gdigrab 抓屏")
                    return
                if "error 5" in err_txt.lower() or "access denied" in err_txt.lower():
                    raise RuntimeError("桌面采集被系统拒绝（请确认已解锁 Windows 桌面而非处于锁屏状态）")
                raise RuntimeError(f"ffmpeg 退出 ({self._proc.returncode}): {err_txt.strip()[:200]}")
            chunk = self._proc.stdout.read(65536)
            if not chunk:
                if self._renegotiate:
                    return
                rc = self._proc.poll()
                if rc is None:
                    try:
                        rc = self._proc.wait(timeout=1.0)
                    except Exception:
                        rc = -1
                if self._prefer_ddagrab and not sent_any_frame:
                    self._prefer_ddagrab = False
                    self._renegotiate = True
                    self._log("ddagrab 流无数据，已自动回退 gdigrab 抓屏")
                    return
                err_txt = self._proc.stderr.read().decode("utf-8", errors="ignore") if self._proc.stderr else ""
                if "error 5" in err_txt.lower() or "access denied" in err_txt.lower():
                    raise RuntimeError("桌面采集被系统拒绝（请确认已解锁 Windows 桌面而非处于锁屏状态）")
                raise RuntimeError(f"ffmpeg 流提前结束 ({rc}): {err_txt.strip()[:200]}")
            now = time.monotonic()
            if now - last_clock >= 2.0 and self._sock:
                last_clock = now
                clk = struct.pack("<q", time.monotonic_ns())
                try:
                    self._sock.sendto(pack_packet(TYPE_CLOCK, 0, False, clk), (self.host_ip, PORT_STREAM))
                except OSError:
                    pass
            if self._standby:
                # 待机状态仍抽空 stdout 防 FFmpeg 管道阻塞，但不发视频 UDP，极低空口占用
                stream_buf.clear()
            else:
                if self._force_idr.is_set():
                    self._force_idr.clear()
                stream_buf.extend(chunk)
                for au, is_key in split_annexb_frames(stream_buf, codec=codec):
                    pts_ms = int((time.monotonic() - t0) * 1000)
                    self._send_frame(au, pts_ms, is_key)
                    sent_any_frame = True
                    self._sent_frames += 1

            if now - last_stat >= 1.0:
                dt = now - last_stat
                fps_now = self._sent_frames / max(dt, 0.001)
                self._sent_frames = 0
                last_stat = now
                if self.on_stats:
                    self.on_stats({
                        "connected": True,
                        "peer": resp.get("name", self.host_ip),
                        "width": out_w,
                        "height": out_h,
                        "fps": fps_now,
                        "encoder": enc,
                        "rtt_ms": self._rtt_ms,
                        "standby": self._standby,
                        "nack_resent": self._nack_resent,
                    })

    def _send_frame(self, data: bytes, pts_ms: int, key: bool) -> None:
        if not self._sock or not data or len(data) > MAX_FRAME:
            return
        total = len(data)
        frags = (total + MAX_FRAGMENT - 1) // MAX_FRAGMENT
        fid = self._frame_id
        self._frame_id = (self._frame_id + 1) & 0x7FFFFFFF

        with self._history_lock:
            self._history[fid] = (data, frags, key, pts_ms)
            self._history_order.append(fid)
            if len(self._history_order) > 4:
                old = self._history_order.pop(0)
                self._history.pop(old, None)

        stride = FEC_INTERLEAVE_STRIDE if frags >= 16 else (2 if frags >= 6 else 1)
        super_size = FEC_GROUP * stride
        base = 0
        dst = (self.host_ip, PORT_STREAM)
        while base < frags and not self._stop.is_set():
            cnt = min(super_size, frags - base)
            for i in range(cnt):
                f = base + i
                off = f * MAX_FRAGMENT
                frag_bytes = data[off: off + MAX_FRAGMENT]
                vh = struct.pack("<IHHI", fid, f, frags, pts_ms & 0xFFFFFFFF)
                self._sock.sendto(pack_packet(TYPE_VIDEO, self._next_seq(), key, vh + frag_bytes), dst)
            if self.enable_fec and cnt >= 2:
                bstride = max(1, min(stride, cnt // 2))
                for phase in range(bstride):
                    g_start = base + phase
                    indices = list(range(g_start, base + cnt, bstride))
                    if len(indices) >= 2:
                        max_len = 0
                        len_xor = 0
                        for k in indices:
                            n = min(MAX_FRAGMENT, total - k * MAX_FRAGMENT)
                            if n > max_len:
                                max_len = n
                            len_xor ^= n
                        parity = bytearray(max_len)
                        for k in indices:
                            koff = k * MAX_FRAGMENT
                            n = min(MAX_FRAGMENT, total - koff)
                            for b in range(n):
                                parity[b] ^= data[koff + b]
                        fh = struct.pack("<IHHHIH", fid, g_start, len(indices), frags, pts_ms & 0xFFFFFFFF, len_xor)
                        self._sock.sendto(
                            pack_packet(TYPE_VIDEO_FEC, self._next_seq(), key, fh + bytes(parity), rsv=bstride),
                            dst,
                        )
            base += cnt

    def _rx_loop(self) -> None:
        buf = bytearray(4096)
        while not self._stop.is_set() and self._sock:
            try:
                n, addr = self._sock.recvfrom_into(buf)
            except socket.timeout:
                continue
            except ConnectionResetError:
                continue
            except OSError:
                break
            parsed = parse_packet(buf, n)
            if not parsed:
                continue
            pkt_type, _seq, _key, _rsv, payload = parsed
            if pkt_type == TYPE_CLOCK and len(payload) >= 8:
                t1 = struct.unpack_from("<q", payload, 0)[0]
                if t1 > 0:
                    self._rtt_ms = (time.monotonic_ns() - t1) / 1e6
            elif pkt_type == TYPE_CTRL and payload:
                cmd = payload[0]
                if cmd == CTRL_STANDBY and not self._standby:
                    self._standby = True
                    self._log("显示端已切换至其他主机，PC 推流进入低功耗待机")
                elif cmd == CTRL_ACTIVE and self._standby:
                    self._standby = False
                    self._force_idr.set()
                    self._log("显示端已切回电脑画面，已恢复推流")
                elif cmd == CTRL_RENEGOTIATE:
                    self._renegotiate = True
                    if self._proc:
                        self._proc.terminate()
            elif pkt_type == TYPE_NACK:
                req = parse_nack(payload)
                if req and self._sock:
                    fid, frags = req
                    with self._history_lock:
                        item = self._history.get(fid)
                    if item:
                        data, total_frags, key, pts = item
                        for f in frags:
                            if 0 <= f < total_frags:
                                off = f * MAX_FRAGMENT
                                chunk = data[off: off + MAX_FRAGMENT]
                                vh = struct.pack("<IHHI", fid, f, total_frags, pts & 0xFFFFFFFF)
                                try:
                                    self._sock.sendto(
                                        pack_packet(TYPE_VIDEO, self._next_seq(), key, vh + chunk),
                                        (self.host_ip, PORT_STREAM),
                                    )
                                    self._nack_resent += 1
                                except OSError:
                                    pass

    def _cleanup_session(self) -> None:
        if self._proc is not None:
            try:
                self._proc.terminate()
                self._proc.wait(timeout=1.5)
            except Exception:
                pass
            self._proc = None
        if self._sock is not None:
            try:
                self._sock.close()
            except OSError:
                pass
            self._sock = None

    def stop(self) -> None:
        self._stop.set()
        self._cleanup_session()
