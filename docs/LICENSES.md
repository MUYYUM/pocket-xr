# Third party notices

Pocket XR is written from scratch. It contains no code from XREAL's apps or SDK, or from any other proprietary
software. GPL and unlicensed projects listed in `docs/SPATIAL.md` were read as references only; nothing from them is
in this repository. The one exception is Moonlight's streaming code for PC screens (below), which is GPLv3, the same
licence as Pocket XR, and is included with its notices.

## Libraries (Maven, from google() and mavenCentral())

- AndroidX, Jetpack Compose: Apache License 2.0.
- MediaPipe Tasks Vision (`com.google.mediapipe:tasks-vision`): Apache License 2.0.
- Shizuku API and provider (`dev.rikka.shizuku`): Apache License 2.0.
- Conscrypt (`org.conscrypt:conscrypt-android`), by Google: Apache License 2.0. The TLS 1.3 provider the built-in shell
  helper's ADB pairing needs (unreleased, stage 1).
- LiteRT (`com.google.ai.edge.litert:litert`), by Google: Apache License 2.0. The app depends on it from Maven to run
  the hand models on the phone's NPU when they are present.
- MediaPipe hand models, by Google: Apache License 2.0. The hand landmarker (`hand_landmarker.task`) is not in the
  repository; the app downloads it from Google's model storage on first use. The versions compiled for the Galaxy Z
  Flip 7's NPU (and the LiteRT build that runs them) are not in the public repository yet; without them hand tracking
  runs MediaPipe on the GPU or CPU. The official GitHub release APK includes them (docs/RELEASE.md); the Google Play
  build does not.

## Moonlight (PC screens)

- moonlight-common-c (https://github.com/moonlight-stream/moonlight-common-c, at 874ac95, with its `enet` and
  `nanors` submodules) and part of moonlight-android (https://github.com/moonlight-stream/moonlight-android, at
  b48494c): its native core (`simplejni.c`, `callbacks.c`, `minisdl`) in `app/src/main/cpp/moonlight`, and its Java
  stream, crypto, audio and keyboard code in `app/src/moonlight/java/com/limelight`, with the changes listed in that
  folder's README. GNU General Public License v3.0, Copyright the Moonlight Game Streaming Project
  (`app/src/main/cpp/moonlight/LICENSE-moonlight-android.txt`). enet: MIT License, Copyright (c) 2002-2024 Lee
  Salzman. nanors: MIT License.
- OpenSSL 4.0.2 (libcrypto, prebuilt by moonlight-android): Apache License 2.0.
- Opus (prebuilt by moonlight-android): BSD 3-Clause License, Copyright Xiph.Org Foundation and contributors.
- OkHttp 5.5.0 (`com.squareup.okhttp3:okhttp`): Apache License 2.0. Bouncy Castle (`org.bouncycastle:bcprov-jdk18on`,
  `bcpkix-jdk18on`): Bouncy Castle Licence (MIT style).

## ALVR (PC VR)

- ALVR's client library (`alvr_client_core`, built from https://github.com/alvr-org/ALVR at nightly 21.0.0-dev14,
  with Pocket XR's small patch in `app/src/main/cpp/alvr/alvr-pocketxr.patch`): MIT License, Copyright (c) 2018-2019
  polygraphene, Copyright (c) 2020-2024 alvr-org. The licence text ships inside the app as
  `assets/licenses/ALVR.txt`. The PC helper's bundle includes ALVR's streamer for Windows with its own `licenses` folder.

## Fonts (0.5.68)

- Inter 4.1, Copyright (c) 2016 The Inter Project Authors, https://github.com/rsms/inter, under the SIL Open Font
  License 1.1 (https://openfontlicense.org). `app/src/main/res/font/inter_regular.ttf` and `inter_medium.ttf` are the
  release's static Regular and Medium files, unmodified.

## Protocol facts

The glasses' control link (169.254.2.1, TCP port 52999: the message types, the 6 byte header, the field numbers, and
the 3D mode, recentre and calibration messages that `core/spatial/GlassesWire.kt` and `GlassesDisplayCommands.kt`
build and read) comes from our own captures of the glasses' USB network traffic. No XREAL code is used.

The XREAL One family sensor stream that `core/spatial/OneImuProtocol.kt` reads (glasses at
169.254.2.1, TCP port 52998, frame magic 0x28 0x36 or 0x27 0x36, big endian length, 128 byte
little endian report with timestamp, report type, gyro, accelerometer, magnetometer and
temperature at fixed offsets) was taken from the public descriptions in these MIT licensed
projects. The parser, fusion filter and network code in Pocket XR were written independently
for this project; no source file was copied. Credit and the licence notice follow.

- one-xr, Copyright (c) 2026 Neil Skaria, https://github.com/Skarian/one-xr (MIT). Also the
  source of the facts that Android reaches the glasses through `Network.socketFactory` and that
  some firmware uses the 0x27 0x36 magic.
- One-Pro-IMU-Retriever-Demo, Sami Mitwalli, https://github.com/SamiMitwalli/One-Pro-IMU-Retriever-Demo
  (MIT, asks for credit): report rate (about 1 kHz) and the complementary filter approach.
- xreal_one_driver, rohitsangwan01, https://github.com/rohitsangwan01/xreal_one_driver (MIT).
- xreal-one-cli, George Horrell, https://github.com/georgehorrell/xreal-one-cli (MIT).

MIT License notice (one-xr; the other MIT projects use the same terms with their own
copyright lines):

```
Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## XREAL Air 2 Ultra cameras (1.6.9)

- The Ultra's camera frame layout, which camera a frame is from and the block order table in
  `core/.../uvc/XrealUltraCamera.kt` come from sean9061/xreal-air2ultra-camera (`docs/PROTOCOL.md` and
  `python/xreal_descramble.py`): MIT License, Copyright (c) 2026 sean9061. That project credits
  mazeasdamien/myXreal with first finding the table.
- The isochronous reads in `app/src/main/cpp/usb_iso.c` follow the approach of rfs2671/Xreal's `app/src/main/cpp/iso.c`
  (GPL-3.0, like Pocket XR), using Linux's documented usbdevfs interface.

## Framework behaviour

Virtual display flags, permissions and the shell's privileges come from the Android framework
source (AOSP, Apache License 2.0) as summarised in `docs/SPATIAL.md` section 2. The approach of
creating displays and injecting input as the shell follows scrcpy (Apache License 2.0,
https://github.com/Genymobile/scrcpy); its code was read, not copied.

## Material Symbols (icons)

0.5.96 (open source audit): the trackpad's and the Menu's icons are Material Symbols Rounded, by Google. They are
licensed under the Apache License 2.0 (https://github.com/google/material-design-icons, LICENSE). They were redrawn as
Android vector drawables from Google's own `symbols/android/<name>/materialsymbolsrounded/<name>_24px.xml` files,
recoloured and resized. Each drawable's header names its symbol.

## Monado (OpenXR runtime)

- Monado's OpenXR runtime and its Android service (`libopenxr_monado.so`, `libmonado-service.so`,
  `monado-ipc.aar`, `monado-auxiliary.aar`), built from https://gitlab.freedesktop.org/monado/monado with Pocket XR's
  changes (docs/OPENXR.md; the changes are in `app/src/main/cpp/monado/monado-pocketxr.patch`, with the upstream commit
  they apply to): Boost Software License 1.0, Copyright Collabora, Ltd. and the Monado contributors. The
  licence text ships inside the app as `assets/licenses/Monado.txt`.

## Khronos OpenXR loader (PC VR on Android XR)

- The Khronos OpenXR loader for Android (`libopenxr_loader.so`, Maven `org.khronos.openxr:openxr_loader_for_android`
  1.1.49) and its headers (`app/src/main/cpp/openxr/include/openxr`), from https://github.com/KhronosGroup/OpenXR-SDK:
  Apache License 2.0 (the headers: Apache-2.0 OR MIT), Copyright The Khronos Group Inc. Only PC VR on an Android XR
  device opens it. The licence text ships inside the app as `assets/licenses/OpenXR-Loader.txt`.

## Built-in shell helper (unreleased, stage 1)

- libadb-android (https://github.com/MuntashirAkon/libadb-android, `com.github.MuntashirAkon:libadb-android` 3.1.1,
  from JitPack), by Muntashir Al-Islam: dual licensed GPL-3.0-or-later or Apache-2.0; Pocket XR uses it under
  GPL-3.0-or-later, its own licence. It pairs with and connects to the phone's own Wireless debugging. It brings in
  `com.github.MuntashirAkon.spake2-java:spake2-android` (JitPack) and Bouncy Castle (`org.bouncycastle:bcprov-jdk15to18`,
  MIT-style Bouncy Castle licence).
- Shizuku (https://github.com/RikkaApps/Shizuku, Apache-2.0) was read as a reference for how its server hands its
  binder to apps through a content provider and how it pairs through a notification. No Shizuku code is copied.
