#!/usr/bin/env python3
"""Plays the part of an iPhone: handshakes with the receiver, sends encrypted H.264 and ALAC,
and checks that exactly the same pictures and audio packets come out the other side.

Usage: fake_sender.py <receiver binary> <playfair test library>   (needs ffmpeg and `cryptography`)
"""
import ctypes, hashlib, os, plistlib, signal, socket, struct, subprocess, sys, tempfile, threading, time

from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

RECEIVER, PLAYFAIR = sys.argv[1:3]
NTP_1900 = 2208988800
W, H, FRAMES = 640, 360, 40


def run(*cmd):
    return subprocess.run(cmd, check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE).stdout


def check(cond, what):
    print(("ok   " if cond else "FAIL ") + what)
    if not cond:
        raise SystemExit(1)


def http(port, method, url, body=b"", host="127.0.0.1", session=True):
    """One AirPlay video (HTTP) request, as an app that only sends a link would make. Returns the status."""
    s = socket.create_connection(("127.0.0.1", port), 5, (host, 0))
    head = f"{method} {url} HTTP/1.1\r\nContent-Length: {len(body)}\r\n"
    head += "X-Apple-Session-ID: 11111111-2222\r\nX-Apple-Device-ID: 0xaabbccddeeff\r\n" if session else "Host: localhost:7000\r\n"
    s.sendall(head.encode() + b"\r\n" + body)
    try:
        line = s.makefile("rb").readline()
    except ConnectionError:
        return 0
    return int(line.split()[1]) if line else 0


class Rtsp:
    def __init__(self, port, host="127.0.0.1"):
        self.s = socket.create_connection(("127.0.0.1", port), 5, (host, 0))
        self.f = self.s.makefile("rb")
        self.cseq = 0

    def request(self, method, url, body=b"", ctype=None):
        self.cseq += 1
        head = f"{method} {url} RTSP/1.0\r\nCSeq: {self.cseq}\r\nUser-Agent: AirPlay/775.3.1\r\n"
        if ctype:
            head += f"Content-Type: {ctype}\r\n"
        head += f"Content-Length: {len(body)}\r\n\r\n"
        self.s.sendall(head.encode() + body)
        status = int(self.f.readline().split()[1])
        headers = {}
        while (line := self.f.readline().strip()):
            k, _, v = line.decode().partition(":")
            headers[k.lower()] = v.strip()
        return status, self.f.read(int(headers.get("content-length", 0)))

    def plist(self, method, url, obj):
        status, body = self.request(method, url, plistlib.dumps(obj, fmt=plistlib.FMT_BINARY),
                                    "application/x-apple-binary-plist")
        return status, (plistlib.loads(body) if body else {})


def nal_units(annexb):
    out, i = [], annexb.find(b"\0\0\1")
    while i >= 0:
        j = annexb.find(b"\0\0\1", i + 3)
        out.append((annexb[i + 3:] if j < 0 else annexb[i + 3:j]).rstrip(b"\0"))
        i = j
    return out


def ntp64(t):
    return (int(t) << 32) | int((t % 1) * (1 << 32))


def timing_server(sock):
    """Answers the receiver's NTP-style clock queries."""
    while True:
        try:
            data, addr = sock.recvfrom(128)
        except OSError:
            return
        now = ntp64(time.monotonic() + NTP_1900)
        sock.sendto(struct.pack(">BBHI", 0x80, 0xD3, 7, 0) + data[24:32] + struct.pack(">QQ", now, now), addr)


def main():
    tmp = tempfile.mkdtemp(prefix="aircast-")
    src = os.path.join(tmp, "src.h264")
    run("ffmpeg", "-y", "-f", "lavfi", "-i", f"testsrc2=size={W}x{H}:rate=30", "-frames:v", str(FRAMES),
        "-c:v", "libx264", "-threads", "1", "-preset", "ultrafast", "-tune", "zerolatency", "-bf", "0",
        "-x264-params", "slices=1:aud=0:sei=0", "-pix_fmt", "yuv420p", "-f", "h264", src)
    pcm = run("ffmpeg", "-f", "lavfi", "-i", "sine=f=440:r=44100:d=0.5", "-ac", "2", "-f", "s16le", "-")
    pcm = pcm[:len(pcm) // 1408 * 1408]
    raw = os.path.join(tmp, "src.pcm")
    open(raw, "wb").write(pcm)
    # One ffmpeg packet per 352 samples, exported through a container that keeps packet sizes.
    caf = os.path.join(tmp, "a.mka")
    run("ffmpeg", "-y", "-f", "s16le", "-ar", "44100", "-ac", "2", "-i", raw, "-af", "asetnsamples=352",
        "-c:a", "alac", "-frame_size", "352", caf)
    probe = run("ffprobe", "-v", "error", "-show_packets", "-show_data", "-of", "default=nw=1", caf).decode()
    alac, cur = [], None
    for line in probe.splitlines():
        if line == "data=":
            cur = bytearray()
        elif cur is not None and len(line) > 10 and line[8] == ":":
            cur += bytes.fromhex(line[10:50].replace(" ", ""))
        elif cur is not None and cur:
            alac.append(bytes(cur)); cur = None
    if cur:
        alac.append(bytes(cur))

    rx = subprocess.Popen([RECEIVER, tmp], stdout=subprocess.PIPE, stderr=open(os.path.join(tmp, "log"), "w"), text=True)
    lines = []
    threading.Thread(target=lambda: [lines.append(l.strip()) for l in rx.stdout], daemon=True).start()

    def wait_for(prefix, count=1, timeout=8):
        end = time.time() + timeout
        while time.time() < end:
            hits = [l for l in lines if l.startswith(prefix)]
            if len(hits) >= count:
                return hits
            time.sleep(0.02)
        print("\n".join(lines[-20:])); print(open(os.path.join(tmp, "log")).read()[-3000:])
        check(False, f"timed out waiting for {prefix!r} x{count}")

    try:
        port = int(wait_for("port")[0].split()[1])
        check(port > 0, f"receiver listens on {port}")
        c = Rtsp(port)
        status, body = c.request("GET", "/info")
        info = plistlib.loads(body)
        check(status == 200 and info["name"] == "AirCast test", "GET /info describes the receiver")

        # FairPlay handshake, then derive the session key the way the receiver will.
        status, body = c.request("POST", "/fp-setup", b"FPLY\x03\x01\x01\x00\x00\x00\x00\x04\x02\x00\x00\xbb",
                                 "application/octet-stream")
        check(status == 200 and len(body) == 142, "fp-setup phase 1")
        m3 = b"FPLY\x03\x01\x03\x00\x00\x00\x00\x98\x00\x8f\x1a\x9c" + bytes((i * 7 + 3) & 255 for i in range(148))
        status, body = c.request("POST", "/fp-setup", m3, "application/octet-stream")
        check(status == 200 and body[12:] == m3[144:], "fp-setup phase 2")
        ekey = b"FPLY\x01\x02\x01\x00\x00\x00\x00\x3c\x00\x00\x00\x00" + bytes((i * 13 + 5) & 255 for i in range(56))
        key = ctypes.create_string_buffer(16)
        ctypes.CDLL(PLAYFAIR).playfair_decrypt(m3, ekey, key)
        key, iv = key.raw, bytes(range(16))

        timing = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        timing.bind(("127.0.0.1", 0))
        threading.Thread(target=timing_server, args=(timing,), daemon=True).start()
        url = "rtsp://127.0.0.1/1234"
        status, res = c.plist("SETUP", url, {
            "ekey": ekey, "eiv": iv, "et": 32, "deviceID": "AA:BB:CC:DD:EE:FF", "name": "Fake iPhone",
            "model": "iPhone15,2", "timingProtocol": "NTP", "timingPort": timing.getsockname()[1], "isScreenMirroringSession": True})
        check(status == 200 and res["timingPort"] > 0, "SETUP keys and clock")
        check("name=Fake iPhone" in wait_for("client")[0], "receiver is told who is connecting")

        stream_id = 1234567890123
        status, res = c.plist("SETUP", url, {"streams": [{"type": 110, "streamConnectionID": stream_id}]})
        check(status == 200, "SETUP mirroring stream")
        c.request("RECORD", url)
        v = socket.create_connection(("127.0.0.1", res["streams"][0]["dataPort"]), 5)

        def stream(label, size=16):
            return hashlib.sha512(f"AirPlayStream{label}{stream_id}".encode() + key).digest()[:size]
        aes = Cipher(algorithms.AES(stream("Key")), modes.CTR(stream("IV"))).encryptor()

        nals = nal_units(open(src, "rb").read())
        sps, pps = next(n for n in nals if n[0] & 31 == 7), next(n for n in nals if n[0] & 31 == 8)
        pictures = [n for n in nals if n[0] & 31 in (1, 5)]
        check(len(pictures) == FRAMES, f"source has {FRAMES} pictures")
        avcc = b"\x01" + sps[1:4] + b"\xff\xe1" + struct.pack(">H", len(sps)) + sps + b"\x01" + struct.pack(">H", len(pps)) + pps

        def packet(kind, option, payload, ts):
            head = bytearray(128)
            struct.pack_into("<I", head, 0, len(payload))
            head[4:8] = bytes([kind, 0x10 if kind == 0 else 0, *option])
            struct.pack_into("<Q", head, 8, ntp64(ts))
            for off in (16, 40, 56):
                struct.pack_into("<ff", head, off, W, H)
            return bytes(head) + payload

        t0 = time.monotonic()
        v.sendall(packet(1, (0x16, 0x01), avcc, t0))
        for i, nal in enumerate(pictures):
            v.sendall(packet(0, (0, 0), aes.update(struct.pack(">I", len(nal)) + nal), t0 + i / 30))
        wait_for("video", FRAMES)
        check(f"size {W}x{H} h265=0" in lines, "picture size reported")
        time.sleep(0.2)
        got = run("ffmpeg", "-v", "error", "-i", os.path.join(tmp, "video.h264"), "-f", "framemd5", "-")
        want = run("ffmpeg", "-v", "error", "-i", src, "-f", "framemd5", "-")
        md5 = lambda b: [l.split(b",")[-1].strip() for l in b.splitlines() if not l.startswith(b"#")]
        check(len(md5(want)) == FRAMES and md5(got) == md5(want), "every decoded picture matches the source")

        # Audio: AES-CBC over whole blocks, the tail stays in the clear.
        ctrl = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); ctrl.bind(("127.0.0.1", 0))
        status, res = c.plist("SETUP", url, {"streams": [{"type": 96, "ct": 2, "spf": 352, "audioFormat": 0x40000,
                                                         "controlPort": ctrl.getsockname()[1], "isMedia": True}]})
        check(status == 200, "SETUP audio stream")
        ports = res["streams"][0]
        a = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sync = struct.pack(">BBHIQI", 0x90, 0xD4, 7, 0, ntp64(time.monotonic()), 11025)
        ctrl.sendto(sync, ("127.0.0.1", ports["controlPort"]))
        time.sleep(0.1)
        for i, frame in enumerate(alac):
            n = len(frame) & ~15
            enc = Cipher(algorithms.AES(key), modes.CBC(iv)).encryptor().update(frame[:n]) + frame[n:]
            a.sendto(struct.pack(">BBHII", 0x80, 0x60, i, i * 352, 1) + enc, ("127.0.0.1", ports["dataPort"]))
            time.sleep(0.002)
        wait_for("audio in", len(alac) - 2)
        time.sleep(0.2)
        blob, got = open(os.path.join(tmp, "audio.bin"), "rb").read(), []
        while blob:
            n = struct.unpack("<I", blob[:4])[0]
            got.append(blob[4:4 + n]); blob = blob[4 + n:]
        check(len(got) >= len(alac) - 2 and got == alac[:len(got)], f"{len(got)} audio packets decrypted intact")

        # A bad network: every tenth sound packet is lost. The receiver asks for them again on the control port.
        ctrl.settimeout(0.001)

        def lossy(first, answer):
            """Sends 100 packets at their real pace. Returns how many of them have come out right afterwards."""
            before, sent = len([l for l in lines if l.startswith("audio in")]), {}
            for k in range(100):
                seq = first + k
                frame = alac[k % len(alac)]
                n = len(frame) & ~15
                sent[seq] = struct.pack(">BBHII", 0x80, 0x60, seq, seq * 352, 1) + Cipher(algorithms.AES(key), modes.CBC(iv)).encryptor().update(frame[:n]) + frame[n:]
                if k % 10 != 5:
                    a.sendto(sent[seq], ("127.0.0.1", ports["dataPort"]))
                until = time.monotonic() + 352 / 44100
                while time.monotonic() < until:
                    try:
                        ask = ctrl.recv(64)
                    except TimeoutError:
                        continue
                    if answer and ask[1] == 0xD5:
                        start, count = struct.unpack(">HH", ask[4:8])
                        for again in range(start, start + count):
                            ctrl.sendto(b"\x80\xd6\x00\x01" + sent[again], ("127.0.0.1", ports["controlPort"]))
            time.sleep(0.05)
            return len([l for l in lines if l.startswith("audio in")]) - before

        came = lossy(len(alac), True)
        check(came >= 99, f"lost sound is asked for again: {came} of 100 packets")
        came = lossy(len(alac) + 100, False)
        check(75 <= came <= 91, f"and what never comes holds up the rest only briefly: {came} of 90 packets in time")

        status, _ = c.request("SET_PARAMETER", url, b"volume: -20.000000\r\n", "text/parameters")
        check(status == 200 and "volume 0.100" in wait_for("volume"), "volume slider maps to gain")

        # Strangers (other loopback addresses) must not disturb the admitted client.
        stranger = Rtsp(port, "127.0.0.2")
        check(stranger.request("GET", "/info")[0] == 200, "a stranger can look")
        for method in ("TEARDOWN", "RECORD", "FLUSH"):
            check(stranger.request(method, url)[0] == 403, f"but not {method}")
        check(stranger.request("SET_PARAMETER", url, b"volume: 0.000000\r\n", "text/parameters")[0] == 403, "or change the volume")
        time.sleep(1.2)
        check(c.request("POST", "/feedback")[0] == 200 and "mirror_stopped" not in lines, "the current client carries on")
        v.sendall(packet(0, (0, 0), aes.update(struct.pack(">I", len(pictures[-1])) + pictures[-1]), t0 + 9))
        wait_for("video", FRAMES + 1)
        status, _ = Rtsp(port, "127.0.0.3").plist("SETUP", url, {"ekey": ekey, "eiv": iv, "et": 32, "deviceID": "11:22:33:44:55:66", "name": "Second iPhone",
            "model": "iPhone15,2", "timingProtocol": "NTP", "timingPort": timing.getsockname()[1]})
        check(status == 200, "an admitted second client takes over")
        wait_for("mirror_stopped")

        rx.send_signal(signal.SIGUSR1)
        wait_for("dropped"); wait_for("all_disconnected")
        check(True, "receiver can drop the sender")
        status, _ = Rtsp(port).request("GET", "/info")
        check(status == 200, "and accepts a new connection afterwards")

        # Connecting and leaving again and again, politely and not, while pictures keep coming.
        def share():
            """Connects like a phone that is let in at once. Returns its connection and a picture stream that never pauses."""
            r = Rtsp(port)
            r.request("POST", "/fp-setup", b"FPLY\x03\x01\x01\x00\x00\x00\x00\x04\x02\x00\x00\xbb", "application/octet-stream")
            r.request("POST", "/fp-setup", m3, "application/octet-stream")
            status, _ = r.plist("SETUP", url, {"ekey": ekey, "eiv": iv, "et": 32, "deviceID": "AA:BB:CC:DD:EE:FF", "name": "Fake iPhone",
                "model": "iPhone15,2", "timingProtocol": "NTP", "timingPort": timing.getsockname()[1], "isScreenMirroringSession": True})
            assert status == 200, status
            _, res = r.plist("SETUP", url, {"streams": [{"type": 110, "streamConnectionID": stream_id}]})
            r.request("RECORD", url)
            sock = socket.create_connection(("127.0.0.1", res["streams"][0]["dataPort"]), 5)
            cipher = Cipher(algorithms.AES(stream("Key")), modes.CTR(stream("IV"))).encryptor()
            sock.sendall(packet(1, (0x16, 0x01), avcc, time.monotonic()))
            stop = threading.Event()

            def pump():
                try:
                    for nal in pictures * 200:
                        if stop.is_set():
                            return
                        sock.sendall(packet(0, (0, 0), cipher.update(struct.pack(">I", len(nal)) + nal), time.monotonic()))
                        time.sleep(0.002)
                except OSError:
                    pass
            thread = threading.Thread(target=pump, daemon=True); thread.start()
            return r, sock, stop, thread

        def last(*words):
            return next((l.split()[0] for l in reversed(lines) if l.split()[0] in words), None)

        for i, how in enumerate(["teardown", "stream teardown", "close", "reset", "drop"] * 4):
            lines.clear()
            r, sock, stop, thread = share()
            wait_for("video", 5)
            if how == "teardown":
                r.request("TEARDOWN", url)
            elif how == "stream teardown":
                r.plist("TEARDOWN", url, {"streams": [{"type": 110}]}); r.request("TEARDOWN", url)
            elif how == "reset":
                sock.setsockopt(socket.SOL_SOCKET, socket.SO_LINGER, struct.pack("ii", 1, 0)); sock.close()
            elif how == "drop":
                rx.send_signal(signal.SIGUSR1)
            if how not in ("drop", "reset"):
                r.f.close(); r.s.close()
            if i % 2 == 0: # otherwise straight on to the next connection, before the old one is cleaned up
                wait_for("mirror_stopped"); wait_for("all_disconnected")
                time.sleep(0.15)
                check(last("video", "mirror_stopped", "all_disconnected") != "video", f"after a {how}, no late picture opens a screen again")
            else:
                stopped = len([l for l in lines if l == "mirror_stopped"])
                r2, sock2, stop2, thread2 = share()
                wait_for("mirror_stopped", max(1, stopped))
                time.sleep(0.4)
                seen = len(lines); time.sleep(0.2)
                check(any(l.startswith("video") for l in lines[seen:]) and last("video", "mirror_stopped") == "video", f"after a {how}, an instant reconnect keeps its picture")
                stop2.set(); thread2.join(5); sock2.close(); r2.f.close(); r2.s.close()
                wait_for("all_disconnected")
            stop.set(); thread.join(5); sock.close()

        rx.send_signal(signal.SIGTERM)
        check(rx.wait(15) == 0, "clean shutdown")

        # Access control
        rx = subprocess.Popen([RECEIVER, tmp, "deny"], stdout=subprocess.PIPE, stderr=open(os.path.join(tmp, "log2"), "w"), text=True)
        port = int(rx.stdout.readline().split()[1])
        status, _ = Rtsp(port).plist("SETUP", url, {"ekey": ekey, "eiv": iv, "deviceID": "x", "name": "n", "model": "m",
                                                    "timingProtocol": "NTP", "timingPort": 1})
        check(status == 403, "a refused device gets 403, because an iPhone answers 401 by asking for a password")
        for path in ("/play", "/scrub?position=1.0", "/rate?value=0.0", "/stop", "/action"):
            check(http(port, "POST", path, b"x") == 403, f"and cannot use {path}")
        check(http(port, "GET", "/server-info") == 200, "but may ask what this is")
        check(http(port, "GET", "/master.m3u8", session=False) not in (401, 403), "our own player may fetch playlists")
        # Oversized requests end the connection instead of filling the memory.
        for name, raw in {"URL": b"GET /" + b"a" * 100_000 + b" RTSP/1.0\r\n\r\n", "header": b"GET /info RTSP/1.0\r\nA: " + b"b" * 100_000 + b"\r\n\r\n",
                          "header count": b"GET /info RTSP/1.0\r\n" + b"A: b\r\n" * 5000 + b"\r\n",
                          "body": b"POST /feedback RTSP/1.0\r\nCSeq: 1\r\nContent-Length: 99999999\r\n\r\n" + b"c" * 200_000,
                          "chunked body": b"POST /feedback RTSP/1.0\r\nCSeq: 1\r\nTransfer-Encoding: chunked\r\n\r\n" + (b"100000\r\n" + b"d" * 0x100000 + b"\r\n") * 9}.items():
            s = socket.create_connection(("127.0.0.1", port), 5)
            try:
                s.sendall(raw); s.settimeout(5); reply = s.recv(64)
            except (ConnectionError, BrokenPipeError):
                reply = b""
            check(b" 200 " not in reply, f"an oversized {name} is refused")
        check(Rtsp(port).request("GET", "/info")[0] == 200 and rx.poll() is None, "and the receiver is still fine")
    finally:
        rx.kill()


main()
