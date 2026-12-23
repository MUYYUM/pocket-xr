"""
Pocket XR Desktop 1.8.0 (Windows PySide6 + PyAV 双向串流客户端)
- 标签页 1「显示端（接收手机画面与音频）」：
  自动开启 9945 局域网广播让一加 11 秒连；支持多台主机并发接入与一键切源；
  PyAV 低延迟硬/软解 H.265 (含 10-bit) / H.264、支持 3D SBS / 左眼 2D / 右眼 2D 裁切预览、
  QtMultimedia + PyAV Opus RED 无损防丢音频播放、鼠标拖拽模拟头动 (TYPE_IMU) 与一键回正/全屏/录流保存。
- 标签页 2「推流主机（把电脑屏幕推给 GOOVIS D4 Lite / 手机）」：
  自动扫描局域网 9945 显示端（含 GOOVIS D4 Lite / Edge S Pro）并支持手动填 IP；
  FFmpeg gdigrab 桌面硬编推流（自动择优 NVENC/QSV/AMF/x264），完整响应多源切换待机/激活与 NACK 补包。
"""

from __future__ import annotations

import os
import queue
import socket
import sys
import threading
import time
from typing import Optional

import av
from PySide6 import QtCore, QtGui, QtMultimedia, QtWidgets

import pocketxr_proto as proto


class VideoDecoderThread(QtCore.QObject):
    frame_ready = QtCore.Signal(QtGui.QImage)
    log_msg = QtCore.Signal(str)

    def __init__(self) -> None:
        super().__init__()
        self._q: queue.Queue[tuple[bytes, str]] = queue.Queue(maxsize=2)
        self._stop = False
        self._codec_name = ""
        self._ctx: Optional[av.CodecContext] = None
        self._record_file = None
        self._record_lock = threading.Lock()
        self._worker = threading.Thread(target=self._run, name="pc-av-dec", daemon=True)
        self._worker.start()

    def set_record_path(self, path: Optional[str]) -> None:
        with self._record_lock:
            if self._record_file is not None:
                try:
                    self._record_file.close()
                except OSError:
                    pass
                self._record_file = None
            if path:
                self._record_file = open(path, "wb")
                self.log_msg.emit(f"开始录制编码码流至: {path}")

    def enqueue(self, data: bytes, codec: str) -> None:
        if self._stop:
            return
        with self._record_lock:
            if self._record_file is not None:
                try:
                    self._record_file.write(data)
                except OSError:
                    pass
        if self._q.full():
            try:
                self._q.get_nowait()
            except queue.Empty:
                pass
        try:
            self._q.put_nowait((data, codec))
        except queue.Full:
            pass

    def _open_codec(self, codec: str) -> None:
        av_name = "hevc" if codec == "hevc" else "h264"
        ctx = av.CodecContext.create(av_name, "r")
        ctx.flags |= av.codec.context.Flags.LOW_DELAY
        ctx.thread_type = "SLICE"
        ctx.thread_count = 4
        ctx.open()
        self._ctx = ctx
        self._codec_name = codec

    def _run(self) -> None:
        while not self._stop:
            try:
                data, codec = self._q.get(timeout=0.2)
            except queue.Empty:
                continue
            try:
                if self._ctx is None or self._codec_name != codec:
                    self._open_codec(codec)
                assert self._ctx is not None
                pkt = av.Packet(data)
                for frame in self._ctx.decode(pkt):
                    rgb = frame.to_ndarray(format="rgb24")
                    h, w, _ = rgb.shape
                    img = QtGui.QImage(rgb.data, w, h, w * 3, QtGui.QImage.Format.Format_RGB888).copy()
                    self.frame_ready.emit(img)
            except Exception:
                pass

    def stop(self) -> None:
        self._stop = True
        self.set_record_path(None)


class AudioPlayerBridge(QtCore.QObject):
    """在 Qt 主线程持有 QAudioSink，安全播放来自后台 UDP 线程的 Opus RED / PCM 48kHz 立体声音频。"""

    pcm_ready = QtCore.Signal(bytes)

    def __init__(self, parent: QtCore.QObject) -> None:
        super().__init__(parent)
        self.enabled = True
        self._opus_ctx = None
        self._resampler = None
        self._prev_seq: Optional[int] = None
        self._sink: Optional[QtMultimedia.QAudioSink] = None
        self._io = None
        self.pcm_ready.connect(self._write_pcm, QtCore.Qt.ConnectionType.QueuedConnection)
        self._init_audio()

    def _init_audio(self) -> None:
        fmt = QtMultimedia.QAudioFormat()
        fmt.setSampleRate(proto.AUDIO_SAMPLE_RATE)
        fmt.setChannelCount(proto.AUDIO_CHANNELS)
        fmt.setSampleFormat(QtMultimedia.QAudioFormat.SampleFormat.Int16)
        try:
            self._sink = QtMultimedia.QAudioSink(fmt, self)
            self._sink.setBufferSize(proto.AUDIO_SAMPLE_RATE * 4 // 5)
            self._io = self._sink.start()
        except Exception:
            self._sink = None
            self._io = None
        try:
            ctx = av.CodecContext.create("opus", "r")
            ctx.sample_rate = proto.AUDIO_SAMPLE_RATE
            ctx.layout = "stereo"
            ctx.open()
            self._opus_ctx = ctx
            self._resampler = av.AudioResampler(format="s16", layout="stereo", rate=proto.AUDIO_SAMPLE_RATE)
        except Exception:
            self._opus_ctx = None
            self._resampler = None

    def _decode_opus(self, raw_opus: bytes) -> bytes:
        if self._opus_ctx is None or not raw_opus:
            return b""
        try:
            chunks = []
            for frame in self._opus_ctx.decode(av.Packet(raw_opus)):
                if self._resampler is not None:
                    for rframe in self._resampler.resample(frame):
                        chunks.append(bytes(rframe.planes[0]))
                else:
                    chunks.append(frame.to_ndarray().tobytes())
            return b"".join(chunks)
        except Exception:
            return b""

    def on_audio_packet(self, seq: int, rsv: int, payload: bytes) -> None:
        if not self.enabled:
            return
        if rsv == proto.AUDIO_FLAG_OPUS_RED:
            if self._prev_seq is not None and not (seq > self._prev_seq or (self._prev_seq - seq) > 50):
                return
            red = proto.parse_opus_red(payload)
            if not red:
                return
            cur_opus, prev_opus = red
            if self._prev_seq is not None and seq - self._prev_seq >= 2 and prev_opus:
                pcm_rec = self._decode_opus(prev_opus)
                if pcm_rec:
                    self.pcm_ready.emit(pcm_rec)
            pcm_cur = self._decode_opus(cur_opus)
            self._prev_seq = seq
            if pcm_cur:
                self.pcm_ready.emit(pcm_cur)
        elif rsv == proto.AUDIO_FLAG_OPUS:
            if self._prev_seq is None or seq > self._prev_seq or self._prev_seq - seq > 50:
                pcm = self._decode_opus(payload)
                self._prev_seq = seq
                if pcm:
                    self.pcm_ready.emit(pcm)
        elif rsv == 0:
            self.pcm_ready.emit(payload)

    @QtCore.Slot(bytes)
    def _write_pcm(self, pcm: bytes) -> None:
        if self.enabled and self._io is not None and pcm:
            self._io.write(pcm)

    def close(self) -> None:
        if self._sink is not None:
            try:
                self._sink.stop()
            except Exception:
                pass


class VideoCanvas(QtWidgets.QWidget):
    imu_drag = QtCore.Signal(float, float, float)
    pointer_event = QtCore.Signal(int, float, float, int)
    toggle_fullscreen = QtCore.Signal()
    tile_clicked = QtCore.Signal(str)

    def __init__(self) -> None:
        super().__init__()
        self._img: Optional[QtGui.QImage] = None
        self._multi_view = True
        self._tiles: dict[str, tuple[str, QtGui.QImage, bool]] = {}
        self._tile_rects: list[tuple[str, QtCore.QRect]] = []
        self._single_draw_rect = QtCore.QRect()
        self._view_mode = "sbs"  # "sbs" | "left" | "right"
        self._pointer_mode = False
        self._active_ip: Optional[str] = None
        self._dragging = False
        self._last_pos = QtCore.QPoint()
        self.setMinimumSize(640, 360)
        self.setMouseTracking(True)
        self.setStyleSheet("background-color: #080C12;")

    def set_pointer_mode(self, enabled: bool) -> None:
        self._pointer_mode = enabled
        self.setCursor(QtCore.Qt.CursorShape.CrossCursor if enabled else QtCore.Qt.CursorShape.ArrowCursor)

    def set_view_mode(self, mode: str) -> None:
        self._view_mode = mode
        self.update()

    def set_multi_view(self, enabled: bool) -> None:
        self._multi_view = enabled
        self.update()

    @QtCore.Slot(QtGui.QImage)
    def set_frame(self, img: QtGui.QImage) -> None:
        self._img = img
        self.update()

    @QtCore.Slot(str, str, QtGui.QImage, bool)
    def set_tile_frame(self, ip: str, name: str, img: QtGui.QImage, is_active: bool) -> None:
        self._tiles[ip] = (name, img, is_active)
        self.update()

    def sync_tiles(self, active_ips: set[str], active_ip: Optional[str]) -> None:
        stale = [ip for ip in self._tiles if ip not in active_ips]
        for ip in stale:
            self._tiles.pop(ip, None)
        for ip, (name, img, _act) in list(self._tiles.items()):
            self._tiles[ip] = (name, img, ip == active_ip)
        self._active_ip = active_ip
        self.update()

    def _compute_tile_rects(self, count: int) -> list[QtCore.QRect]:
        w, h = max(1, self.width()), max(1, self.height())
        pad, gap = 16, 12
        if count == 1:
            tw = min(w - pad * 2, int((h - pad * 2) * 16 / 9))
            th = int(tw * 9 / 16)
            return [QtCore.QRect((w - tw) // 2, (h - th) // 2, tw, th)]
        cols = 2
        rows = 1 if count == 2 else 2
        cell_w = max(120, (w - pad * 2 - gap * (cols - 1)) // cols)
        cell_h = max(80, (h - pad * 2 - gap * (rows - 1)) // rows)
        tw = min(cell_w, int(cell_h * 16 / 9))
        th = int(tw * 9 / 16)
        grid_h = rows * th + (rows - 1) * gap
        y0 = (h - grid_h) // 2
        rects: list[QtCore.QRect] = []
        for idx in range(count):
            r = idx // 2
            c = idx % 2
            if count == 3 and r == 1:
                x = (w - tw) // 2
            else:
                row_w = 2 * tw + gap
                x0 = (w - row_w) // 2
                x = x0 + c * (tw + gap)
            y = y0 + r * (th + gap)
            rects.append(QtCore.QRect(x, y, tw, th))
        return rects

    def _source_rect(self, img: QtGui.QImage) -> QtCore.QRect:
        iw, ih = img.width(), img.height()
        if iw >= ih * 2 and self._view_mode == "left":
            return QtCore.QRect(0, 0, iw // 2, ih)
        if iw >= ih * 2 and self._view_mode == "right":
            return QtCore.QRect(iw // 2, 0, iw // 2, ih)
        return QtCore.QRect(0, 0, iw, ih)

    def paintEvent(self, event: QtGui.QPaintEvent) -> None:
        painter = QtGui.QPainter(self)
        painter.fillRect(self.rect(), QtGui.QColor("#080C12"))
        painter.setRenderHint(QtGui.QPainter.RenderHint.Antialiasing, True)
        painter.setRenderHint(QtGui.QPainter.RenderHint.SmoothPixmapTransform, True)

        if self._multi_view and self._tiles:
            items = list(self._tiles.items())[:4]
            rects = self._compute_tile_rects(len(items))
            self._tile_rects = [(items[i][0], rects[i]) for i in range(len(items))]
            for i, (ip, (name, img, is_active)) in enumerate(items):
                r = rects[i]
                path = QtGui.QPainterPath()
                path.addRoundedRect(QtCore.QRectF(r), 12.0, 12.0)
                painter.save()
                painter.setClipPath(path)
                painter.drawImage(r, img, self._source_rect(img))
                painter.restore()
                pen = QtGui.QPen(QtGui.QColor("#2DD4BF" if is_active else "#263449"), 2.5 if is_active else 1.2)
                painter.setPen(pen)
                painter.drawRoundedRect(QtCore.QRectF(r), 12.0, 12.0)
                pill_w = min(r.width() - 20, 260)
                pill = QtCore.QRectF(r.x() + 10, r.y() + 8, pill_w, 24)
                painter.fillRect(pill, QtGui.QColor(16, 23, 34, 215))
                painter.setPen(QtGui.QColor("#99F6E4" if is_active else "#E2E8F0"))
                painter.drawText(pill, QtCore.Qt.AlignmentFlag.AlignCenter, f"{'★ ' if is_active else ''}{name}")
            return

        self._tile_rects = []
        if self._img is None or self._img.isNull():
            painter.setPen(QtGui.QColor("#64748B"))
            painter.drawText(
                self.rect(),
                QtCore.Qt.AlignmentFlag.AlignCenter,
                "等待手机推流接入…\n一加 11 / Edge S Pro 打开「无线串流主机」点击下方出现的本电脑，或手动输入本机 IP",
            )
            return
        src = self._source_rect(self._img)
        target_size = src.size().scaled(self.size(), QtCore.Qt.AspectRatioMode.KeepAspectRatio)
        x = (self.width() - target_size.width()) // 2
        y = (self.height() - target_size.height()) // 2
        self._single_draw_rect = QtCore.QRect(x, y, target_size.width(), target_size.height())
        painter.drawImage(self._single_draw_rect, self._img, src)

    def _norm_pos(self, pos: QtCore.QPoint) -> Optional[tuple[float, float]]:
        target: Optional[QtCore.QRect] = None
        if self._multi_view and self._tile_rects:
            for ip, r in self._tile_rects:
                if ip == self._active_ip or target is None:
                    target = r
        elif not self._single_draw_rect.isEmpty():
            target = self._single_draw_rect
        if target is None or target.width() <= 0 or target.height() <= 0:
            w, h = max(1, self.width()), max(1, self.height())
            return max(0.0, min(1.0, pos.x() / w)), max(0.0, min(1.0, pos.y() / h))
        nx = (pos.x() - target.x()) / target.width()
        ny = (pos.y() - target.y()) / target.height()
        if not self._multi_view and self._view_mode == "sbs" and self._img is not None and self._img.width() >= self._img.height() * 2:
            nx = (nx * 2.0) % 1.0 if 0.0 <= nx <= 1.0 else nx
        return max(0.0, min(1.0, nx)), max(0.0, min(1.0, ny))

    def mousePressEvent(self, event: QtGui.QMouseEvent) -> None:
        pos = event.position().toPoint()
        if self._multi_view:
            for ip, rect in self._tile_rects:
                if rect.contains(pos) and ip != self._active_ip:
                    self.tile_clicked.emit(ip)
                    break
        if self._pointer_mode:
            pt = self._norm_pos(pos)
            if pt is not None:
                if event.button() == QtCore.Qt.MouseButton.RightButton:
                    self.pointer_event.emit(proto.PTR_RIGHT_CLICK, pt[0], pt[1], 2)
                elif event.button() == QtCore.Qt.MouseButton.LeftButton:
                    self.pointer_event.emit(proto.PTR_DOWN, pt[0], pt[1], 1)
            return
        if event.button() == QtCore.Qt.MouseButton.LeftButton:
            self._dragging = True
            self._last_pos = pos

    def mouseMoveEvent(self, event: QtGui.QMouseEvent) -> None:
        pos = event.position().toPoint()
        if self._pointer_mode:
            pt = self._norm_pos(pos)
            if pt is not None:
                btns = 1 if (event.buttons() & QtCore.Qt.MouseButton.LeftButton) else 0
                self.pointer_event.emit(proto.PTR_MOVE_ABS, pt[0], pt[1], btns)
            return
        if self._dragging:
            dx = pos.x() - self._last_pos.x()
            dy = pos.y() - self._last_pos.y()
            self._last_pos = pos
            self.imu_drag.emit(dy * 0.04, -dx * 0.04, 0.0)

    def mouseReleaseEvent(self, event: QtGui.QMouseEvent) -> None:
        if self._pointer_mode and event.button() == QtCore.Qt.MouseButton.LeftButton:
            pt = self._norm_pos(event.position().toPoint())
            if pt is not None:
                self.pointer_event.emit(proto.PTR_UP, pt[0], pt[1], 0)
        self._dragging = False

    def wheelEvent(self, event: QtGui.QWheelEvent) -> None:
        if self._pointer_mode:
            delta = event.angleDelta()
            self.pointer_event.emit(proto.PTR_SCROLL, float(delta.x()), float(delta.y()), 0)
            event.accept()
            return
        super().wheelEvent(event)

    def mouseDoubleClickEvent(self, event: QtGui.QMouseEvent) -> None:
        if not self._pointer_mode:
            self.toggle_fullscreen.emit()


class PocketXrDesktopWindow(QtWidgets.QMainWindow):
    hosts_sig = QtCore.Signal(list, object)
    rx_stats_sig = QtCore.Signal(dict)
    rx_log_sig = QtCore.Signal(str)
    slot_frame_sig = QtCore.Signal(str, str, str, bytes)
    tx_peers_sig = QtCore.Signal(list)
    tx_stats_sig = QtCore.Signal(dict)
    tx_log_sig = QtCore.Signal(str)

    def __init__(self) -> None:
        super().__init__()
        self.setWindowTitle("Pocket XR Desktop 2.4.0 · 电脑多屏显示 / 鼠标控主机 / 桌面推流")
        self.resize(1180, 760)
        self._apply_theme()

        self._tabs = QtWidgets.QTabWidget()
        self.setCentralWidget(self._tabs)

        # Shared managers
        self._dec_thread = VideoDecoderThread()
        self._slot_decoders: dict[str, VideoDecoderThread] = {}
        self._slot_names: dict[str, str] = {}
        self._active_ip: Optional[str] = None
        self._audio = AudioPlayerBridge(self)
        self._receiver: Optional[proto.MultiHostDisplayReceiver] = None
        self._bcast: Optional[proto.LanDiscoveryBroadcaster] = None
        self._scanner: Optional[proto.LanDiscoveryScanner] = None
        self._streamer: Optional[proto.PcHostStreamer] = None

        self._build_receiver_tab()
        self._build_host_tab()
        self._connect_signals()
        self._start_background_services()

    def _apply_theme(self) -> None:
        self.setStyleSheet("""
            QMainWindow, QWidget { background-color: #080C12; color: #F1F5F9; font-family: 'Segoe UI', 'Microsoft YaHei UI'; }
            QTabWidget::pane { background-color: #0E141D; border: 1px solid #223044; border-radius: 10px; }
            QTabBar::tab { background: #101722; color: #94A3B8; padding: 10px 18px; border: 1px solid #1C2738; border-bottom: none; border-top-left-radius: 8px; border-top-right-radius: 8px; margin-right: 4px; }
            QTabBar::tab:selected { background: #131B29; color: #F8FAFC; border-color: #263449; font-weight: bold; }
            QPushButton { background-color: #161F2E; border: 1px solid #263449; border-radius: 8px; padding: 7px 14px; color: #E2E8F0; }
            QPushButton:hover { background-color: #1E293B; border-color: #38BDF8; }
            QPushButton:checked { background-color: #122E32; border-color: #2DD4BF; color: #99F6E4; font-weight: bold; }
            QPushButton#PrimaryBtn { background-color: #2563EB; border: 1px solid #3B82F6; color: #FFFFFF; font-weight: bold; }
            QPushButton#PrimaryBtn:hover { background-color: #1D4ED8; }
            QComboBox, QLineEdit { background-color: #0B1018; border: 1px solid #223044; border-radius: 8px; padding: 6px 10px; color: #F1F5F9; }
            QComboBox:focus, QLineEdit:focus { border-color: #2DD4BF; }
            QPlainTextEdit { background-color: #0B1018; border: 1px solid #1C2738; border-radius: 8px; color: #94A3B8; font-size: 12px; }
            QCheckBox { color: #CBD5E1; spacing: 6px; }
        """)

    def _build_receiver_tab(self) -> None:
        tab = QtWidgets.QWidget()
        layout = QtWidgets.QVBoxLayout(tab)
        layout.setContentsMargins(12, 12, 12, 12)
        layout.setSpacing(8)

        ips = ", ".join(proto.get_local_ipv4s()) or "127.0.0.1"
        top_bar = QtWidgets.QHBoxLayout()
        top_bar.addWidget(QtWidgets.QLabel(f"本机 IP: {ips}  |  TCP 9943 · UDP 9944"))
        top_bar.addStretch()

        self._view_combo = QtWidgets.QComboBox()
        self._view_combo.addItems(["3D SBS 全景", "2D 左眼裁切", "2D 右眼裁切"])
        self._view_combo.currentIndexChanged.connect(self._on_view_mode_changed)
        top_bar.addWidget(QtWidgets.QLabel("视角:"))
        top_bar.addWidget(self._view_combo)

        self._multi_btn = QtWidgets.QPushButton("多屏同屏: 开")
        self._multi_btn.setCheckable(True)
        self._multi_btn.setChecked(True)
        self._multi_btn.clicked.connect(self._toggle_multi_view)
        top_bar.addWidget(self._multi_btn)

        recenter_btn = QtWidgets.QPushButton("回正视角 (R)")
        recenter_btn.clicked.connect(lambda: self._receiver and self._receiver.send_recenter())
        top_bar.addWidget(recenter_btn)

        self._imu_btn = QtWidgets.QPushButton("头追: 开")
        self._imu_btn.setCheckable(True)
        self._imu_btn.setChecked(True)
        self._imu_btn.clicked.connect(self._toggle_imu)
        top_bar.addWidget(self._imu_btn)

        refresh_btn = QtWidgets.QPushButton("刷新画面")
        refresh_btn.clicked.connect(self._refresh_all_hosts)
        top_bar.addWidget(refresh_btn)

        self._ptr_btn = QtWidgets.QPushButton("鼠标控主机: 关")
        self._ptr_btn.setCheckable(True)
        self._ptr_btn.clicked.connect(self._toggle_pointer_mode)
        top_bar.addWidget(self._ptr_btn)

        dock_btn = QtWidgets.QPushButton("主机Dock")
        dock_btn.clicked.connect(lambda: self._receiver and self._receiver.send_pointer(proto.PTR_DOCK))
        top_bar.addWidget(dock_btn)

        dex_btn = QtWidgets.QPushButton("主机DeX")
        dex_btn.clicked.connect(lambda: self._receiver and self._receiver.send_pointer(proto.PTR_DESKTOP_MODE))
        top_bar.addWidget(dex_btn)

        self._audio_btn = QtWidgets.QPushButton("音频: 开")
        self._audio_btn.setCheckable(True)
        self._audio_btn.setChecked(True)
        self._audio_btn.clicked.connect(self._toggle_audio)
        top_bar.addWidget(self._audio_btn)

        self._rec_btn = QtWidgets.QPushButton("录流保存")
        self._rec_btn.setCheckable(True)
        self._rec_btn.clicked.connect(self._toggle_record)
        top_bar.addWidget(self._rec_btn)

        fs_btn = QtWidgets.QPushButton("全屏 (F11)")
        fs_btn.clicked.connect(self._toggle_fullscreen)
        top_bar.addWidget(fs_btn)
        layout.addLayout(top_bar)

        self._hosts_bar = QtWidgets.QHBoxLayout()
        self._hosts_bar.addWidget(QtWidgets.QLabel("接入主机:"))
        self._hosts_placeholder = QtWidgets.QLabel("暂无接入（可同时接入多台手机/设备并点击切换）")
        self._hosts_placeholder.setStyleSheet("color: #7E8C9E;")
        self._hosts_bar.addWidget(self._hosts_placeholder)
        self._hosts_bar.addStretch()
        layout.addLayout(self._hosts_bar)

        self._canvas = VideoCanvas()
        layout.addWidget(self._canvas, stretch=1)

        self._rx_status = QtWidgets.QLabel("等待连接… | 支持 mouse 拖拽模拟转头 IMU")
        self._rx_status.setStyleSheet("color: #2DD4BF; padding: 4px 2px;")
        layout.addWidget(self._rx_status)

        self._rx_log = QtWidgets.QPlainTextEdit()
        self._rx_log.setReadOnly(True)
        self._rx_log.setMaximumHeight(90)
        layout.addWidget(self._rx_log)

        self._tabs.addTab(tab, "显示端（接收手机画面）")

    def _build_host_tab(self) -> None:
        tab = QtWidgets.QWidget()
        layout = QtWidgets.QVBoxLayout(tab)
        layout.setContentsMargins(16, 16, 16, 16)
        layout.setSpacing(10)

        encs = proto.probe_pc_encoders()
        enc_txt = ", ".join(encs[:4]) if encs else "未检测到 ffmpeg (请安装 ffmpeg)"
        layout.addWidget(QtWidgets.QLabel(f"可用 FFmpeg 桌面编码器: {enc_txt}"))

        form = QtWidgets.QGridLayout()
        form.addWidget(QtWidgets.QLabel("目标显示端 IP (GOOVIS D4 Lite / 手机):"), 0, 0)
        self._tx_ip = QtWidgets.QLineEdit()
        self._tx_ip.setPlaceholderText("例如 192.168.1.50（下方局域网列表可一键填入）")
        form.addWidget(self._tx_ip, 0, 1, 1, 3)

        form.addWidget(QtWidgets.QLabel("推流分辨率:"), 1, 0)
        self._tx_res = QtWidgets.QComboBox()
        self._tx_res.addItems([
            "自动匹配显示端（多屏 1080p / 单屏 3D）",
            "1920×1080 (2D 桌面)",
            "3840×1080 (3D 眼镜双目同屏 · 防左右劈半)",
            "3840×1080 (原生 SBS 3D 源直通)",
        ])
        form.addWidget(self._tx_res, 1, 1)

        form.addWidget(QtWidgets.QLabel("目标帧率 / 码率:"), 1, 2)
        rate_row = QtWidgets.QHBoxLayout()
        self._tx_fps = QtWidgets.QComboBox()
        self._tx_fps.addItems(["60 fps", "30 fps"])
        self._tx_mbps = QtWidgets.QComboBox()
        self._tx_mbps.addItems(["20 Mbps", "35 Mbps", "12 Mbps"])
        self._tx_hevc = QtWidgets.QCheckBox("优先 HEVC")
        self._tx_hevc.setChecked(True)
        rate_row.addWidget(self._tx_fps)
        rate_row.addWidget(self._tx_mbps)
        rate_row.addWidget(self._tx_hevc)
        form.addLayout(rate_row, 1, 3)
        layout.addLayout(form)

        layout.addWidget(QtWidgets.QLabel("局域网自动发现的显示端（GOOVIS D4 Lite / Edge S Pro / 手机）:"))
        self._peer_btns_box = QtWidgets.QHBoxLayout()
        self._peer_empty = QtWidgets.QLabel("扫描 UDP 9945 中…")
        self._peer_empty.setStyleSheet("color: #7E8C9E;")
        self._peer_btns_box.addWidget(self._peer_empty)
        self._peer_btns_box.addStretch()
        layout.addLayout(self._peer_btns_box)

        ctrl_row = QtWidgets.QHBoxLayout()
        self._tx_start_btn = QtWidgets.QPushButton("开始推流电脑桌面")
        self._tx_start_btn.setObjectName("PrimaryBtn")
        self._tx_start_btn.clicked.connect(self._start_pc_stream)
        self._tx_stop_btn = QtWidgets.QPushButton("停止推流")
        self._tx_stop_btn.setEnabled(False)
        self._tx_stop_btn.clicked.connect(self._stop_pc_stream)
        ctrl_row.addWidget(self._tx_start_btn)
        ctrl_row.addWidget(self._tx_stop_btn)
        ctrl_row.addStretch()
        layout.addLayout(ctrl_row)

        self._tx_status = QtWidgets.QLabel("推流状态：未启动")
        self._tx_status.setStyleSheet("color: #2DD4BF;")
        layout.addWidget(self._tx_status)

        self._tx_log = QtWidgets.QPlainTextEdit()
        self._tx_log.setReadOnly(True)
        layout.addWidget(self._tx_log, stretch=1)

        self._tabs.addTab(tab, "推流主机（电脑 → 眼镜盒子）")

    def _connect_signals(self) -> None:
        self._dec_thread.frame_ready.connect(self._canvas.set_frame)
        self._dec_thread.log_msg.connect(self._append_rx_log)
        self._canvas.imu_drag.connect(self._on_canvas_imu_drag)
        self._canvas.pointer_event.connect(self._on_canvas_pointer_event)
        self._canvas.toggle_fullscreen.connect(self._toggle_fullscreen)
        self._canvas.tile_clicked.connect(lambda ip: self._receiver and self._receiver.switch_host(ip))

        self.hosts_sig.connect(self._render_hosts)
        self.rx_stats_sig.connect(self._render_rx_stats)
        self.rx_log_sig.connect(self._append_rx_log)
        self.slot_frame_sig.connect(self._enqueue_slot_frame)
        self.tx_peers_sig.connect(self._render_discovered_peers)
        self.tx_stats_sig.connect(self._render_tx_stats)
        self.tx_log_sig.connect(self._append_tx_log)

    def _start_background_services(self) -> None:
        host_label = f"{socket.gethostname()} (PC)"
        self._receiver = proto.MultiHostDisplayReceiver(
            device_name=host_label,
            multi_view=True,
            on_frame=self._on_single_frame,
            on_slot_frame=lambda ip, name, codec, d: self.slot_frame_sig.emit(ip, name, codec, d),
            on_audio=self._audio.on_audio_packet,
            on_hosts=lambda hs, act: self.hosts_sig.emit(hs, act),
            on_stats=lambda st: self.rx_stats_sig.emit(st),
            on_log=lambda m: self.rx_log_sig.emit(m),
        )
        self._receiver.start()

        self._bcast = proto.LanDiscoveryBroadcaster(
            lambda: (host_label, 1920 if (hasattr(self, "_multi_btn") and self._multi_btn.isChecked()) else 3840, 1080, True),
        )
        self._bcast.start()

        self._scanner = proto.LanDiscoveryScanner(lambda peers: self.tx_peers_sig.emit(peers))
        self._scanner.start()

    @QtCore.Slot(int)
    def _on_view_mode_changed(self, idx: int) -> None:
        self._canvas.set_view_mode(["sbs", "left", "right"][idx])

    @QtCore.Slot(float, float, float)
    def _on_canvas_imu_drag(self, gx: float, gy: float, gz: float) -> None:
        if hasattr(self, "_imu_btn") and not self._imu_btn.isChecked():
            return
        if self._receiver:
            self._receiver.send_imu_turn(gx, gy, gz)

    @QtCore.Slot(int, float, float, int)
    def _on_canvas_pointer_event(self, action: int, x: float, y: float, buttons: int) -> None:
        if self._receiver:
            self._receiver.send_pointer(action, x, y, buttons)

    def _toggle_pointer_mode(self) -> None:
        on = self._ptr_btn.isChecked()
        self._ptr_btn.setText("鼠标控主机: 开" if on else "鼠标控主机: 关")
        self._canvas.set_pointer_mode(on)

    def _toggle_imu(self) -> None:
        on = self._imu_btn.isChecked()
        self._imu_btn.setText("头追: 开" if on else "头追: 关(0DoF)")
        if not on and self._receiver:
            self._receiver.send_recenter()

    def _refresh_all_hosts(self) -> None:
        if not self._receiver:
            return
        with self._receiver._lock:
            slots = list(self._receiver._hosts.values())
        for s in slots:
            s.seen_key = False
            s.last_idr = 0.0
            self._receiver._request_idr(s)
        self._append_rx_log("已向所有接入主机发送 IDR 刷新请求")

    def _toggle_audio(self) -> None:
        on = self._audio_btn.isChecked()
        self._audio.enabled = on
        self._audio_btn.setText(f"音频: {'开' if on else '关'}")

    def _on_single_frame(self, data: bytes, codec: str, _w: int, _h: int, _fps: int, _k: bool) -> None:
        # 多屏墙模式由每主机 _slot_decoders[ip] 独立解码；仅在未开多屏或正在录流写文件时送入 _dec_thread
        if hasattr(self, "_multi_btn") and self._multi_btn.isChecked():
            with self._dec_thread._record_lock:
                if self._dec_thread._record_file is not None:
                    try:
                        self._dec_thread._record_file.write(data)
                    except OSError:
                        pass
            return
        self._dec_thread.enqueue(data, codec)

    def _toggle_multi_view(self) -> None:
        on = self._multi_btn.isChecked()
        self._multi_btn.setText(f"多屏同屏: {'开' if on else '关'}")
        self._canvas.set_multi_view(on)
        if not on:
            for dec in self._slot_decoders.values():
                dec.stop()
            self._slot_decoders.clear()
        if self._receiver:
            self._receiver.set_multi_view(on)

    @QtCore.Slot(str, str, str, bytes)
    def _enqueue_slot_frame(self, ip: str, name: str, codec: str, data: bytes) -> None:
        self._slot_names[ip] = name
        dec = self._slot_decoders.get(ip)
        if dec is None:
            dec = VideoDecoderThread()
            dec.frame_ready.connect(lambda img, target_ip=ip: self._canvas.set_tile_frame(target_ip, self._slot_names.get(target_ip, target_ip), img, target_ip == self._active_ip))
            self._slot_decoders[ip] = dec
        dec.enqueue(data, codec)

    def _toggle_record(self) -> None:
        if self._rec_btn.isChecked():
            path, _ = QtWidgets.QFileDialog.getSaveFileName(self, "保存编码流", "pocketxr_capture.hevc", "Video (*.hevc *.h264)")
            if path:
                self._dec_thread.set_record_path(path)
                self._rec_btn.setText("停止录制")
            else:
                self._rec_btn.setChecked(False)
        else:
            self._dec_thread.set_record_path(None)
            self._rec_btn.setText("录流保存")

    def _toggle_fullscreen(self) -> None:
        if self.isFullScreen():
            self.showNormal()
        else:
            self.showFullScreen()

    def keyPressEvent(self, event: QtGui.QKeyEvent) -> None:
        if event.key() == QtCore.Qt.Key.Key_F11:
            self._toggle_fullscreen()
        elif event.key() == QtCore.Qt.Key.Key_R and self._receiver:
            self._receiver.send_recenter()
        elif event.key() == QtCore.Qt.Key.Key_Escape and self.isFullScreen():
            self.showNormal()
        else:
            super().keyPressEvent(event)

    @QtCore.Slot(list, object)
    def _render_hosts(self, hosts: list, active_ip) -> None:
        self._active_ip = active_ip
        valid_ips = {h.ip for h in hosts}
        for stale_ip in [ip for ip in self._slot_decoders if ip not in valid_ips]:
            self._slot_decoders.pop(stale_ip).stop()
        self._canvas.sync_tiles(valid_ips, active_ip)
        while self._hosts_bar.count() > 1:
            item = self._hosts_bar.takeAt(1)
            if item.widget():
                item.widget().deleteLater()
        if not hosts:
            lbl = QtWidgets.QLabel("暂无接入（可同时接入多台手机/设备并点击切换）")
            lbl.setStyleSheet("color: #7E8C9E;")
            self._hosts_bar.addWidget(lbl)
        else:
            multi_on = self._multi_btn.isChecked() if hasattr(self, "_multi_btn") else False
            for h in hosts:
                is_act = h.ip == active_ip
                tag = "★ 焦点" if is_act else ("● 同屏" if multi_on else "○ 待机")
                fps_txt = f" {h.live_fps:.0f}fps" if getattr(h, "live_fps", 0.0) > 0 else ""
                btn = QtWidgets.QPushButton(f"{tag}  {h.name} ({h.width}×{h.height}{fps_txt})")
                btn.setCheckable(True)
                btn.setChecked(is_act)
                btn.clicked.connect(lambda _chk=False, target=h.ip: self._receiver and self._receiver.switch_host(target))
                self._hosts_bar.addWidget(btn)
        self._hosts_bar.addStretch()

    @QtCore.Slot(dict)
    def _render_rx_stats(self, st: dict) -> None:
        if st.get("linked"):
            self._rx_status.setText(
                f"已连接 {st['name']} [{st['hosts']}台在线] | {st['width']}×{st['height']} "
                f"{str(st['codec']).upper()} {st['bit_depth']}bit | {st['fps']:.1f} fps | "
                f"{st['mbps']:.1f} Mbps | FEC恢复 {st['fec_rec']} | NACK补片 {st['nack_sent']}"
            )
        else:
            self._rx_status.setText("等待主机接入… | 拖拽画面可模拟头部转动，按 R 回正，按 F11 全屏")

    @QtCore.Slot(list)
    def _render_discovered_peers(self, peers: list) -> None:
        while self._peer_btns_box.count():
            item = self._peer_btns_box.takeAt(0)
            if item.widget():
                item.widget().deleteLater()
        if not peers:
            lbl = QtWidgets.QLabel("同 WiFi 下打开 D4 Lite / 手机的「无线串流显示」后将自动出现在此处")
            lbl.setStyleSheet("color: #7E8C9E;")
            self._peer_btns_box.addWidget(lbl)
        else:
            for p in peers:
                mode = "3D" if p.width >= 3840 else "2D"
                btn = QtWidgets.QPushButton(f"{p.name} ({p.ip}) · {mode} · 点击填入")
                btn.clicked.connect(lambda _c=False, ip=p.ip: self._tx_ip.setText(ip))
                self._peer_btns_box.addWidget(btn)
        self._peer_btns_box.addStretch()

    def _start_pc_stream(self) -> None:
        ip = self._tx_ip.text().strip()
        if not ip:
            self._append_tx_log("请先输入或点击选择目标显示端 IP")
            return
        self._stop_pc_stream()
        idx = self._tx_res.currentIndex()
        if idx == 0:
            w, h, sbs_dup, auto_match = 1920, 1080, True, True
        elif idx == 2:
            w, h, sbs_dup, auto_match = 3840, 1080, True, False
        elif idx == 3:
            w, h, sbs_dup, auto_match = 3840, 1080, False, False
        else:
            w, h, sbs_dup, auto_match = 1920, 1080, False, False
        fps = 30 if self._tx_fps.currentIndex() == 1 else 60
        mbps = [20, 35, 12][self._tx_mbps.currentIndex()]
        self._streamer = proto.PcHostStreamer(
            host_ip=ip,
            width=w,
            height=h,
            fps=fps,
            bitrate_mbps=mbps,
            prefer_hevc=self._tx_hevc.isChecked(),
            sbs_duplicate=sbs_dup,
            auto_match_display=auto_match,
            on_log=lambda m: self.tx_log_sig.emit(m),
            on_stats=lambda st: self.tx_stats_sig.emit(st),
        )
        self._streamer.start()
        self._tx_start_btn.setEnabled(False)
        self._tx_stop_btn.setEnabled(True)

    def _stop_pc_stream(self) -> None:
        if self._streamer is not None:
            self._streamer.stop()
            self._streamer = None
        self._tx_start_btn.setEnabled(True)
        self._tx_stop_btn.setEnabled(False)
        self._tx_status.setText("推流状态：已停止")

    @QtCore.Slot(dict)
    def _render_tx_stats(self, st: dict) -> None:
        mode_tag = " [待机中 · 对方正在看其他主机]" if st.get("standby") else ""
        self._tx_status.setText(
            f"推流至 {st.get('peer')}{mode_tag} | {st.get('width')}×{st.get('height')} | "
            f"{st.get('encoder')} | {st.get('fps', 0.0):.1f} fps | RTT {st.get('rtt_ms', 0.0):.1f} ms | "
            f"NACK补片 {st.get('nack_resent', 0)}"
        )

    @QtCore.Slot(str)
    def _append_rx_log(self, msg: str) -> None:
        self._rx_log.appendPlainText(msg)

    @QtCore.Slot(str)
    def _append_tx_log(self, msg: str) -> None:
        self._tx_log.appendPlainText(msg)

    def closeEvent(self, event: QtGui.QCloseEvent) -> None:
        self._stop_pc_stream()
        if self._bcast:
            self._bcast.stop()
        if self._scanner:
            self._scanner.stop()
        if self._receiver:
            self._receiver.stop()
        for dec in self._slot_decoders.values():
            dec.stop()
        self._slot_decoders.clear()
        self._dec_thread.stop()
        self._audio.close()
        super().closeEvent(event)


def main() -> int:
    app = QtWidgets.QApplication(sys.argv)
    win = PocketXrDesktopWindow()
    win.show()
    return app.exec()


if __name__ == "__main__":
    raise SystemExit(main())
