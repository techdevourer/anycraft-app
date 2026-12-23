# AnyCraft controller USB protocol (version 2)

The handheld controller is an ESP32-C5 with the joystick (AnyCraftTX.ino). An Android phone plugs into the
board's **USB** port (the chip's own USB Serial/JTAG, VID 0x303A, PID 0x1001, a plain CDC-ACM serial port)
with a USB-C OTG cable. The phone powers the board. The other port on the board ("UART") is only for a PC
Serial Monitor (text status lines, 115200).

The controller drives the craft on its own with the joystick. The phone app adds video, sound, telemetry,
the craft's GPS position and compass heading (for an online map), the channel setup, REC / PHOTO and the
touch controls. Unplugging the phone never stops the craft.

Status: version 2, implemented in AnyCraftTX.ino 2.0 and AnyCraftRX.ino, checked by the PC tests (tests/controller, tests/craft-sensors).

**Changes from version 1:** INFO.proto = 2. NUM_CH 16 -> 12, so `v[]`, `val[]`, `outUs[]` and `Settings.ch[]`
have 12 entries (Settings 329 -> 249 bytes, CFG_VERSION 11 -> 12). noEscMask is now bit 10 (CH11).
STATUS.t (the craft's telemetry) gains GPS and compass fields. New command UC_COMPASS (10). Defaults CH9-CH12:
TILT, PAN, LIGHTS (SWITCH), HORN (HOLD). Framing, message types, CtlCfg and the other commands are unchanged. The controller owns the layout; if something
doesn't fit the app, say so and it changes here first.

## 1. Serial port

- Any baud rate (USB Serial/JTAG ignores it). 8N1.
- **Never set DTR or RTS.** On this port, DTR/RTS changes can reset the chip or put it into download mode.
  The controller does not wait for DTR, and sends whenever the app is talking (section 3).
- The controller sends no text on this port. The chip's ROM prints a few boot lines at power-up and
  reset (plain text); the frame sync skips them.

## 2. Frames

Every message, both ways, is one frame. All numbers are little endian. All structs are packed (no padding).

| Offset | Size | Field | Meaning |
|---|---|---|---|
| 0 | 1 | sync0 | 0xAC |
| 1 | 1 | sync1 | 0x55 |
| 2 | 1 | type | message type (section 4) |
| 3 | 1 | seq | sender's frame counter, +1 per frame, wraps at 255. Used by ACK. |
| 4 | 2 | len | payload length, 0..2048 |
| 6 | 1 | hcrc | CRC-8 of bytes 0..5 |
| 7 | len | payload | |
| 7+len | 4 | crc | CRC-32 of bytes 0 .. 6+len (sync to payload end) |

- **CRC-8**: polynomial 0x07, init 0x00, not reflected, no final XOR (CRC-8/SMBUS). "123456789" -> 0xF4.
- **CRC-32**: the normal zip CRC (poly 0x04C11DB7 reflected = 0xEDB88320, init 0xFFFFFFFF, final XOR
  0xFFFFFFFF), the same as `java.util.zip.CRC32`. "123456789" -> 0xCBF43926.
- **Resync**: look for AC 55; check hcrc and len <= 2048, else drop the AC and search again from the next
  byte; then wait for the payload and the CRC-32; if the CRC-32 is wrong, drop the AC and search again
  from the next byte. Unknown types with a good CRC are skipped.

### Worked examples (hex)

App -> controller, GET all (type 0x46, seq 1, payload `00`):

    AC 55 46 01 01 00 BA 00 2C 0A DA AB

App -> controller, CMD REC start (type 0x43, seq 7, payload `01 01 00 00`):

    AC 55 43 07 04 00 C8 01 01 00 00 EF 68 53 B6

Controller -> app, its ACK (type 0x07, seq 3, payload type 0x43, seq 07, result 0 OK, cmd 1):

    AC 55 07 03 04 00 A0 43 07 00 01 00 D4 B2 5A

App -> controller, HELLO (type 0x41, seq 0, proto 2, app "AnyCraft App 2.0" padded to 20 bytes):

    AC 55 41 00 15 00 B0 02 41 6E 79 43 72 61 66 74 20 41 70 70 20 32 2E 30 00 00 00 00 74 C5 05 C4

## 3. Session

1. The app opens the port and sends **HELLO**. The controller answers INFO, CHANNELS, CTLCFG, STATUS, then
   ACK (UR_OK; UR_BAD_VALUE if `proto` differs: INFO is still sent so the app can say "update the
   controller").
2. The app sends **INPUT** 20 times a second (at least 4 times a second), even when nothing changes. It is
   the keep-alive.
3. While the app talks (any good frame in the last 2 s), the controller sends STATUS 10 times a second and
   forwards VIDEO and AUDIO, and it asks the craft for video / sound (CTLCFG vidOn / audOn). When the app
   goes quiet for 2 s, the controller stops sending them and asks the craft to stop the video (saves
   radio time for control).
4. Every HELLO, CMD, SET_* and GET gets one ACK with the request's `seq`. INPUT gets none.

### When the phone is unplugged (or the app stops talking)

| What | After | Becomes |
|---|---|---|
| on-screen stick (INPUT IF_STICK) | 0.3 s | released: the real joystick drives |
| HOLD channels held in INPUT.hold | 0.3 s | released (off) |
| ESC calibration (UC_ESC_CAL) | 1 s | off |
| video / sound | 2 s | the craft is asked to stop sending them |
| TILT / PAN / SLIDER / SWITCH values | - | stay as they are (the joystick can still aim the camera; the button can toggle the first SWITCH). Back to middle / off when the controller restarts. |
| channel settings, controller settings | - | kept (saved in the controller) |

## 4. Messages

| Type | Name | Direction | Payload |
|---|---|---|---|
| 0x01 | INFO | controller -> app | UsbInfo |
| 0x02 | STATUS | controller -> app | UsbStatus, 10 per second |
| 0x03 | VIDEO | controller -> app | UsbVideo + JPEG bytes |
| 0x04 | AUDIO | controller -> app | UsbAudio + samples |
| 0x05 | CHANNELS | controller -> app | UsbChannels |
| 0x06 | CTLCFG | controller -> app | CtlCfg |
| 0x07 | ACK | controller -> app | UsbAck |
| 0x08 | LOG | controller -> app | UTF-8 text, no 0 at the end (the status line the PC Serial Monitor gets, every 5 s) |
| 0x41 | HELLO | app -> controller | UsbHello |
| 0x42 | INPUT | app -> controller | UsbInput, 20 per second |
| 0x43 | CMD | app -> controller | UsbCmd |
| 0x44 | SET_CHANNELS | app -> controller | Settings (all 12 channels) -> ACK, then CHANNELS |
| 0x45 | SET_CTLCFG | app -> controller | CtlCfg -> ACK, then CTLCFG |
| 0x46 | GET | app -> controller | 1 byte: 0 all (INFO, CHANNELS, CTLCFG, STATUS), 1 INFO, 2 CHANNELS, 3 CTLCFG, 4 STATUS -> those, then ACK |

The controller also sends CHANNELS by itself when the channel settings change (UC_PRESET, UC_DEFAULTS) and
when `synced` changes, and CTLCFG when the controller settings change (UC_JOY_CAL, UC_DEFAULTS).

### ACK results (UsbAck.result)

| Value | Name | Meaning |
|---|---|---|
| 0 | UR_OK | done |
| 1 | UR_CHANGED | done, but some values were out of range and were changed: the echo (CHANNELS / CTLCFG) shows what is in use |
| 2 | UR_BAD_LEN | payload has the wrong size: nothing done |
| 3 | UR_BAD_VALUE | a value is not allowed (wrong `version`, bad command argument): nothing done |
| 4 | UR_NOT_LINKED | needs the craft and the craft is not linked: nothing done (REC, PHOTO, ESC calibration, compass) |
| 5 | UR_UNKNOWN | unknown message type or command |

**UsbAck** (4 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 1 | uint8_t | type | message type answered |
| 1 | 1 | uint8_t | seq | its frame seq |
| 2 | 1 | uint8_t | result | UR_... |
| 3 | 1 | uint8_t | cmd | UC_... for UM_CMD, else 0 |


### HELLO, INFO

**UsbHello** (21 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 1 | uint8_t | proto | USB_PROTO the app speaks |
| 1 | 20 | char[20] | app | app name + version, 0 padded |

**UsbInfo** (40 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 1 | uint8_t | proto | USB_PROTO |
| 1 | 1 | uint8_t | numCh | NUM_CH |
| 2 | 1 | uint8_t | numUses | NUM_USES |
| 3 | 1 | uint8_t | numPresets | NUM_PRESETS |
| 4 | 2 | uint16_t | noEscMask | bit c set: channel c+1 cannot be an ESC (CH11 = bit 10) |
| 6 | 2 | uint16_t | settingsSize | sizeof(Settings) |
| 8 | 1 | uint8_t | settingsVersion | CFG_VERSION |
| 9 | 1 | uint8_t | ctlCfgSize | sizeof(CtlCfg) |
| 10 | 1 | uint8_t | ctlVersion | CTL_VERSION |
| 11 | 1 | uint8_t | linkId | AC_LINK_ID |
| 12 | 6 | uint8_t[6] | mac | this controller's radio address |
| 18 | 1 | uint8_t | bootReason | esp_reset_reason() |
| 19 | 21 | char[21] | fw | "AnyCraftTX 1.0", 0 padded |

### STATUS

**UsbStatus** (137 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 1 | uint8_t | flags | SF_... |
| 1 | 1 | uint8_t | ch | radio channel now (1..13 = 2.4 GHz, 36.. = 5 GHz) |
| 2 | 1 | uint8_t | mode | joystick: 0 drives, 1 aims the camera |
| 3 | 1 | uint8_t | calEsc | ESC calibration step being sent (0 = off) |
| 4 | 1 | int8_t | rssi | the craft's signal here, dBm (0 = nothing heard) |
| 5 | 1 | uint8_t | telRate | craft telemetry packets per second heard here (10 = none lost) |
| 6 | 1 | uint8_t | vidFps | pictures per second complete here |
| 7 | 1 | uint8_t | vidLost | pictures per second lost (a piece missing) |
| 8 | 1 | uint8_t | chipC | controller chip temperature, C |
| 9 | 1 | uint8_t | joyBtn | 1 = joystick button down |
| 10 | 2 | int16_t | joyX | stick after calibration, dead zone and expo: -1000..1000 (+X right, +Y forward) |
| 12 | 2 | int16_t | joyY | stick after calibration, dead zone and expo: -1000..1000 (+X right, +Y forward) |
| 14 | 2 | uint16_t | joyRawX | raw ADC 0..4095 |
| 16 | 2 | uint16_t | joyRawY | raw ADC 0..4095 |
| 18 | 24 | int16_t[NUM_CH] | v | value sent to each channel now: -1000..1000, on/off 0 / 1 |
| 42 | 2 | uint16_t | upS | seconds since the controller started |
| 44 | 2 | uint16_t | telAgeMs | age of t below in ms (65535 = never heard) |
| 46 | 91 | PkTelem | t | the craft's last telemetry, as received |

`flags`:

| Bit | Name | Meaning |
|---|---|---|
| 0x01 | SF_LINK | the craft is heard (telemetry in the last second) |
| 0x02 | SF_SYNCED | the craft uses the controller's channel settings (else the controller is sending them) |
| 0x04 | SF_APP_STICK | the app's on-screen stick drives now |
| 0x08 | SF_JOY_CAL | joystick range calibration is running |
| 0x10 | SF_NO_JOY | the real joystick is ignored: not in the middle since power-up, or not connected |
| 0x20 | SF_5G | the radio is on 5 GHz now |

Link quality: `rssi` = the craft's signal at the controller, `t.rssi` = the controller's signal at the craft.
Loss: `telRate` of 10 telemetry packets/s arrive here, `t.ctrlRate` of 50 control packets/s arrive at the
craft. Video: `t.camFps` from the camera, `t.sentFps` sent by radio, `vidFps` complete here, `vidLost` lost.

`t` is the craft's telemetry packet as received (only meaningful when SF_LINK is set; `telAgeMs` = its age):

**PkTelem** (91 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 1 | uint8_t | type | PK_TELEM |
| 1 | 1 | uint8_t | link | AC_LINK_ID |
| 2 | 2 | uint16_t | seq | +1 per packet |
| 4 | 1 | uint8_t | flags | TF_... |
| 5 | 1 | uint8_t | drive | 0 nothing (failsafe), 1 controller, 2 ESC calibration |
| 6 | 1 | uint8_t | cam | 0 waiting, 1 OK, 2 camera failed, 3 nothing from the camera board |
| 7 | 1 | uint8_t | camFps | pictures per second from the camera |
| 8 | 1 | uint8_t | camQ | JPEG quality the camera uses |
| 9 | 1 | uint8_t | sentFps | pictures per second sent by radio |
| 10 | 1 | uint8_t | rung | video rate step: 2.4 GHz 0 = 26M, 1 = 13M, 2 = 2M, 3 = LR; 5 GHz 0 = 26M, 1 = 13M, 2 = 6M |
| 11 | 1 | uint8_t | chipC | craft C5 chip temperature, C |
| 12 | 1 | uint8_t | camC | camera board chip temperature, C |
| 13 | 1 | uint8_t | ch | channel the craft is on |
| 14 | 1 | uint8_t | camSize | VS_... the camera sends now |
| 15 | 1 | uint8_t | sd | camera board SD card: 0 none, 1 OK, 2 full, 3 error |
| 16 | 1 | uint8_t | rec | 1 = recording |
| 17 | 2 | uint16_t | recSec | seconds in the file being recorded |
| 19 | 2 | uint16_t | sdFree10 | free space on the card, x10 MB |
| 21 | 2 | uint16_t | photos | photos saved since the camera board started |
| 23 | 24 | uint16_t[NUM_CH] | outUs | CH1..CH12 now: us (0 = no pulses), on/off 0 / 1 |
| 47 | 4 | uint32_t | cfgCrc | settings the craft uses |
| 51 | 1 | int8_t | rssi | the controller's signal at the craft, dBm |
| 52 | 1 | uint8_t | ctrlRate | control packets per second heard |
| 53 | 1 | uint8_t | micLevel | 0..100 % |
| 54 | 1 | uint8_t | boot | why the craft last restarted (esp_reset_reason) |
| 55 | 2 | uint16_t | upS | seconds since start |
| 57 | 1 | uint8_t | gps | GPS: 0 no module heard, 1 data but unreadable (baud?), 2 no fix yet, 3 2D fix, 4 3D fix |
| 58 | 1 | uint8_t | sats | satellites used in the fix |
| 59 | 1 | uint8_t | hdop10 | HDOP x 10 (255 = unknown). Rough accuracy: HDOP x 2.5 m |
| 60 | 1 | uint8_t | gpsHz | GPS updates per second now |
| 61 | 4 | int32_t | lat | last fix, degrees x 10000000 (WGS84). Kept when the fix is lost |
| 65 | 4 | int32_t | lon | last fix, degrees x 10000000 (WGS84). Kept when the fix is lost |
| 69 | 2 | int16_t | altM | last fix: height above sea level, m |
| 71 | 2 | uint16_t | speedCms | ground speed, cm/s |
| 73 | 2 | uint16_t | course10 | course over ground, 0.1 degree from true north (only meaningful when moving) |
| 75 | 2 | uint16_t | fixAge10 | age of lat / lon in 0.1 s when this packet was sent (65535 = no fix since start) |
| 77 | 2 | int16_t | heading | compass: 0..359 degrees (magnetic + magDecl), -1 = no compass reading |
| 79 | 1 | uint8_t | mag | compass: 0 not found, 1 OK, 2 calibrating, 3 stopped answering |
| 80 | 1 | uint8_t | magType | 0 none, 1 HMC5883L, 2 QMC5883L, 3 QMC5883P |
| 81 | 1 | uint8_t | magCalSec | calibrating: directions seen, 0..12 (10 needed to save) |
| 82 | 1 | uint8_t | magCalRes | last calibration: 0 none, 1 saved, 2 not enough turning, 3 cancelled / timed out |
| 83 | 1 | uint8_t | magFlags | MF_... |
| 84 | 1 | uint8_t | magStrength | field size, % of the calibrated size (far from 100 = iron / magnet nearby) |
| 85 | 2 | int16_t | magDecl | declination in use, 0.1 degree (east +). 0 = heading is magnetic north |
| 87 | 2 | int16_t | magMount | mounting offset in use, degrees |
| 89 | 1 | uint8_t | cmdDone | last PkCtrl.cmdSeq done (compass commands) |
| 90 | 1 | uint8_t | crc | CRC-8 of the bytes before it |

`t.flags`: 0x01 TF_CAMSET (camera board hears its settings), 0x02 TF_HOT (craft too hot: radio power and
frame rate lowered), 0x04 TF_NO5G (5 GHz refused on the craft), 0x10 TF_NOLR (Long Range refused on the craft).
`t.drive`: 0 failsafe (no control), 1 controller, 2 ESC calibration.
`t.cam`: 0 waiting, 1 OK, 2 camera failed, 3 nothing from the camera board (wire?).
`t.camSize`: 0 = 320x240, 1 = 640x480, 2 = 1280x720.

#### GPS (for the map)

| t.gps | Meaning |
|---|---|
| 0 | no GPS module heard (nothing on its wire for 3 s: wiring / power) |
| 1 | data arrives but can't be read (the craft is trying other baud rates) |
| 2 | GPS works, no fix yet (needs open sky; first fix can take a minute or more) |
| 3 | 2D fix |
| 4 | 3D fix |

- `lat`, `lon`: degrees x 10,000,000 (WGS84, as Google Maps uses). They keep the **last fix** when the fix
  is lost (and stay 0 until the first fix): always check `fixAge10`.
- Age of the position the app shows = `fixAge10` x 100 ms + `telAgeMs` (the controller keeps sending the
  last telemetry it heard after the link drops, with `telAgeMs` growing, so a lost craft's last position
  stays on screen). `fixAge10` = 65535: no fix since the craft started.
- `sats`, `hdop10` (accuracy about HDOP x 2.5 m; 255 = unknown), `gpsHz` (updates per second from the GPS, 5 once
  the craft has set up a u-blox NEO-6M / M8 or MediaTek GPS, else usually 1), `altM` (m above sea level), `speedCms` (cm/s), `course10` (0.1 degree from
  true north, only meaningful when moving).

#### Compass

- `heading`: 0..359 degrees, the way the craft's nose points. -1 = no reading. It is magnetic north + `magDecl`:
  **magnetic when `magDecl` is 0, true north once the declination is set** (UC_COMPASS MC_DECL; the app can
  work it out from the GPS position with a magnetic model, or let the user type it).
- `mag`: 0 not found (wires?), 1 OK, 2 calibrating, 3 stopped answering. `magType`: 0 none, 1 HMC5883L,
  2 QMC5883L, 3 QMC5883P.
- `magFlags`: 0x01 MF_CALIBRATED (a calibration is saved), 0x02 MF_FLIPPED (set as mounted upside down).
- Calibration: UC_COMPASS MC_CAL_START, the user turns the craft slowly through two full circles (`mag` = 2,
  `magCalSec` counts the directions seen, 0..12, 10 needed), then MC_CAL_SAVE (or MC_CAL_CANCEL). Result
  in `magCalRes`: 1 saved, 2 not enough turning (not saved), 3 cancelled or timed out (2 minutes).
- `magStrength`: field size in % of the calibrated size; far from 100 means iron or a magnet nearby.
- Calibration, mount offset (`magMount`), upside-down and declination are **stored on the craft** (its flash),
  not in the controller or the app. `cmdDone` = the last compass command the craft did.

### VIDEO

One radio piece of a JPEG picture, forwarded as it arrives (no waiting for the whole picture).

**UsbVideo** (16 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 2 | uint16_t | frame | picture number |
| 2 | 1 | uint8_t | idx | piece idx of cnt (0 based) |
| 3 | 1 | uint8_t | cnt | piece idx of cnt (0 based) |
| 4 | 4 | uint32_t | total | whole JPEG, bytes |
| 8 | 4 | uint32_t | crc | CRC-32 of the whole JPEG |
| 12 | 4 | uint32_t | offset | where these bytes go in the JPEG (= idx * 1400) |

Then `len - 16` JPEG bytes (1..1400). Pieces of one picture come in order (`idx` 0, 1, ...), but pieces can
be lost on the radio. App: keep one buffer per `frame`; when all `cnt` pieces are in (bytes = `total`),
check CRC-32 = `crc` and show it; when a newer `frame` starts, drop an unfinished older one. Picture size:
320x240, 640x480 or 1280x720 (the JPEG header says; `t.camSize` too). Biggest picture: 160 KB.

### AUDIO

**UsbAudio** (4 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 2 | uint16_t | seq | +1 per packet (a gap = lost sound) |
| 2 | 1 | uint8_t | format | 1 = G.711 mu-law, 8000 samples/s, mono |
| 3 | 1 | uint8_t | reserved |  |

Then `len - 4` bytes of sound (240 = 30 ms). Format 1 = G.711 mu-law, 8000 samples/s, mono, 1 byte per
sample (standard decode: `~b`, sign 0x80, exponent (b >> 4) & 7, mantissa b & 15,
`((mantissa << 3) + 0x84) << exponent) - 0x84`). Expect gaps on a weak link; play with a ~150 ms jitter buffer.

### INPUT (app -> controller, 20 per second)

**UsbInput** (33 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 1 | uint8_t | flags | IF_... |
| 1 | 2 | int16_t | stickX | on-screen stick -1000..1000 (+X right, +Y forward) |
| 3 | 2 | int16_t | stickY | on-screen stick -1000..1000 (+X right, +Y forward) |
| 5 | 2 | uint16_t | hold | bit c: HOLD channel c+1 is pressed now |
| 7 | 2 | uint16_t | setMask | bit c: take val[c] now (TILT / PAN / SLIDER / SWITCH channels; others ignored) |
| 9 | 24 | int16_t[NUM_CH] | val | TILT / PAN / SLIDER -1000..1000, SWITCH 0 / 1 |

- `stickX/stickY` are used only while `flags & IF_STICK` and the real joystick is in its middle dead zone.
- `hold`: momentary buttons for channels whose use is HOLD (horn, pump). Released 0.3 s after the last INPUT.
- `setMask`/`val`: set the value of TILT, PAN, SLIDER and SWITCH channels (bits of other channels are
  ignored). Send the bit only while the user changes it (dragging the picture, moving a slider, tapping a
  switch); with the bit clear the controller keeps its own value, which the joystick camera mode and the
  joystick button can also change. The values in use are always in `STATUS.v`.

### CMD (app -> controller)

**UsbCmd** (4 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 1 | uint8_t | cmd | UC_... |
| 1 | 1 | uint8_t | a |  |
| 2 | 1 | uint8_t | b |  |
| 3 | 1 | uint8_t | c |  |

| cmd | Name | a, b | Needs the craft |
|---|---|---|---|
| 1 | UC_REC | a: 1 start, 0 stop recording on the camera board's SD card | yes |
| 2 | UC_PHOTO | take a 1600x1200 photo on the SD card | yes |
| 3 | UC_CAM_CENTER | TILT and PAN back to the middle | no |
| 4 | UC_ESC_CAL | a: 0 off, 1 full, 2 full reverse (forward-only ESC: stop), 3 neutral. The controller keeps sending the step until 0, or 1 s after the app goes quiet | yes (except 0) |
| 5 | UC_JOY_CAL | a: 1 = stick released: take the middle now; 2 = start range (user moves the stick round its edge); 3 = save the range; 0 = cancel | no |
| 6 | UC_DEFAULTS | a: 1 channel settings, 2 controller settings (the joystick calibration and direction are kept), 3 both | no |
| 7 | UC_PRESET | a: preset 0..7: sets the USE of CH1..CH8 (other settings kept); 8 CUSTOM changes nothing | no |
| 8 | UC_MODE | a: joystick 0 drives, 1 aims the camera | no |
| 9 | UC_SWITCH | a: channel 0..11 (must be a SWITCH), b: 0 off, 1 on, 2 toggle | no |
| 10 | UC_COMPASS | a: compass command below; b + c x 256 = its value (int16, little endian) for 6 and 7 | yes |

UC_COMPASS commands (done on the craft, once each; see `t.cmdDone`, `t.mag`, `t.magCalRes`):

| a | Name | Does |
|---|---|---|
| 1 | MC_CAL_START | start calibration |
| 2 | MC_CAL_SAVE | save the calibration |
| 3 | MC_CAL_CANCEL | cancel it |
| 4 | MC_NORTH | the craft's nose points north now: mount offset set so the heading reads 0 |
| 5 | MC_FLIP | compass mounted upside down: on / off |
| 6 | MC_DECL | declination = value, 0.1 degree, east +, -300..300 |
| 7 | MC_MOUNT | mount offset = value, degrees, -180..180 |

REC / PHOTO: the ACK means the controller sent it. The camera board only hears commands on 2.4 GHz: on
5 GHz they wait until the radio is back on 2.4 GHz. See `t.rec`, `t.recSec`, `t.photos`, `t.sd`, `t.sdFree10`.

Settings are saved in the controller by themselves 1 s after a change: there is no SAVE command.

### Channel settings: CHANNELS (controller -> app), SET_CHANNELS (app -> controller)

**UsbChannels** (250 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 1 | uint8_t | synced | 1 = the craft uses these settings now |
| 1 | 249 | Settings | s |  |

SET_CHANNELS carries the `Settings` alone (249 bytes). The controller checks `version` (must be 12, else
UR_BAD_VALUE), brings every value into range (UR_CHANGED if it had to), saves it, answers CHANNELS and
sends it to the craft. `synced` turns 1 when the craft reports the same settings (usually within 0.5 s).
`preset` is only a label: SET_CHANNELS never expands it; UC_PRESET does.

**Settings** (249 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 1 | uint8_t | version | CFG_VERSION (11) |
| 1 | 1 | uint8_t | preset | drive preset 0..8 (PRESET_NAMES), a label only |
| 2 | 1 | uint8_t | speedLimit | % of full speed: 25, 50, 75 or 100 |
| 3 | 1 | uint8_t | txLevel | radio power on both boards: 0 LOW, 1 MED, 2 MAX |
| 4 | 1 | uint8_t | turnMix | LEFT / RIGHT: how strongly they turn, 20..100 % |
| 5 | 1 | uint8_t | startUs | ESCs: jump past the dead band (0..100 us) |
| 6 | 2 | uint16_t | fsTimeMs | failsafe after this long without the controller (300..2000 ms) |
| 8 | 1 | uint8_t | micGain | 0..4 = x1, x2, x4, x8, x16 |
| 9 | 240 | ChanCfg[12] | ch | CH1..CH12, 20 bytes each (below) |

`speedLimit`: 25, 50, 75 or 100. `txLevel` (both boards): 0 LOW 11 dBm, 1 MED 15 dBm, 2 MAX 19.5 dBm.

**ChanCfg** (20 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 1 | uint8_t | use | U_... |
| 1 | 1 | bool | rev | reverse direction |
| 2 | 2 | int16_t | trim | sub-trim, us added to the 1500 us centre (-300..300) |
| 4 | 1 | uint8_t | epaPos | travel above centre, % of 500 us (0..150) |
| 5 | 1 | uint8_t | epaNeg | travel below centre, % of 500 us (0..150) |
| 6 | 1 | uint8_t | fs | failsafe: CENTER / HOLD (not ESCs) / SET. On/off: OFF / HOLD / ON |
| 7 | 1 | int8_t | fsVal | failsafe position for SET, -100..100 % (ESCs: at most 30 %) |
| 8 | 1 | uint8_t | speed | servo speed: 0 FAST (no limit), 1 MEDIUM, 2 SLOW (camera) |
| 9 | 1 | bool | activeLow | on/off: true = ON when the pin is LOW (most relay modules; pin open drain) |
| 10 | 1 | bool | fwdOnly | ESC: forward only (stop = 1000 us, full = 2000 us, most boat ESCs) |
| 11 | 9 | char[NAME_LEN + 1] | name | shown on the controller: A-Z 0-9 space - |

`use` (what moves the channel, and so its type):

| use | Name | Type | Moved by |
|---|---|---|---|
| 0 | OFF | - | nothing: no pulses / off |
| 1 | LEFT | ESC | tank left side: forward + right |
| 2 | RIGHT | ESC | tank right side: forward - right |
| 3 | THROTTLE | ESC | stick forward / back |
| 4 | STEER | servo | stick left / right |
| 5 | REAR STR | servo | stick left / right, reversed (rear steering) |
| 6 | TILT | servo | camera up / down (drag on the picture, joystick camera mode) |
| 7 | PAN | servo | camera left / right |
| 8 | SLIDER | servo | its own slider in the app |
| 9 | SWITCH | on/off | a button toggles it |
| 10 | HOLD | on/off | ON while a button is held |

Every channel allows every use, except: **CH11 (bit 10 of INFO.noEscMask) never an ESC** (LEFT, RIGHT,
THROTTLE are turned into OFF). CH11 is GPIO28, a boot pin: relay modules that switch ON with LOW, or a servo.

Fields per type (others are kept but not used):

| Field | ESC | servo | on/off |
|---|---|---|---|
| rev, trim, epaPos, epaNeg | yes | yes | - |
| fs | 0 CENTER (stop), 2 SET (HOLD not allowed: becomes CENTER) | 0 CENTER, 1 HOLD, 2 SET | 0 OFF, 1 HOLD, 2 ON |
| fsVal | -30..30 % used (fwdOnly: stop) | -100..100 % | - |
| speed | - | TILT / PAN / SLIDER only: 0 FAST, 1 MEDIUM, 2 SLOW | - |
| activeLow | - | - | 1 = ON when the pin is LOW (open drain, most relay modules), 0 = ON when HIGH |
| fwdOnly | 1 = forward only (1000 us stop .. 2000 us full) | - | - |

`name`: up to 8 characters A-Z 0-9 space -, 0 terminated (9 bytes). Lower case becomes upper case, other
characters are removed, empty becomes "CH<n>".

Presets (UC_PRESET a), the USE of CH1..CH8:

| a | Name | CH1 | CH2 | CH3 | CH4 | CH5 | CH6 | CH7 | CH8 |
|---|---|---|---|---|---|---|---|---|---|
| 0 | TANK 2WD | LEFT | RIGHT | OFF | OFF | OFF | OFF | OFF | OFF |
| 1 | TANK 4WD | LEFT | RIGHT | LEFT | RIGHT | OFF | OFF | OFF | OFF |
| 2 | TANK 6WD | LEFT | RIGHT | LEFT | RIGHT | LEFT | RIGHT | OFF | OFF |
| 3 | TANK 8WD | LEFT | RIGHT | LEFT | RIGHT | LEFT | RIGHT | LEFT | RIGHT |
| 4 | CAR | STEER | THROTTLE | OFF | OFF | OFF | OFF | OFF | OFF |
| 5 | CAR 4WS | STEER | THROTTLE | REAR STR | OFF | OFF | OFF | OFF | OFF |
| 6 | BOAT | STEER | THROTTLE | OFF | OFF | OFF | OFF | OFF | OFF |
| 7 | TWIN BOAT | LEFT | RIGHT | STEER | OFF | OFF | OFF | OFF | OFF |
| 8 | CUSTOM | (unchanged) | | | | | | | |

Defaults (UC_DEFAULTS 1): TANK 2WD, CH9 TILT, CH10 PAN (both SLOW, failsafe HOLD), CH11 SWITCH "LIGHTS"
(failsafe HOLD), CH12 HOLD "HORN"; on/off channels activeLow 1; travel 100 %.

How the controller mixes (STATUS.v, sent to the craft 50 times a second): X, Y = stick -1000..1000,
sp = speedLimit / 100, mix = turnMix / 100.
LEFT = Y*sp + X*sp*mix, RIGHT = Y*sp - X*sp*mix (both clipped to +-1000), THROTTLE = Y*sp, STEER = X,
REAR STR = -X, TILT / PAN / SLIDER = their value, SWITCH = 0 / 1, HOLD = 1 while held.
In joystick camera mode the drive values are 0 and the stick moves TILT / PAN.

### Controller settings: CTLCFG / SET_CTLCFG

**CtlCfg** (25 bytes)

| Offset | Size | Type | Field | Meaning |
|---|---|---|---|---|
| 0 | 1 | uint8_t | version |  |
| 1 | 1 | uint8_t | band | 0 2.4 GHz (longest range, Long Range mode), 1 5 GHz, 2 AUTO |
| 2 | 1 | uint8_t | ch5 | 5 GHz channel: 36, 40, 44, 48, 149, 153, 157, 161, 165 |
| 3 | 1 | uint8_t | vidOn | 1 = video on |
| 4 | 1 | uint8_t | audOn | 1 = sound on |
| 5 | 1 | uint8_t | vidSize | live picture VS_QVGA / VS_VGA / VS_HD (the craft goes smaller by itself on a weak link) |
| 6 | 1 | uint8_t | vidQ | JPEG quality 4..63 (lower = better picture, bigger) |
| 7 | 1 | uint8_t | vidFps | most pictures per second, 1..25 |
| 8 | 1 | uint8_t | recSize | SD recording size |
| 9 | 1 | uint8_t | deadzone | joystick middle dead zone, 0..25 % |
| 10 | 1 | uint8_t | expo | joystick expo 0..100 % (softer around the middle) |
| 11 | 1 | uint8_t | camRate | camera mode: 1 slow, 2 medium, 3 fast |
| 12 | 1 | uint8_t | joyFlags | 1 swap X / Y, 2 reverse X, 4 reverse Y |
| 13 | 2 | uint16_t | jxMin | joystick calibration, raw ADC 0..4095 |
| 15 | 2 | uint16_t | jxMid | joystick calibration, raw ADC 0..4095 |
| 17 | 2 | uint16_t | jxMax | joystick calibration, raw ADC 0..4095 |
| 19 | 2 | uint16_t | jyMin |  |
| 21 | 2 | uint16_t | jyMid |  |
| 23 | 2 | uint16_t | jyMax |  |

SET_CTLCFG: `version` must be 1. Band changes happen at once (both boards move together; on 5 GHz,
if the link is lost for 2.5 s both go back to 2.4 GHz channel 1). AUTO: 2.4 GHz with Long Range,
moves to 5 GHz while the signal is strong, back to 2.4 GHz when it gets weak.

Joystick calibration (UC_JOY_CAL): 1 with the stick released sets jxMid / jyMid; 2 starts the range
(SF_JOY_CAL set; the user moves the stick round its edge a few times); 3 saves the smallest / biggest seen;
0 cancels. The new CTLCFG is sent after 1 and 3.

## 5. Real joystick (works with or without the phone)

- Stick: drives (or aims the camera in camera mode).
- Button short press: camera mode on / off. Long press (1 s): camera to the middle. Double press: toggles
  the first SWITCH channel (CH11 "LIGHTS" by default).
- At power-up the stick must be in the middle before it drives (SF_NO_JOY until then).

## 6. Version

INFO.proto = 2 (version 1 had 16 channels and no GPS / compass). Any change to a layout above raises it. INFO.settingsSize / settingsVersion / ctlCfgSize
let the app check that its struct sizes match the controller's.
