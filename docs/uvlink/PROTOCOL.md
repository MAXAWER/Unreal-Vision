# UVLink v1 — phone ↔ PC protocol

UVLink connects the Unreal Vision Android app (the **phone**) with the Unreal Vision Windows
program (the **host**). The host captures a screen (a virtual monitor it plugged in, or an
existing one) or SteamVR's output, encodes it with the GPU and sends it to the phone, which shows
it on the glasses. The phone sends back mouse, keyboard and head-orientation input.

The same bytes run over Wi‑Fi and over USB: for USB the phone shares its network with the PC
(Android "USB tethering"), so no USB debugging is involved.

`tools/uvlink_vectors.py` is the reference implementation of everything below; it writes
`docs/uvlink/vectors.json`. Both implementations must reproduce those vectors byte for byte in
their unit tests.

All integers are little-endian. `bytes[n]` is a fixed-length byte string. Strings are UTF-8
prefixed by a `u8` length unless stated otherwise.

## Ports

| Port | Proto | Listener | Use |
|---|---|---|---|
| 49500 | UDP | host and phone | discovery requests (host) and announcements (phone) |
| 49501 | TCP | host | control connection |
| 49502 | UDP | host | head pose from the phone (SteamVR sessions) |
| any | UDP | phone | video and audio from the host; the phone tells the host the port |

The host program opens these ports in Windows Firewall for private networks when it is installed.

## Discovery

Phone → host (to `255.255.255.255:49500`, to the directed broadcast address of every
interface, and to any host address the user typed in):

```
"UVLD"  u8 version=1  u16 replyPort   (0: reply to the request's source port)
```

Host → phone (unicast to the request's source address), and also every 2 seconds as an
announcement to `255.255.255.255:49500` on every interface:

```
"UVLA"  u8 version=1  u8 flags  u16 controlPort  bytes[16] hostId  string name
flags: bit0 SteamVR driver installed, bit1 virtual display driver installed,
       bit2 running as a service (can show the lock screen)
```

`hostId` is a random 16 byte id the host generates once and keeps.

## TCP framing

Every message is `u32 length` followed by `length` bytes of body (at most 1 MiB).

* **Plain phase** (pairing and the start of a session): body = `u8 type, payload`.
* **Secure phase** (after `WELCOME`): body = `u64 counter, ciphertext, bytes[16] tag`, where the
  plaintext is `u8 type, payload`, sealed with AES‑256‑GCM, no associated data.
  * key: `K_p2h` for phone → host, `K_h2p` for host → phone;
  * nonce (12 bytes): ASCII `"P2H_"` or `"H2P_"`, then the counter as `u64`;
  * each direction counts its messages from 0; a receiver drops the connection on a counter that
    is not exactly the next one, or on a bad tag.

## Pairing

A phone pairs once with a host; both keep a 32 byte secret `S` from then on.

| Type | Name | Direction | Payload |
|---|---|---|---|
| 0x01 | PAIR_REQUEST | P→H | `bytes[16] deviceId, bytes[65] pubP, bytes[16] nonceP, string deviceName` |
| 0x02 | PAIR_CHALLENGE | H→P | `bytes[65] pubH, bytes[16] nonceH` |
| 0x03 | PAIR_PROOF | P→H | `bytes[32] proofP` |
| 0x04 | PAIR_ACCEPT | H→P | `bytes[32] proofH, bytes[16] hostId, bytes[48] sealedS` |
| 0x05 | REJECT | H→P | `u8 reason` |

* `pubP`, `pubH`: ephemeral NIST P‑256 public keys, uncompressed (`04 || X || Y`).
* On `PAIR_REQUEST` the host shows a 6 digit PIN in its window and asks the user to type it on
  the phone. Three wrong PINs or 120 seconds end the attempt (`REJECT`).
* `Z` = ECDH shared secret: the X coordinate, 32 bytes, big-endian.
  (Windows CNG's `BCRYPT_KDF_RAW_SECRET` returns it little-endian: reverse it.)
* `K_pair = HKDF-SHA256(ikm = Z, salt = nonceP || nonceH, info = "UVLink v1 pair " || PIN, 32)`,
  the PIN as 6 ASCII digits.
* `proofP = HMAC-SHA256(K_pair, "UVLink pair phone" || pubP || pubH)`
* `proofH = HMAC-SHA256(K_pair, "UVLink pair host" || pubH || pubP)`
* `sealedS = AES-256-GCM(key = K_pair, nonce = 12 zero bytes, plaintext = S)`: ciphertext ‖ tag.
* `S` is 32 random bytes made by the host.

After `PAIR_ACCEPT` (or `REJECT`) the host closes the connection. Reasons:
1 wrong PIN, 2 cancelled on the PC, 3 timed out, 4 busy (another pairing is running),
5 unknown device (must pair), 6 bad proof, 7 pairing switched off on the PC.

A passive listener on the network learns nothing (ECDH). Someone actively in the middle during
pairing could try PINs offline; pair on a network you trust.

## Session

| Type | Name | Direction | Payload |
|---|---|---|---|
| 0x10 | HELLO | P→H | `bytes[16] deviceId, bytes[16] nonceP, u8 protocolVersion=1` |
| 0x11 | CHALLENGE | H→P | `bytes[16] nonceH` (or `REJECT` reason 5) |
| 0x12 | PROOF | P→H | `HMAC-SHA256(S, "UVLink hello phone" || deviceId || nonceP || nonceH)` |
| 0x13 | WELCOME | H→P | `HMAC-SHA256(S, "UVLink hello host" || nonceH || nonceP)` |

Both sides check the other's proof. Then:

* `K_p2h = HKDF-SHA256(S, salt = nonceP || nonceH, info = "UVLink v1 p2h", 32)`
* `K_h2p = HKDF-SHA256(S, salt = nonceP || nonceH, info = "UVLink v1 h2p", 32)`

and every further message is in the secure phase.

### Secure messages

Control:

| Type | Name | Dir | Payload |
|---|---|---|---|
| 0x20 | START | P→H | `u8 kind, u16 udpPort, u16 width, u16 height, u16 fps, u32 bitrateKbps, u8 codecs, u8 flags, u8 display, u8 monitor` |
| 0x21 | STARTED | H→P | `u32 sessionId, u16 width, u16 height, u16 fps, u8 codec, u16 poseUdpPort, u8 flags` |
| 0x22 | STOP | both | `u8 reason` (0 user, 1 error, 2 replaced) |
| 0x23 | ERROR | H→P | `u8 code, string message` (message for the user, Russian) |

* `kind`: 0 desktop, 1 SteamVR.
* `codecs` (phone can decode): bit0 H.264, bit1 HEVC. `codec` (chosen): 1 H.264, 2 HEVC.
* `flags` in START: bit0 send audio, bit1 make the virtual monitor the primary one,
  bit2 software encoder only (diagnostics). In STARTED: bit0 audio is on.
* `display`: 0 plug in a virtual monitor of `width`×`height`@`fps` (extend), 1 duplicate the
  existing monitor number `monitor` (0-based, in Windows' order), 2 virtual monitor and make it
  primary. SteamVR sessions ignore it: the frame is SteamVR's side-by-side picture.
* The host may pick another size or rate than asked (STARTED says which); it sends a keyframe
  first.

Input, phone → host:

| Type | Name | Payload |
|---|---|---|
| 0x30 | MOUSE_ABS | `u16 x, u16 y` (stream pixels) |
| 0x31 | MOUSE_REL | `i16 dx, i16 dy` |
| 0x32 | MOUSE_BUTTON | `u8 button, u8 down` — 1 left, 2 right, 3 middle, 4 back, 5 forward |
| 0x33 | WHEEL | `i16 vertical, i16 horizontal` — 120 per notch, positive = up / right |
| 0x34 | KEY | `u16 virtualKey, u16 scanCode, u8 flags` — Windows VK; scanCode 0: host derives it; flags bit0 down, bit1 extended |
| 0x35 | TEXT | UTF-8 text, the rest of the payload (typed as Unicode characters) |
| 0x36 | KEYFRAME_REQUEST | — |
| 0x37 | PING | `u64 phoneNanos` |
| 0x38 | STATS | `u32 framesShown, u32 framesLost, u32 packetsRecovered, u32 decodeMicros, u32 latencyMicros` |
| 0x39 | BITRATE | `u32 kbps` |

Host → phone:

| Type | Name | Payload |
|---|---|---|
| 0x40 | CURSOR_SHAPE | `u16 width, u16 height, u16 hotX, u16 hotY, BGRA pixels` (straight alpha, ≤ 256×256) |
| 0x41 | CURSOR_POS | `i16 x, i16 y, u8 visible` (stream pixels of the hot spot) |
| 0x42 | DISPLAY_CHANGED | `u16 width, u16 height, u16 fps, u8 codec` — a keyframe follows |
| 0x47 | PONG | `u64 phoneNanos, u64 hostMicros` |
| 0x48 | HOST_STATS | `u32 encodeMicros, u32 captureFps, u32 bitrateKbps` |

The phone draws the PC's mouse pointer itself from CURSOR_SHAPE / CURSOR_POS, so the pointer
moves without video latency. The video does not contain it.

## Video (UDP, host → phone `udpPort`)

One encoded access unit (Annex‑B, with SPS/PPS/VPS in front of every keyframe) is cut into
datagrams of at most 1200 bytes:

```
u8  magic 0x56 ('V')
u8  flags      bit0 keyframe, bit1 parity packet, bit2 HEVC (else H.264)
u16 index      data packet index in the frame; for parity packets the group index
u16 count      number of data packets of the frame
u16 size       payload bytes in this datagram
u32 frame      frame number, +1 per encoded frame, wraps
u32 frameSize  bytes in the whole access unit
u32 session    sessionId
u32 timeUs     host clock when the picture was captured, microseconds, wraps
... payload
```

* Data packet `i` carries bytes `[i·1176, min((i+1)·1176, frameSize))`.
* Every group of 8 data packets (`[8g, 8g+8)`, the last one may be shorter) is followed by one
  parity packet: the XOR of the group's payloads, each zero-padded to the longest of them; its
  `size` is that length. One lost data packet per group can be rebuilt; its real size is 1176,
  or `frameSize − (count−1)·1176` for the last packet.
* Frames reach the decoder in order. A frame that cannot be completed is dropped; after a drop the
  phone shows nothing new until the next keyframe, and asks for one with KEYFRAME_REQUEST (at most
  every 250 ms). The host also sends a keyframe every 10 seconds.

## Audio (UDP, host → phone `udpPort`)

```
u8 magic 0x41 ('A')  u8 channels  u16 framesPerPacket  u32 sequence  u32 session  u32 timeUs
then PCM, signed 16-bit little-endian, interleaved, 48000 Hz
```

The host sends 5 ms packets (240 frames). The phone plays them with a short jitter buffer and
drops packets that come too late.

## Head pose (UDP, phone → host 49502), SteamVR sessions

```
u8  magic 0x50 ('P')  u8 flags (bit0 valid)  u16 reserved  u32 session  u64 phoneNanos
f32 qx, qy, qz, qw   orientation of the head in the tracking space
f32 wx, wy, wz       angular velocity, rad/s, tracking space
```

The tracking space is OpenVR's: x right, y up, z backwards (towards the back of the head);
identity means looking straight ahead, level, as at the last re-centring. The phone sends a
pose for every IMU sample it fuses, at least 250 per second. Position is not tracked.

## The SteamVR side

The SteamVR driver (`driver_unrealvision.dll`) talks only to the host program on the same PC,
over the named pipe `\\.\pipe\UnrealVisionVR` and a shared memory block `Local\UnrealVisionPose`.
The host writes the newest pose into the shared memory; the driver hands every finished frame
(both eyes side by side in one D3D11 texture) to the host, which encodes and sends it like a
desktop frame. Details are in `pc/README.md` and the driver's source.

## Test vectors

`docs/uvlink/vectors.json`, written by `tools/uvlink_vectors.py`:

* `discovery_request`, `discovery_reply` (hostId `10…1f`, name `DESKTOP-TEST`);
* `pair.*`: fixed P‑256 scalars (`11…11` phone, `22…22` host), nonces, PIN `123456`, every
  intermediate value and the four framed messages;
* `session.*`: nonces, proofs, `K_p2h`, `K_h2p`, plain frames, the first secure frames
  (START with counter 0, MOUSE_ABS (100, 200) with counter 1, STARTED with counter 0);
* `video`: a 10000 byte frame (`byte[i] = (i·7+3) & 0xFF`), frame 5, session `0xC0FFEE01`,
  keyframe, HEVC, in sending order: data 0–7, parity 0, data 8, parity 1;
* `audio_packet`, `pose_packet`.
