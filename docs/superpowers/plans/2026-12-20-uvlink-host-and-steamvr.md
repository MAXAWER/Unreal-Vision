# UVLink host (Windows) and SteamVR driver — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Windows program that makes the phone + glasses a monitor of the PC (virtual or
duplicated), with input, audio, autostart and a lock-screen-capable service, plus an OpenVR
driver that turns the glasses into a 3DoF SteamVR headset streamed through the same program.

**Architecture:** C++20, CMake, Win32 + COM (D3D11, DXGI Desktop Duplication, Media Foundation,
WASAPI, CNG). A portable core (`pc/core/`, no Windows headers) holds the UVLink wire format and
is unit-tested on Linux against `docs/uvlink/vectors.json`. `pc/host/` is the program
(`UnrealVisionHost.exe`: tray UI, `--service`, `--agent`), `pc/steamvr/` the driver
(`driver_unrealvision.dll`).

**Tech Stack:** C++20, CMake ≥ 3.20, MSVC (GitHub Actions `windows-latest`) as the release
compiler, MinGW-w64 g++ 13 for local compile checks, g++ on Linux for core tests, OpenVR
`openvr_driver.h` (BSD-3), Parsec VDD control header by nomi-san (MIT).

**Spec:** `docs/superpowers/specs/2026-12-20-stereo-vr-pc-design.md`, protocol
`docs/uvlink/PROTOCOL.md`, vectors `docs/uvlink/vectors.json` (reference: `tools/uvlink_vectors.py`).

## Global Constraints

- Wire format exactly as `docs/uvlink/PROTOCOL.md`; ports 49500/udp, 49501/tcp, 49502/udp.
- Windows 10 2004+ and 11, x64 only. No admin rights needed for normal use; admin only to install the service, the firewall rules, the VDD and the SteamVR driver registration.
- Virtual monitor: Parsec VDD (driver installer `parsec-vdd-0.45.0.0.exe` from Parsec, downloaded only after the user agrees); never bundle its binaries.
- All user-facing text in Russian. Code and comments in English.
- No model names in commits or code. Do not touch `app/`.
- Logs to `%LOCALAPPDATA%\UnrealVision\host.log` (service: `%ProgramData%\UnrealVision\host.log`), rotated at 5 MB.
- Third-party headers keep their license text (`pc/third_party/*/LICENSE`).

## Review Focus

- Phone disconnects mid-stream (Wi-Fi drop): host stops capture, unplugs the virtual monitor within 3 s, windows move back to the real monitor, the host waits for the next connection.
- The GPU has no hardware H.264/HEVC encoder MFT (VM, old iGPU): falls back to the software H.264 MFT and says so in STARTED's log line; no crash.
- Desktop Duplication `DXGI_ERROR_ACCESS_LOST` (UAC prompt, lock screen, mode change, fullscreen game): duplication is re-created without dropping the session.
- Pairing with a wrong PIN three times: REJECT reason 1, new PIN shown, no secret stored.
- SteamVR not installed or not running when a SteamVR session is asked for: ERROR with a Russian message, session refused cleanly.

---

### Task 1: Portable UVLink core with vector tests

**Files:**
- Create: `pc/core/uvlink.h`, `pc/core/uvlink.cpp` (message structs, encode/decode, video packetizer + FEC, frame reassembler, audio/pose packets), `pc/core/crypto.h` (interface only: `hkdf_sha256`, `hmac_sha256`, `aes256gcm_seal/open`, `p256_*` declared; implemented per platform)
- Create: `pc/core/crypto_openssl.cpp` (Linux test build only, OpenSSL), `pc/core/crypto_cng.cpp` (Windows, BCrypt)
- Create: `pc/tests/core_tests.cpp`, `pc/CMakeLists.txt`
- Test: `pc/tests/core_tests.cpp` reads `docs/uvlink/vectors.json` (use a tiny embedded JSON reader or vendored `nlohmann/json.hpp`, MIT)

**Interfaces:**
- Produces: `namespace uvl { std::vector<std::vector<uint8_t>> packetize(const uint8_t* au, size_t size, uint32_t frame, uint32_t session, uint32_t timeUs, bool keyframe, bool hevc); class SecureChannel { SecureChannel(Key32 key, Direction dir); std::vector<uint8_t> seal(uint8_t type, span payload); bool open(span body, uint8_t& type, std::vector<uint8_t>& payload); }; struct Pairing/Session helpers computing K_pair, proofs, K_p2h/K_h2p; class Reassembler (for tests and for a debug receiver) }`

- [ ] **Step 1:** Write tests that rebuild every vector: discovery reply, the 4 pairing frames and all intermediates from the fixed scalars, session proofs and keys, `frame_start_counter0`, `frame_mouse_abs_counter1`, `frame_started_counter0`, the 11 video packets, audio and pose packets; and a reassembly test that drops data packet 3 and data packet 8 and still rebuilds a frame whose SHA-256 equals `video.frame_sha256`.
- [ ] **Step 2:** `cmake -S pc -B build-linux -DUVL_TESTS_ONLY=ON && cmake --build build-linux && ./build-linux/core_tests` → fails (not implemented).
- [ ] **Step 3:** Implement the core and `crypto_openssl.cpp`.
- [ ] **Step 4:** Same command → all tests pass.
- [ ] **Step 5:** Commit `pc: portable UVLink core with protocol vector tests`.

### Task 2: Host skeleton — discovery, pairing, session, input, tray UI

**Files:**
- Create: `pc/host/main.cpp` (WinMain, single-instance mutex `Local\UnrealVisionHost`, args `--service`, `--agent <session>`, `--install-service`, `--uninstall-service`), `pc/host/net.{h,cpp}` (Winsock UDP/TCP, discovery responder + 2 s announcements on every IPv4 interface), `pc/host/link.{h,cpp}` (pairing and session state machine over `uvl::`), `pc/host/store.{h,cpp}` (host id, paired devices in `%LOCALAPPDATA%\UnrealVision\pairs.dat`, DPAPI-protected `S`), `pc/host/input.{h,cpp}` (SendInput mouse abs/rel/buttons/wheel, keys, Unicode text, mapped onto the streamed monitor's rectangle), `pc/host/ui.{h,cpp}` (tray icon, settings window: status, PIN display during pairing, paired phones list with "Удалить", options: autostart at logon, default monitor mode, bitrate, codec, audio), `pc/host/log.{h,cpp}`, `pc/host/firewall.cpp` (INetFwPolicy2 rules for the three ports, private profile)
- Test: `pc/tests/core_tests.cpp` gains a pairing-flow test driving `link` state machine logic that lives in core (`uvl::PairingHost`, `uvl::SessionHost` pure classes fed with bytes)

**Interfaces:**
- Consumes: Task 1.
- Produces: `class StreamSink { virtual void onStart(const StartRequest&) = 0; virtual void onStop() = 0; virtual void onKeyframeRequest() = 0; }`, `void Link::sendVideo(packets)`, `void Link::sendControl(type, payload)`.

- [ ] **Step 1:** Core tests for `uvl::PairingHost` (correct PIN → PAIR_ACCEPT bytes equal the vector when RNG is seeded with the vector values; wrong PIN 3× → REJECT 1) and `uvl::SessionHost` (vector proofs → WELCOME, then START decoded to the vector's fields).
- [ ] **Step 2:** Run core tests → fail.
- [ ] **Step 3:** Implement the pure state machines in core, then the Windows wrappers listed above.
- [ ] **Step 4:** Core tests pass; `x86_64-w64-mingw32-g++` build of `UnrealVisionHost.exe` compiles and links (`cmake -S pc -B build-mingw -DCMAKE_TOOLCHAIN_FILE=pc/cmake/mingw-w64.cmake && cmake --build build-mingw`).
- [ ] **Step 5:** Commit.

### Task 3: Capture, encode and send desktop video

**Files:**
- Create: `pc/host/vdd.{h,cpp}` (Parsec VDD: detect, offer download+install, add/remove display, keep-alive `VDD_IOCTL_UPDATE` every 500 ms on its own thread, custom mode registry `HKLM\SOFTWARE\Parsec\vdd` when the requested mode is not standard), `pc/host/displays.{h,cpp}` (find the new monitor by its adapter string, set mode/position with `ChangeDisplaySettingsExW`, make primary with `CDS_SET_PRIMARY` and restore the previous primary on stop), `pc/host/capture_dda.{h,cpp}` (Desktop Duplication on the chosen output, `AcquireNextFrame` with 0–16 ms timeouts, pointer shape/position → CURSOR_SHAPE/POS, `ACCESS_LOST` re-create, `OpenInputDesktop`/`SetThreadDesktop` when running as SYSTEM), `pc/host/encoder_mf.{h,cpp}` (hardware MFT via `MFTEnumEx(MFT_ENUM_FLAG_HARDWARE|SORTANDFILTER)`, async event loop, `IMFDXGIDeviceManager`, BGRA→NV12 with `ID3D11VideoProcessor`, `CODECAPI_AVLowLatencyMode`, CBR, no B-frames, GOP 10 s, `CODECAPI_AVEncVideoForceKeyFrame` on request; software H.264 MFT fallback with CPU NV12), `pc/host/stream.{h,cpp}` (pacing: encode at most `fps`, repeat the last frame at ≥ 10 fps when the screen is static so the phone keeps a picture, packetize, send)
- Test: core test for the pacing policy function `uvl::shouldEncode(nowUs, lastUs, fps, changed)`.

**Interfaces:**
- Consumes: Tasks 1–2 (`StreamSink`, `Link::sendVideo`).
- Produces: `class FrameSource { virtual bool next(ID3D11Texture2D** out, uint32_t& timeUs, int timeoutMs) = 0; }` used again by Task 5.

- [ ] **Step 1–5** as in Task 2 (test, fail, implement, MinGW compile, commit).

### Task 4: Audio, autostart, service mode for the lock screen

**Files:**
- Create: `pc/host/audio_wasapi.{h,cpp}` (loopback of the default render device, convert to 48 kHz s16 stereo, 5 ms packets), `pc/host/service.{h,cpp}` (SCM service `UnrealVisionHost`, LocalSystem; on start and on session change launches `UnrealVisionHost.exe --agent` into the active console session with a SYSTEM token whose `TokenSessionId` is that session (`WTSGetActiveConsoleSessionId`, `DuplicateTokenEx`, `SetTokenInformation`, `CreateProcessAsUserW`, desktop `winsta0\default`)), `pc/host/autostart.cpp` (HKCU Run value when not using the service)
- Modify: `pc/host/ui.cpp` (buttons «Запускать при входе в Windows», «Работать на экране блокировки (служба)» → elevates via `ShellExecuteW runas --install-service`)

- [ ] Steps: compile check with MinGW, commit.

### Task 5: SteamVR driver and host VR bridge

**Files:**
- Create: `pc/steamvr/driver.cpp` (`HmdDriverFactory`, `IServerTrackedDeviceProvider`, HMD `ITrackedDeviceServerDriver` + `IVRDisplayComponent` (not on desktop, not real display, eye viewports left/right halves, recommended 1920×1080 per eye, `GetProjectionRaw` from 46° diagonal: tan half-angles 0.369 horizontal, 0.209 vertical, identity distortion) + `IVRVirtualDisplay` (`Present` copies the compositor's shared texture into the driver's keyed-mutex shared texture and tells the host over the pipe; `WaitForPresent`; vsync timing from the configured fps)), `pc/steamvr/ipc.h` (shared with host: pipe name `\\.\pipe\UnrealVisionVR`, shared memory `Local\UnrealVisionPose` with a seqlock pose record), `pc/steamvr/unrealvision/driver.vrdrivermanifest`, `pc/steamvr/unrealvision/resources/settings/default.vrsettings`, `pc/host/vr_bridge.{h,cpp}` (receives pose UDP on 49502 → shared memory; pipe server; implements `FrameSource` over the driver's shared texture; START kind 1 → ensures SteamVR runs (`steam://rungameid/250820`), registers the driver with `vrpathreg.exe adddriver` when asked from the UI)
- Driver must be built with MSVC (struct-returning virtuals such as `GetPose()` differ in ABI under MinGW); MinGW is used only as a syntax check for it.

- [ ] Steps: compile check, commit.

### Task 6: CI, packaging, documentation

**Files:**
- Create: `.github/workflows/windows.yml` (on push/PR/workflow_dispatch; `windows-latest`; configure with VS generator x64 Release; build host and driver; run `core_tests` on an ubuntu job; upload artifact `UnrealVision-PC` = `UnrealVisionHost.exe`, `steamvr/unrealvision/...` folder with `bin/win64/driver_unrealvision.dll`, `README-RU.txt`)
- Create: `pc/README.md` (Russian: install, pairing, USB tethering, monitor modes, lock screen service, SteamVR registration, troubleshooting, latency tips)

- [ ] Steps: verify YAML parses (`python3 -c "import yaml"`), commit.
