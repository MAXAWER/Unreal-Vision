# UVLink phone client core — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A self-contained Kotlin package in the Android app that finds Unreal Vision hosts,
pairs with them, runs a session and turns the stream into pictures on a `Surface`, sound, and
sends input and head pose — with no UI and no scene code, so that the app can wire it in.

**Architecture:** `com.unrealvision.stream`: pure protocol code (byte layouts, crypto, FEC,
reassembly) unit-tested on the JVM against `docs/uvlink/vectors.json`; thin Android wrappers
for sockets, `MediaCodec` and `AudioTrack`; one `UvLinkClient` facade with a listener.

**Tech Stack:** Kotlin 2.2, Android minSdk 30 / compileSdk 35, JUnit4, `javax.crypto`
(AES/GCM/NoPadding, HmacSHA256), `java.security` (EC P-256 `KeyPairGenerator`, `KeyAgreement`
"ECDH"), `MediaCodec`, `AudioTrack`. No new dependencies.

**Spec:** `docs/superpowers/specs/2026-12-20-stereo-vr-pc-design.md`, protocol
`docs/uvlink/PROTOCOL.md`, vectors `docs/uvlink/vectors.json`.

## Global Constraints

- Only create files under `app/src/main/java/com/unrealvision/stream/` and `app/src/test/java/com/unrealvision/stream/`; the only other edits allowed: `app/src/main/AndroidManifest.xml` (permissions `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`) and `app/build.gradle.kts` test resources (`sourceSets["test"].resources.srcDir("../docs/uvlink")` so tests read `vectors.json`).
- Wire format exactly as the protocol doc. Network work off the main thread; listener callbacks on the main thread.
- User-facing strings (error messages surfaced through the listener) in Russian.
- Verify with `./gradlew testDebugUnitTest lintDebug assembleDebug` (Android SDK at `/opt/android-sdk`, `local.properties` present).

## Review Focus

- Wi-Fi with 2 % random packet loss: single losses per 8-packet group are repaired, others drop the frame, the decoder is fed nothing until the next keyframe, one KEYFRAME_REQUEST per 250 ms at most.
- Host restarts and gets a new sessionId: packets with a stale session are ignored, no decoder crash.
- `MediaCodec` throws `CodecException` on a corrupt frame: decoder is reset, keyframe requested, no app crash.
- Phone on USB tethering only (no Wi-Fi): discovery still goes out on the tethering interface's broadcast address.
- Pairing timed out or rejected on the PC: listener gets a Russian message naming the reason; nothing stored.

---

### Task 1: Protocol codec and crypto

**Files:**
- Create: `stream/UvProtocol.kt` (constants, message types, `encode*`/`decode*` for every message in the doc, `frame(type, payload)` plain framing), `stream/UvCrypto.kt` (`hkdf(ikm, salt, info, length)`, `hmac(key, vararg parts)`, `SecureChannel(key: ByteArray, direction: String /* "P2H_" or "H2P_" */)` with `seal(type: Int, payload: ByteArray): ByteArray` (full framed message) and `open(body: ByteArray): Pair<Int, ByteArray>` (throws on bad counter/tag), `P256` helpers (`generate()`, `publicBytes(kp)`, `fromScalar(hex)` for tests, `ecdh(priv, peerPublicBytes)`)), `stream/UvPairing.kt` (pure: `kPair`, `proofPhone`, `proofHost`, `openSealedSecret`), `stream/UvSession.kt` (pure: hello proofs, `K_p2h`, `K_h2p`)
- Test: `stream/UvProtocolTest.kt`, `stream/UvCryptoTest.kt` — every value of `vectors.json` `pair.*` and `session.*` and discovery reproduced byte for byte; tampered tag and skipped counter rejected.

- [ ] Steps: failing tests → implement → `./gradlew testDebugUnitTest --tests 'com.unrealvision.stream.*'` passes → commit.

### Task 2: Video reassembly with FEC, audio jitter buffer, pose packet

**Files:**
- Create: `stream/VideoAssembler.kt` (`class VideoAssembler(session: Int) { fun onPacket(buf: ByteArray, len: Int): Frame?; val stats }`, `data class Frame(val number: Int, val keyframe: Boolean, val hevc: Boolean, val data: ByteArray, val timeUs: Int)`; keeps ≤ 3 frames in flight; repairs one loss per group; drops older incomplete frames when a newer one completes; `needsKeyframe` flag set after a drop until a keyframe passes), `stream/AudioJitter.kt` (sequence ordering, 30 ms target, drop late), `stream/PosePacket.kt` (`encode(session, nanos, q, w)`)
- Test: `VideoAssemblerTest` — vector packets in order → frame with the vector's SHA-256; without data packets 3 and 8 → still complete; without packets 2 and 3 (same group) → no frame, `needsKeyframe` true; reordered packets of two frames; stale session ignored. `PosePacketTest` equals `pose_packet`.

- [ ] Steps: failing tests → implement → tests pass → commit.

### Task 3: Android wrappers and the client facade

**Files:**
- Create: `stream/Discovery.kt` (binds 49500 with `SO_REUSEADDR`, `WifiManager.MulticastLock` while scanning, sends UVLD to 255.255.255.255 and every `NetworkInterface` broadcast address, parses UVLA, `fun scan(onHost: (HostInfo) -> Unit)`, `fun stop()`), `stream/HostStore.kt` (SharedPreferences `uvlink`: deviceId (random, once), paired hosts `hostId → (name, secret, lastAddress)`), `stream/VideoDecoder.kt` (`MediaCodec` async, `KEY_LOW_LATENCY=1`, `KEY_PRIORITY=0`, `KEY_OPERATING_RATE=Short.MAX_VALUE`, Qualcomm `vendor.qti-ext-dec-low-latency.enable=1` when the codec accepts it, render immediately `releaseOutputBuffer(i, true)`; reset on error), `stream/AudioSink.kt` (`AudioTrack` 48 kHz stereo PCM16, `PERFORMANCE_MODE_LOW_LATENCY`), `stream/UvLinkClient.kt`:

```kotlin
class UvLinkClient(context: Context, listener: Listener) {
    interface Listener {
        fun onState(state: State, message: String?)          // main thread
        fun onVideoSize(width: Int, height: Int)
        fun onCursorShape(bitmap: Bitmap, hotX: Int, hotY: Int)
        fun onCursorPos(x: Int, y: Int, visible: Boolean)
        fun onStats(stats: StreamStats)
    }
    enum class State { IDLE, PAIRING_WAIT_PIN, CONNECTING, STREAMING, ERROR }
    fun pair(host: HostInfo, deviceName: String)               // then submitPin
    fun submitPin(pin: String)
    fun connect(host: HostInfo, request: StreamRequest, surface: Surface?)
    fun setSurface(surface: Surface?)
    fun disconnect()
    fun sendMouseAbs(x: Int, y: Int); fun sendMouseRel(dx: Int, dy: Int)
    fun sendButton(button: Int, down: Boolean); fun sendWheel(v: Int, h: Int)
    fun sendKey(vk: Int, down: Boolean, extended: Boolean = false); fun sendText(text: String)
    fun sendPose(qx: Float, qy: Float, qz: Float, qw: Float, wx: Float, wy: Float, wz: Float, nanos: Long)
}
data class StreamRequest(val kind: Int, val width: Int, val height: Int, val fps: Int,
    val bitrateKbps: Int, val audio: Boolean, val display: Int, val monitor: Int, val makePrimary: Boolean)
```

  plus `stream/KeyMap.kt` (`fun androidToVk(keyCode: Int): Int?` and `isExtended`) with `KeyMapTest`.
- Ping every second; latency = (now − phoneNanos)/2 plus decode time, reported in `StreamStats`.

- [ ] Steps: KeyMap test first; then implement; `./gradlew testDebugUnitTest lintDebug assembleDebug` green → commit.
