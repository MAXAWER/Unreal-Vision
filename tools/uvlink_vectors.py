#!/usr/bin/env python3
"""Reference implementation of the UVLink v1 wire format, used to produce the test vectors in
docs/uvlink/vectors.json. Both the Windows host (pc/) and the Android app check their code
against those vectors. Run: python3 tools/uvlink_vectors.py > docs/uvlink/vectors.json
"""
import hashlib
import hmac
import json
import struct

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

PAYLOAD = 1176  # video payload bytes per datagram
GROUP = 8       # data packets per parity packet


def hkdf(ikm: bytes, salt: bytes, info: bytes, length: int = 32) -> bytes:
    return HKDF(algorithm=hashes.SHA256(), length=length, salt=salt, info=info).derive(ikm)


def mac(key: bytes, *parts: bytes) -> bytes:
    return hmac.new(key, b"".join(parts), hashlib.sha256).digest()


def frame_plain(msg_type: int, payload: bytes) -> bytes:
    body = bytes([msg_type]) + payload
    return struct.pack("<I", len(body)) + body


def frame_secure(key: bytes, direction: bytes, counter: int, msg_type: int, payload: bytes) -> bytes:
    nonce = direction + struct.pack("<Q", counter)
    sealed = AESGCM(key).encrypt(nonce, bytes([msg_type]) + payload, None)
    body = struct.pack("<Q", counter) + sealed
    return struct.pack("<I", len(body)) + body


def video_packets(frame: bytes, frame_no: int, session: int, time_us: int, keyframe: bool, hevc: bool):
    count = max(1, (len(frame) + PAYLOAD - 1) // PAYLOAD)
    flags = (1 if keyframe else 0) | (4 if hevc else 0)
    out = []
    chunks = [frame[i * PAYLOAD:(i + 1) * PAYLOAD] for i in range(count)]
    # Each group of data packets is followed by its parity packet.
    for g in range((count + GROUP - 1) // GROUP):
        group = chunks[g * GROUP:(g + 1) * GROUP]
        for k, chunk in enumerate(group):
            i = g * GROUP + k
            header = struct.pack("<BBHHHIIII", 0x56, flags, i, count, len(chunk), frame_no, len(frame), session, time_us)
            out.append(header + chunk)
        parity = bytearray(max(len(c) for c in group))
        for c in group:
            for j, b in enumerate(c):
                parity[j] ^= b
        header = struct.pack("<BBHHHIIII", 0x56, flags | 2, g, count, len(parity), frame_no, len(frame), session, time_us)
        out.append(header + bytes(parity))
    return out


def private_key(seed: int):
    return ec.derive_private_key(seed, ec.SECP256R1())


def public_bytes(key) -> bytes:
    return key.public_key().public_bytes(serialization.Encoding.X962, serialization.PublicFormat.UncompressedPoint)


def main():
    v = {}
    # Discovery.
    host_id = bytes(range(0x10, 0x20))
    name = "DESKTOP-TEST".encode()
    v["discovery_request"] = (b"UVLD" + struct.pack("<BH", 1, 0)).hex()
    v["discovery_reply"] = (b"UVLA" + struct.pack("<BBH", 1, 0b011, 49501) + host_id + bytes([len(name)]) + name).hex()

    # Pairing.
    device_id = bytes(range(0xA0, 0xB0))
    phone_key = private_key(0x1111111111111111111111111111111111111111111111111111111111111111)
    host_key = private_key(0x2222222222222222222222222222222222222222222222222222222222222222)
    pub_p = public_bytes(phone_key)
    pub_h = public_bytes(host_key)
    nonce_p = bytes([0x31] * 16)
    nonce_h = bytes([0x32] * 16)
    pin = "123456"
    shared = phone_key.exchange(ec.ECDH(), host_key.public_key())
    assert shared == host_key.exchange(ec.ECDH(), phone_key.public_key())
    k_pair = hkdf(shared, nonce_p + nonce_h, b"UVLink v1 pair " + pin.encode())
    proof_p = mac(k_pair, b"UVLink pair phone", pub_p, pub_h)
    proof_h = mac(k_pair, b"UVLink pair host", pub_h, pub_p)
    secret = bytes([0x5A] * 32)
    sealed = AESGCM(k_pair).encrypt(bytes(12), secret, None)
    phone_name = "ROG Phone 8".encode()
    v["pair"] = {
        "device_id": device_id.hex(),
        "phone_private_scalar": "11" * 32,
        "host_private_scalar": "22" * 32,
        "phone_public": pub_p.hex(),
        "host_public": pub_h.hex(),
        "nonce_phone": nonce_p.hex(),
        "nonce_host": nonce_h.hex(),
        "pin": pin,
        "ecdh_shared_x": shared.hex(),
        "k_pair": k_pair.hex(),
        "proof_phone": proof_p.hex(),
        "proof_host": proof_h.hex(),
        "secret": secret.hex(),
        "sealed_secret": sealed.hex(),
        "frame_pair_request": frame_plain(0x01, device_id + pub_p + nonce_p + bytes([len(phone_name)]) + phone_name).hex(),
        "frame_pair_challenge": frame_plain(0x02, pub_h + nonce_h).hex(),
        "frame_pair_proof": frame_plain(0x03, proof_p).hex(),
        "frame_pair_accept": frame_plain(0x04, proof_h + host_id + sealed).hex(),
    }

    # Session.
    s_nonce_p = bytes([0x41] * 16)
    s_nonce_h = bytes([0x42] * 16)
    hello_p = mac(secret, b"UVLink hello phone", device_id, s_nonce_p, s_nonce_h)
    hello_h = mac(secret, b"UVLink hello host", s_nonce_h, s_nonce_p)
    k_p2h = hkdf(secret, s_nonce_p + s_nonce_h, b"UVLink v1 p2h")
    k_h2p = hkdf(secret, s_nonce_p + s_nonce_h, b"UVLink v1 h2p")
    start_payload = struct.pack("<BHHHHIBBBB", 0, 50000, 1920, 1080, 120, 40000, 0b11, 0b001, 0, 0)
    v["session"] = {
        "nonce_phone": s_nonce_p.hex(),
        "nonce_host": s_nonce_h.hex(),
        "proof_phone": hello_p.hex(),
        "proof_host": hello_h.hex(),
        "k_p2h": k_p2h.hex(),
        "k_h2p": k_h2p.hex(),
        "frame_hello": frame_plain(0x10, device_id + s_nonce_p + bytes([1])).hex(),
        "frame_challenge": frame_plain(0x11, s_nonce_h).hex(),
        "frame_proof": frame_plain(0x12, hello_p).hex(),
        "frame_welcome": frame_plain(0x13, hello_h).hex(),
        # The first secure message of each direction.
        "start_payload": start_payload.hex(),
        "frame_start_counter0": frame_secure(k_p2h, b"P2H_", 0, 0x20, start_payload).hex(),
        "frame_mouse_abs_counter1": frame_secure(k_p2h, b"P2H_", 1, 0x30, struct.pack("<HH", 100, 200)).hex(),
        "started_payload": struct.pack("<IHHHBHB", 0xC0FFEE01, 1920, 1080, 120, 2, 49502, 1).hex(),
        "frame_started_counter0": frame_secure(k_h2p, b"H2P_", 0, 0x21, struct.pack("<IHHHBHB", 0xC0FFEE01, 1920, 1080, 120, 2, 49502, 1)).hex(),
    }

    # Video: a 10000 byte access unit (9 data packets, 2 parity packets).
    frame = bytes((i * 7 + 3) & 0xFF for i in range(10000))
    packets = video_packets(frame, frame_no=5, session=0xC0FFEE01, time_us=123456, keyframe=True, hevc=True)
    v["video"] = {
        "payload_max": PAYLOAD,
        "group": GROUP,
        "frame_sha256": hashlib.sha256(frame).hexdigest(),
        "frame_formula": "byte[i] = (i*7+3) & 0xFF, 10000 bytes",
        "packets": [p.hex() for p in packets],
    }

    # Audio: 240 stereo frames of a ramp.
    pcm = b"".join(struct.pack("<hh", i * 10, -i * 10) for i in range(240))
    v["audio_packet"] = (struct.pack("<BBHIII", 0x41, 2, 240, 7, 0xC0FFEE01, 654321) + pcm).hex()

    # Pose: identity rotation turned 90 degrees to the left about y.
    import math
    q = (0.0, math.sin(math.pi / 4), 0.0, math.cos(math.pi / 4))
    v["pose_packet"] = struct.pack("<BBHIQfffffff", 0x50, 1, 0, 0xC0FFEE01, 987654321, *q, 0.0, 0.5, 0.0).hex()
    print(json.dumps(v, indent=2))


if __name__ == "__main__":
    main()
