#!/usr/bin/env python3
"""Attacks on pairing by somebody who does not know the PIN. None may get in, or take the receiver down.

Usage: attack_test.py <receiver binary>   (needs `cryptography`)
"""
import hashlib, plistlib, socket, subprocess, sys, tempfile

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from cryptography.hazmat.primitives.asymmetric.x25519 import X25519PrivateKey, X25519PublicKey
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

RAW = serialization.Encoding.Raw, serialization.PublicFormat.Raw


class Client:
    def __init__(self, port):
        self.s = socket.create_connection(("127.0.0.1", port), 5)
        self.f = self.s.makefile("rb")
        self.cseq = 0

    def post(self, url, body=b"", method="POST"):
        """Status and body; status 0 when the receiver hangs up."""
        self.cseq += 1
        if isinstance(body, dict):
            body, kind = plistlib.dumps(body, fmt=plistlib.FMT_BINARY), "application/x-apple-binary-plist"
        else:
            kind = "application/octet-stream"
        try:
            self.s.sendall(f"{method} {url} RTSP/1.0\r\nCSeq: {self.cseq}\r\nContent-Type: {kind}\r\nContent-Length: {len(body)}\r\n\r\n".encode() + body)
            line = self.f.readline()
            if not line:
                return 0, b""
            size = 0
            while (h := self.f.readline().strip()):
                if h.lower().startswith(b"content-length:"):
                    size = int(h.split(b":")[1])
            return int(line.split()[1]), self.f.read(size)
        except ConnectionError:
            return 0, b""

    def begin(self):
        """Makes the TV show a PIN and starts pairing with it."""
        self.post("/pair-pin-start")
        status, body = self.post("/pair-setup-pin", {"method": "pin", "user": "AA:BB:CC:DD:EE:FF"})
        assert status == 200 and plistlib.loads(body)["salt"], "pairing starts"


def seal(session_key, public):
    """The last message of PIN pairing, for a given session key."""
    key = hashlib.sha512(b"Pair-Setup-AES-Key" + session_key).digest()[:16]
    iv = bytearray(hashlib.sha512(b"Pair-Setup-AES-IV" + session_key).digest()[:16])
    iv[15] = (iv[15] + 1) & 0xFF
    e = Cipher(algorithms.AES(key), modes.GCM(bytes(iv))).encryptor()
    return {"epk": e.update(public) + e.finalize(), "authTag": e.tag}


def verify(client, ed):
    """Proves the identity `ed` and asks to share a screen. Returns the status of that request."""
    ours = X25519PrivateKey.generate()
    mine = ours.public_key().public_bytes(*RAW)
    status, body = client.post("/pair-verify", b"\1\0\0\0" + mine + ed.public_key().public_bytes(*RAW))
    if status == 200 and len(body) == 96:
        theirs = body[:32]
        secret = ours.exchange(X25519PublicKey.from_public_bytes(theirs))
        key, iv = (hashlib.sha512(s + secret).digest()[:16] for s in (b"Pair-Verify-AES-Key", b"Pair-Verify-AES-IV"))
        e = Cipher(algorithms.AES(key), modes.CTR(iv)).encryptor()
        e.update(bytes(64))
        client.post("/pair-verify", b"\0\0\0\0" + e.update(ed.sign(mine + theirs)))
    return client.post("rtsp://127.0.0.1/1", {"eiv": bytes(16), "ekey": bytes(72), "deviceID": "AA:BB:CC:DD:EE:FF", "name": "Mallory", "model": "x", "timingPort": 9}, "SETUP")[0]


def skip_the_pin(client):
    client.begin()
    ed = Ed25519PrivateKey.generate()
    # Without a proof the session key would still be all zeros, so anyone could compute this.
    status, _ = client.post("/pair-setup-pin", seal(bytes(40), ed.public_key().public_bytes(*RAW)))
    assert status != 200, "the last pairing step was accepted without the PIN"
    assert verify(client, ed) in (0, 401), "sharing was allowed without the PIN"


def finish_without_starting(client):
    assert client.post("/pair-setup-pin", seal(bytes(40), bytes(32)))[0] != 200


def zero_public_value(client):
    client.begin()
    assert client.post("/pair-setup-pin", {"pk": bytes(256), "proof": bytes(20)})[0] != 200


def zero_exchange_key(client):
    client.post("/pair-setup", bytes(32))
    client.post("/pair-verify", b"\1\0\0\0" + bytes(64))


def second_step_first(client):
    client.post("/pair-setup", bytes(32))
    client.post("/pair-verify", b"\0\0\0\0" + bytes(64))


def second_step_after_a_broken_first(client):
    ed = Ed25519PrivateKey.generate().public_key().public_bytes(*RAW)
    client.post("/pair-setup", bytes(32))
    client.post("/pair-verify", b"\1\0\0\0" + X25519PrivateKey.generate().public_key().public_bytes(*RAW) + ed)
    client.post("/pair-verify", b"\1\0\0\0short")
    client.post("/pair-verify", b"\0\0\0\0" + bytes(64))


def nonsense_instead_of_pairing(client):
    for body in ({"unknown": 1}, {"pk": bytes(256)}, {"epk": bytes(32)}, {"method": "other", "user": "x"}):
        assert client.post("/pair-setup-pin", body)[0] != 401, "it answers"


def no_pairing_at_all(client):
    assert verify(client, Ed25519PrivateKey.generate()) in (0, 401)


failed = 0
for attack in (skip_the_pin, finish_without_starting, zero_public_value, zero_exchange_key, second_step_first, second_step_after_a_broken_first, nonsense_instead_of_pairing, no_pairing_at_all):
    with tempfile.TemporaryDirectory(prefix="aircast-attack-") as out:
        p = subprocess.Popen([sys.argv[1], out, "pin"], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, errors="replace")
        port = int(p.stdout.readline().split()[1])
        problem = None
        try:
            attack(Client(port))
        except AssertionError as e:
            problem = str(e) or "it was accepted"
        try:
            if Client(port).post("/info", method="GET")[0] != 200:
                problem = problem or "the receiver no longer answers"
        except OSError:
            problem = problem or "the receiver is gone"
        p.terminate()
        _, err = p.communicate(timeout=20)
        if p.returncode != 0:
            problem = problem or f"the receiver ended with {p.returncode}"
        print(("FAIL " if problem else "ok   ") + attack.__name__.replace("_", " ") + (f": {problem}" if problem else ""))
        if problem:
            failed = 1
            print("\n".join(l for l in err.splitlines() if "Assert" in l or "ERROR" in l or "error" in l)[:800])
raise SystemExit(failed)
