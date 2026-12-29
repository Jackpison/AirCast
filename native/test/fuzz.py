#!/usr/bin/env python3
"""Throws damaged AirPlay requests at the receiver, which must neither crash nor stop answering.

Usage: fuzz.py <receiver binary> [seconds] [seed]   (most useful with the sanitizers of the CI build)
"""
import plistlib, random, signal, socket, struct, subprocess, sys, tempfile, time

RECEIVER = sys.argv[1]
SECONDS = float(sys.argv[2]) if len(sys.argv) > 2 else 10
SEED = int(sys.argv[3]) if len(sys.argv) > 3 else random.randrange(1 << 30)
rng = random.Random(SEED)


def binary(obj):
    return plistlib.dumps(obj, fmt=plistlib.FMT_BINARY)


def dmap(tag, value):
    return tag + struct.pack(">I", len(value)) + value


ODD = [0, 1, -1, 255, 65535, 65536, 2**31 - 1, 2**31, 2**63 - 1, -2**63, "", "x" * 5000, b"", b"\0" * 16, b"y" * 70000, True, 1.5, [], {}, [[]], {"a": {}}]
SETUP = {"deviceID": "AA:BB:CC:DD:EE:FF", "eiv": b"\1" * 16, "ekey": b"FPLY" + b"\2" * 68, "et": 32, "timingPort": 7010, "timingProtocol": "NTP",
         "isRemoteControlOnly": False, "model": "iPhone15,2", "name": "Fuzz", "osName": "iPhone OS", "sessionUUID": "1" * 36}
MIRROR = {"streams": [{"type": 110, "streamConnectionID": 1234567, "timestampInfo": [{"name": "SubSu"}]}]}
SOUND = {"streams": [{"type": 96, "ct": 8, "audioFormat": 0x1000000, "spf": 480, "sr": 44100, "controlPort": 7011, "shk": b"\3" * 32, "isMedia": True}]}
PLIST, OCTET, HTTP = "application/x-apple-binary-plist", "application/octet-stream", "HTTP/1.1"


def odd_plist(o):
    """Replaces, drops or adds a value somewhere."""
    o = plistlib.loads(binary(o))
    at = o
    while rng.random() < 0.6:
        inner = [v for v in (at.values() if isinstance(at, dict) else at) if isinstance(v, (dict, list)) and v]
        if not inner:
            break
        at = rng.choice(inner)
    key = rng.choice(list(at)) if isinstance(at, dict) else rng.randrange(len(at))
    if rng.random() < 0.25:
        del at[key]
    else:
        at[key] = rng.choice(ODD)
    return o


def requests():
    """One connection's worth of plausible requests, in the usual order."""
    track = dmap(b"mlit", dmap(b"minm", b"Song") + dmap(b"asar", b"Artist") + dmap(b"asal", b"Album"))
    session = "X-Apple-Session-ID: 1-2\r\nX-Apple-Device-ID: 0xaabbccddeeff\r\n"
    return [
        ("GET", "/info", "RTSP/1.0", PLIST, binary({"qualifier": ["txtAirPlay"]}), ""),
        ("POST", "/pair-setup", "RTSP/1.0", OCTET, rng.randbytes(32), ""),
        ("POST", "/pair-setup-pin", "RTSP/1.0", PLIST, binary({"method": "pin", "user": "AA:BB:CC:DD:EE:FF"}), ""),
        ("POST", "/pair-setup-pin", "RTSP/1.0", PLIST, binary({"pk": rng.randbytes(256), "proof": rng.randbytes(20)}), ""),
        ("POST", "/pair-verify", "RTSP/1.0", OCTET, b"\1\0\0\0" + rng.randbytes(64), ""),
        ("POST", "/pair-verify", "RTSP/1.0", OCTET, b"\0\0\0\0" + rng.randbytes(64), ""),
        ("POST", "/fp-setup", "RTSP/1.0", OCTET, b"FPLY\3\1\1\0\0\0\0\4\2\0" + bytes([rng.randrange(4)]) + b"\xbb", ""),
        ("POST", "/fp-setup", "RTSP/1.0", OCTET, b"FPLY\3\1\3\0" + rng.randbytes(156), ""),
        ("SETUP", "rtsp://127.0.0.1/1", "RTSP/1.0", PLIST, SETUP, ""),
        ("SETUP", "rtsp://127.0.0.1/1", "RTSP/1.0", PLIST, MIRROR, ""),
        ("SETUP", "rtsp://127.0.0.1/1", "RTSP/1.0", PLIST, SOUND, ""),
        ("RECORD", "rtsp://127.0.0.1/1", "RTSP/1.0", None, b"", ""),
        ("SET_PARAMETER", "rtsp://127.0.0.1/1", "RTSP/1.0", "text/parameters", b"volume: -11.5\r\n", ""),
        ("SET_PARAMETER", "rtsp://127.0.0.1/1", "RTSP/1.0", "text/parameters", b"progress: 1/2/3\r\n", ""),
        ("SET_PARAMETER", "rtsp://127.0.0.1/1", "RTSP/1.0", "application/x-dmap-tagged", track, "RTP-Info: rtptime=1\r\n"),
        ("GET_PARAMETER", "rtsp://127.0.0.1/1", "RTSP/1.0", "text/parameters", b"volume\r\n", ""),
        ("FLUSH", "rtsp://127.0.0.1/1", "RTSP/1.0", None, b"", "RTP-Info: seq=1;rtptime=2\r\n"),
        ("TEARDOWN", "rtsp://127.0.0.1/1", "RTSP/1.0", PLIST, {"streams": [{"type": 96}]}, ""),
        ("GET", "/server-info", HTTP, None, b"", session),
        ("POST", "/reverse", HTTP, None, b"", session + "Upgrade: PTTH/1.0\r\nConnection: Upgrade\r\nX-Apple-Purpose: event\r\n"),
        ("POST", "/play", HTTP, PLIST, {"Content-Location": "mlhls://localhost/master.m3u8", "Start-Position-Seconds": 1.0, "uuid": "1" * 36, "clientProcName": "YouTube"}, session),
        ("POST", "/action", HTTP, PLIST, {"type": "unhandledURLResponse", "params": {"FCUP_Response_URL": "mlhls://localhost/master.m3u8", "FCUP_Response_Data": b"#EXTM3U\n#EXT-X-STREAM-INF:\na\n", "FCUP_Response_RequestID": 1, "FCUP_Response_StatusCode": 0}}, session),
        ("POST", "/scrub?position=5.0", HTTP, None, b"", session),
        ("POST", "/rate?value=1.0", HTTP, None, b"", session),
        ("GET", "/playback-info", HTTP, None, b"", session),
        ("PUT", "/setProperty?selectedMediaArray", HTTP, PLIST, {"value": []}, session),
        ("GET", "/master.m3u8", HTTP, None, b"", ""),
        ("POST", "/fp-setup2", HTTP, OCTET, b"FPLY\3\1\1", session),
        ("POST", "/fp-setup2", HTTP, None, b"", session),
        ("POST", "/stop", HTTP, None, b"", session),
    ]


def damage(data):
    data = bytearray(data)
    for _ in range(rng.choice([1, 1, 2, 8])):
        how = rng.randrange(5)
        at = rng.randrange(len(data) + 1)
        if how == 0 and data:
            data[at % len(data)] ^= 1 << rng.randrange(8)
        elif how == 1 and data:
            data[at % len(data)] = rng.choice([0, 0xFF, 0x7F, 0x80, 0x0A])
        elif how == 2:
            del data[at:]
        elif how == 3:
            data[at:at] = rng.randbytes(rng.randrange(1, 40))
        else:
            del data[at:at + rng.randrange(1, 9)]
    return bytes(data)


def message(cseq, r):
    method, url, proto, ctype, body, extra = r
    if isinstance(body, dict):
        body = binary(odd_plist(body) if rng.random() < 0.5 else body)
    if body and rng.random() < 0.25:
        body = damage(body)
    length = rng.choice([0, 1, len(body) + 1, 2**31, -1, 10**20]) if rng.random() < 0.02 else len(body)
    head = f"{method} {url} {proto}\r\n" + ("" if proto == HTTP else f"CSeq: {cseq}\r\n") + (f"Content-Type: {ctype}\r\n" if ctype else "") + extra
    raw = (head + f"Content-Length: {length}\r\n\r\n").encode()
    return (damage(raw) if rng.random() < 0.05 else raw) + body


def main():
    with tempfile.TemporaryDirectory(prefix="aircast-fuzz-") as out, open(out + "/err", "w+", errors="replace") as err:
        p = subprocess.Popen([RECEIVER, out], stdout=subprocess.PIPE, stderr=err, text=True)
        port = int(p.stdout.readline().split()[1])
        subprocess.Popen(["cat"], stdin=p.stdout, stdout=subprocess.DEVNULL)
        sent = answered = 0
        problem = None
        end = time.time() + SECONDS
        while time.time() < end and problem is None:
            todo = [r for r in requests() if rng.random() < 0.8]
            if rng.random() < 0.3:
                rng.shuffle(todo)
            try:
                with socket.create_connection(("127.0.0.1", port), 5) as s:
                    s.settimeout(0.25)
                    for i, r in enumerate(todo):
                        s.sendall(message(i, r))
                        sent += 1
                        try:
                            if not (reply := s.recv(65536)):
                                break
                            answered += b" 200 " in reply[:20]
                        except socket.timeout:
                            break  # it waits for more, as it should after a cut-off request
            except ConnectionRefusedError:
                problem = "it stopped listening"
            except (ConnectionError, socket.timeout):
                pass
            if p.poll() is not None:
                problem = f"it ended with {p.returncode}"
        if problem is None:
            with socket.create_connection(("127.0.0.1", port), 5) as s:
                s.settimeout(5)
                s.sendall(b"GET /info RTSP/1.0\r\nCSeq: 1\r\nContent-Length: 0\r\n\r\n")
                if b"200" not in s.recv(65536)[:20]:
                    problem = "it no longer answers"
            p.send_signal(signal.SIGTERM)
            try:
                if p.wait(20) != 0:
                    problem = f"it stopped with {p.returncode}"
            except subprocess.TimeoutExpired:
                p.kill()
                problem = "it did not stop when asked"
        err.seek(0)
        log = err.read()
        if "runtime error" in log or "Sanitizer" in log:
            problem = problem or "a sanitizer complained"
        print(f"seed {SEED}: {sent} requests, {answered} accepted")
        if problem:
            lines = [l for l in log.splitlines() if not l.startswith("[")]
            first = next((i for i, l in enumerate(lines) if "runtime error" in l or "ERROR:" in l or "Assert" in l), max(0, len(lines) - 40))
            print("FAIL " + problem + "\n" + "\n".join(lines[first:first + 40]))
            raise SystemExit(1)
        print("ok   the receiver survived")


main()
