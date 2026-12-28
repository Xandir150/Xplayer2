# Third-party knowledge in `data/glasses`

Nothing in this directory is copied source. What *is* borrowed is **wire-format knowledge** —
byte offsets, scale factors, command IDs, axis conventions and calibration-blob layout for XREAL
glasses — reverse-engineered by other people and published under permissive licences. The Kotlin
here is written from scratch against that documentation; this file records where the facts came
from so the debt is visible and so a future reader can re-verify them upstream.

## badicsalex/ar-drivers-rs — MIT

<https://github.com/badicsalex/ar-drivers-rs>, commit `56bfa48` (2026-05-14).
Copyright (c) 2023 Alex Badics. Licensed under the MIT licence; full text at
<https://github.com/badicsalex/ar-drivers-rs/blob/master/LICENSE>.

Used for:

| Fact | Upstream location |
|---|---|
| XREAL Air IMU report layout (signature, timestamp, gyro/accel multiplier-divisor + `i24` triples) | `src/nreal_air.rs` → `ImuDevice::parse_report` |
| Sensor→world axis permutation and signs (`RUB`: `(-x, +z, +y)` for both gyro and accel) | `src/nreal_air.rs` → `ImuDevice::parse_report` |
| Accelerometer readings are in **g** (upstream multiplies by 9.81 to get m/s²) | same |
| `0xAA` IMU command framing: `head, crc32 LE, length = 3 + dataLen, msgId, data` | `src/nreal_air.rs` → `ImuPacket::{serialize, deserialize}` |
| Calibration blob protocol: `0x19`=stream on/off, `0x14`=blob length (`u32` LE), `0x15`=next segment, blob is UTF-8 JSON | `src/nreal_air.rs` → `ImuDevice::{new_device, read_config}` |
| Calibration JSON path `IMU.device_1.{gyro_bias, accel_bias}` and that the bias is **added**, not subtracted | `src/nreal_air.rs` → `ImuDevice::parse_config` |
| Per-model MCU / IMU HID interface numbers and max payload size (Air, Air 2, Air 2 Pro = 3/4/64 B; Air 2 Ultra = 2/0/512 B) | `src/nreal_air.rs` → `AirModel::{mcu_interface, imu_interface, imu_packet_size}` |
| CRC-32 variant used by the framing (standard zlib CRC-32, reflected, `0xEDB88320`) | `src/util.rs` → `crc32_adler` |
| Nreal Light / OV580 report layout (documented for completeness; XPlayer2 does not support it) | `src/nreal_light.rs` → `Ov580::parse_report` |

## TheJackiMonster/nrealAirLinuxDriver — MIT

<https://gitlab.com/TheJackiMonster/nrealAirLinuxDriver>.
Copyright (c) 2023 thejackimonster. This is the project `ar-drivers-rs` itself credits for the
XREAL Air format; consulted directly for the three things `ar-drivers-rs` leaves as a `TODO`.

Used for:

| Fact | Upstream location |
|---|---|
| The **complete** 64-byte report struct, including the magnetometer block (`u16` multiplier, `u32` divisor, three `i16` values) and the trailing CRC + padding | `interface_lib/include/device_imu.h` → `device_imu_packet_t` |
| Magnetometer endianness quirks: multiplier/divisor are **big**-endian, and each `i16` axis has its high byte XOR-ed with `0x80` (`pack16bit_signed_bizarre`) | `interface_lib/src/device_imu.c` → `readIMU_from_packet` |
| Temperature scale — ICM-42688-P, `°C = raw / 132.48 + 25.0` | `interface_lib/src/device_imu.c` → `device_imu_read` |
| Calibration JSON also carries `mag_bias`, `scale_gyro`, `scale_accel`, `scale_mag`, `imu_noises`; gyro bias is in **rad/s** and accel bias in **m/s²**, so both need converting to our units | `interface_lib/src/device_imu.c` → calibration parse + `apply_calibration` |
| IMU message IDs `0x14`…`0x1A` | `interface_lib/include/device_imu.h` |
| Per-product IMU interface / payload-size table, VID `0x3318` | `interface_lib/src/hid_ids.c` |
| That the magnetometer makes the fusion *worse* on these glasses (upstream parses it but feeds `FusionAhrsUpdateNoMagnetometer`) | `interface_lib/src/device_imu.c` → `device_imu_read` |
| Reference fusion tuning: gain 0.5, acceleration rejection 10°, magnetic rejection 20°, 5 s recovery, 1000 Hz assumed sample rate | `interface_lib/src/device_imu.c` → `FusionAhrsSettings` |

## What we did *not* take

The fusion itself is ours: `HeadOrientationTracker` implements a Mahony complementary filter with
explicit gains, not a port of x-io's `Fusion` library (which `nrealAirLinuxDriver` vendors under
its own licence) and not a port of `ar-drivers-rs`, which deliberately ships no fusion at all.
Display/camera calibration matrices, SLAM camera descriptors, firmware update and the MCU packet
protocol are all out of scope here — the MCU side already has its own attribution in
`GlassesProtocol.kt`.

## YifePlayte/RayNeo-Control, verncat/RayNeo-Air-3S-Pro-OpenVR, HaloneXR/halone — MIT

<https://github.com/YifePlayte/RayNeo-Control> (`docs/PROTOCOL.md`, developed against a GT Max),
<https://github.com/verncat/RayNeo-Air-3S-Pro-OpenVR>, <https://github.com/HaloneXR/halone>
(`docs/protocol/rayneo-hid.md`). Read on 2026-12-28.

Used for: the RayNeo command frame, the commands for 2D, 3D and the device state, the answer
(`99 C8`, the command at byte 8, the display mode at byte 0x2B), the id and the interface that the GT and
GT Max share, and the name "SmartGlasses" of their display. None of it was tried on RayNeo glasses here.

## VITURE 2D and 3D

Read on 2026-12-28. No VITURE code or library is in this app.

- First generation: the frame is described in bfvogel/viture-webxr-extension (`VITURE_PROTOCOL.md`) and
  mgschwan/viture_virtual_display (MIT). The commands for the display mode (`0x08` sets, `0x07` reads) and the
  exact bytes were observed in VITURE's own Android SDK 1.0.7, for interoperability: the frames in
  `VitureProtocolTest` are what its library builds.
- Second generation: elasticjava/viture-v2 (MIT), `PROTOCOL.md` and `src/lib.rs`, measured on a Pro 2. That the
  Beast speaks it is from testers' reports in pocket-xr/pocket-xr (facts only, that project is GPL).

## XREAL models

- The Air 2 Ultra takes commands on interface 0: badicsalex/ar-drivers-rs, go-xreal/air (BSD-3-Clause).
- One series, `0x2821` / `0x2822` for 2D and side-by-side: anotherjesse/xreal-control (MIT, tested on a 1S) and
  HaloneXR/halone (MIT). The USB ids of the Aura and the 1 Pro+: testers' reports in pocket-xr/pocket-xr.
