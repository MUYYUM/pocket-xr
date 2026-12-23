# PC Wireless Streamer (Windows · PySide6 + PyAV)

Bidirectional wireless streaming companion tools compatible with Pocket XR's `Wire` / `LinkSession` / `LanDiscovery` protocol (`MAGIC=0x5847`, UDP discovery on port `9945`).

Windows 端双向无线串流辅助工具（兼容 Pocket XR 协议，支持局域网自动发现与多主机切换）。

## Included Files

- `pocketxr_proto.py` — Core protocol library (`FrameAssembler`, interleaved XOR FEC, selective NACK, RFC 2198 Opus RED, `MultiHostDisplayReceiver`, `PcHostStreamer` via FFmpeg `gdigrab` with NVENC/QSV/AMF/x264 fallback, LAN discovery).
- `pocketxr_desktop.py` — PySide6 GUI client with two tabs:
  - **Display (接收显示端)**: Receives Android host video (H.265 incl. 10-bit / H.264) & Opus RED audio, SBS/2D crop preview, simulated mouse-drag head tracking (`TYPE_IMU`), multi-host switching.
  - **Host (电脑推流端)**: Streams Windows desktop to Android / GOOVIS D4 Lite / phone display hosts with FEC, NACK, standby pause (`CTRL_STANDBY`/`CTRL_ACTIVE`), and clock sync.
- `start_pocketxr_desktop.bat` — Windows launcher.
- `test_pocketxr_proto.py` — Protocol regression tests.

## Quick Start

```powershell
pip install PySide6 av
.\start_pocketxr_desktop.bat
```

## Protocol Tests

```powershell
python test_pocketxr_proto.py
```

## License

GPL-3.0 (same as Pocket XR).
